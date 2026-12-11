package io.github.atengk.solid.ext.auth.mfa.storage.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.mfa.enums.MfaVerifyFailureReason;
import io.github.atengk.boot.mfa.enums.TotpAlgorithm;
import io.github.atengk.boot.mfa.exception.MfaResultCode;
import io.github.atengk.boot.mfa.model.RecoveryCodeBatch;
import io.github.atengk.boot.mfa.model.RecoveryCodeMatchResult;
import io.github.atengk.boot.mfa.model.TotpOptions;
import io.github.atengk.boot.mfa.model.TotpVerifyResult;
import io.github.atengk.boot.mfa.template.MfaTemplate;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.ext.auth.mfa.api.command.CompleteForcedMfaSetupCommand;
import io.github.atengk.solid.ext.auth.mfa.api.command.VerifyRecoveryCodeCommand;
import io.github.atengk.solid.ext.auth.mfa.api.command.VerifyTotpCommand;
import io.github.atengk.solid.ext.auth.mfa.api.dto.CompleteForcedMfaSetupResultDTO;
import io.github.atengk.solid.ext.auth.mfa.api.dto.MfaUserStatusDTO;
import io.github.atengk.solid.ext.auth.mfa.api.dto.MfaVerifyOutcomeDTO;
import io.github.atengk.solid.ext.auth.mfa.api.enums.MfaVerifyFailureCode;
import io.github.atengk.solid.ext.auth.mfa.api.result.ExtAuthMfaResultCode;
import io.github.atengk.solid.ext.auth.mfa.api.service.RemoteMfaCredentialService;
import io.github.atengk.solid.ext.auth.mfa.storage.entity.ExtUserMfa;
import io.github.atengk.solid.ext.auth.mfa.storage.entity.ExtUserMfaRecovery;
import io.github.atengk.solid.ext.auth.mfa.storage.mapper.ExtUserMfaMapper;
import io.github.atengk.solid.ext.auth.mfa.storage.mapper.ExtUserMfaRecoveryMapper;
import io.github.atengk.solid.ext.auth.mfa.storage.support.MfaStorageAccessSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * MFA 凭据与恢复码持久层核心服务：实现 {@link RemoteMfaCredentialService} 跨进程零密钥契约，
 * 并承担激活落库、条件更新防双花、全生命周期联删清理与防重放水位清除职责。
 *
 * @author Ateng
 * @since 2026-12-11
 */
@RequiredArgsConstructor
public class MfaCredentialStorageService implements RemoteMfaCredentialService {

    private static final int RECOVERY_UNUSED = 0;
    private static final int RECOVERY_USED = 1;

    private final ExtUserMfaMapper extUserMfaMapper;
    private final ExtUserMfaRecoveryMapper extUserMfaRecoveryMapper;
    private final MfaTemplate mfaTemplate;

    @Override
    public MfaUserStatusDTO getStatus(Long tenantId, Long userId) {
        if (tenantId == null || tenantId < 0L || userId == null || userId <= 0L) {
            return MfaUserStatusDTO.disabled();
        }
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtUserMfa credential = selectActiveCredential(tenantId, userId);
            if (credential == null) {
                return MfaUserStatusDTO.disabled();
            }
            int remaining = countUnusedRecoveryCodes(tenantId, userId);
            return MfaUserStatusDTO.builder()
                    .enabled(true)
                    .boundTime(credential.getBoundTime())
                    .remainingRecoveryCodes(remaining)
                    .build();
        });
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MfaVerifyOutcomeDTO verifyTotp(VerifyTotpCommand command) {
        if (command == null || command.getTenantId() == null || command.getTenantId() < 0L
                || command.getUserId() == null || command.getUserId() <= 0L) {
            return MfaVerifyOutcomeDTO.failure(MfaVerifyFailureCode.NOT_ENROLLED);
        }
        Long tenantId = command.getTenantId();
        Long userId = command.getUserId();

        return TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtUserMfa credential = selectActiveCredential(tenantId, userId);
            if (credential == null) {
                return MfaVerifyOutcomeDTO.failure(MfaVerifyFailureCode.NOT_ENROLLED);
            }
            MfaVerifyFailureCode failure = verifyTotpAgainstCredential(tenantId, userId, credential, command.getCode());
            if (failure != MfaVerifyFailureCode.NONE) {
                return MfaVerifyOutcomeDTO.failure(failure);
            }
            touchLastVerifiedTime(tenantId, credential.getId(), LocalDateTime.now());
            int remaining = countUnusedRecoveryCodes(tenantId, userId);
            return MfaVerifyOutcomeDTO.success(remaining);
        });
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MfaVerifyOutcomeDTO verifyAndConsumeRecoveryCode(VerifyRecoveryCodeCommand command) {
        if (command == null || command.getTenantId() == null || command.getTenantId() < 0L
                || command.getUserId() == null || command.getUserId() <= 0L) {
            return MfaVerifyOutcomeDTO.failure(MfaVerifyFailureCode.NOT_ENROLLED);
        }
        if (!StringUtils.hasText(command.getRecoveryCode())) {
            return MfaVerifyOutcomeDTO.failure(MfaVerifyFailureCode.RECOVERY_CODE_INVALID);
        }
        Long tenantId = command.getTenantId();
        Long userId = command.getUserId();

        return TenantContextHolder.runWithTenant(tenantId, () -> {
            // 1. 确认用户持有有效 MFA 绑定凭证并拉取未核销恢复码哈希集合
            ExtUserMfa credential = selectActiveCredential(tenantId, userId);
            if (credential == null) {
                return MfaVerifyOutcomeDTO.failure(MfaVerifyFailureCode.NOT_ENROLLED);
            }
            List<ExtUserMfaRecovery> unusedRows = extUserMfaRecoveryMapper.selectList(
                    Wrappers.<ExtUserMfaRecovery>lambdaQuery()
                            .eq(ExtUserMfaRecovery::getTenantId, tenantId)
                            .eq(ExtUserMfaRecovery::getUserId, userId)
                            .eq(ExtUserMfaRecovery::getUsed, RECOVERY_UNUSED)
                            .orderByAsc(ExtUserMfaRecovery::getId)
            );
            if (CollectionUtils.isEmpty(unusedRows)) {
                return MfaVerifyOutcomeDTO.failure(MfaVerifyFailureCode.RECOVERY_CODE_INVALID);
            }

            // 2. 恒定扫描匹配待核销行，并以 WHERE used=0 原子条件更新拦截并发双花
            List<String> hashedCodes = unusedRows.stream()
                    .map(ExtUserMfaRecovery::getCodeHash)
                    .toList();
            RecoveryCodeMatchResult matchResult = mfaTemplate.matchRecoveryCode(command.getRecoveryCode(), hashedCodes);
            if (!matchResult.matched()
                    || matchResult.matchedIndex() < 0
                    || matchResult.matchedIndex() >= unusedRows.size()) {
                return MfaVerifyOutcomeDTO.failure(MfaVerifyFailureCode.RECOVERY_CODE_INVALID);
            }
            ExtUserMfaRecovery targetRow = unusedRows.get(matchResult.matchedIndex());
            LocalDateTime now = LocalDateTime.now();
            int updated = extUserMfaRecoveryMapper.update(
                    null,
                    Wrappers.<ExtUserMfaRecovery>lambdaUpdate()
                            .set(ExtUserMfaRecovery::getUsed, RECOVERY_USED)
                            .set(ExtUserMfaRecovery::getUsedTime, now)
                            .eq(ExtUserMfaRecovery::getId, targetRow.getId())
                            .eq(ExtUserMfaRecovery::getTenantId, tenantId)
                            .eq(ExtUserMfaRecovery::getUserId, userId)
                            .eq(ExtUserMfaRecovery::getUsed, RECOVERY_UNUSED)
            );
            if (updated <= 0) {
                return MfaVerifyOutcomeDTO.failure(MfaVerifyFailureCode.RECOVERY_CODE_INVALID);
            }

            // 3. 刷新最近 MFA 验证时间并返回剩余恢复码计数
            touchLastVerifiedTime(tenantId, credential.getId(), now);
            int remaining = countUnusedRecoveryCodes(tenantId, userId);
            return MfaVerifyOutcomeDTO.success(remaining);
        });
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public CompleteForcedMfaSetupResultDTO completeForcedSetup(CompleteForcedMfaSetupCommand command) {
        if (command == null || command.getTenantId() == null || command.getTenantId() < 0L
                || command.getUserId() == null || command.getUserId() <= 0L
                || !StringUtils.hasText(command.getTotpSecret())) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "强制首绑参数不完整");
        }
        Long tenantId = command.getTenantId();
        Long userId = command.getUserId();

        return TenantContextHolder.runWithTenant(tenantId, () -> {
            // 1. 禁止对已绑定账号重复首绑
            if (selectActiveCredential(tenantId, userId) != null) {
                throw new BusinessException(ExtAuthMfaResultCode.MFA_ALREADY_BOUND);
            }

            // 2. 先校验确认动态口令并抢占当前时间步防重放高水位，再原子加密写库并签发恢复码
            TotpOptions options = resolveTotpOptions(
                    command.getTotpAlgorithm(),
                    command.getTotpDigits(),
                    command.getTotpPeriod()
            );
            MfaVerifyFailureCode failure = verifyTotpInternal(
                    MfaStorageAccessSupport.replaySubjectKey(tenantId, userId),
                    command.getTotpSecret(),
                    command.getCode(),
                    options
            );
            if (failure != MfaVerifyFailureCode.NONE) {
                return CompleteForcedMfaSetupResultDTO.failure(failure);
            }
            List<String> recoveryCodes = insertCredentialAndRecoveryCodes(
                    tenantId,
                    userId,
                    command.getTotpSecret(),
                    options,
                    LocalDateTime.now()
            );
            return CompleteForcedMfaSetupResultDTO.success(recoveryCodes);
        });
    }

    /**
     * 在指定租户下查询目标用户当前有效（未删除）的 MFA 凭据记录。
     *
     * @param tenantId 显式定界的租户主键
     * @param userId   用户主键
     * @return 有效 MFA 凭据；未绑定时返回 {@code null}
     */
    public ExtUserMfa findActiveCredential(Long tenantId, Long userId) {
        return TenantContextHolder.runWithTenant(tenantId, () -> selectActiveCredential(tenantId, userId));
    }

    /**
     * 统计指定租户下用户当前剩余未使用的一次性恢复码数量。
     *
     * @param tenantId 显式定界的租户主键
     * @param userId   用户主键
     * @return 剩余可用恢复码数量
     */
    public int countUnusedRecoveryCodes(Long tenantId, Long userId) {
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            Long total = extUserMfaRecoveryMapper.selectCount(
                    Wrappers.<ExtUserMfaRecovery>lambdaQuery()
                            .eq(ExtUserMfaRecovery::getTenantId, tenantId)
                            .eq(ExtUserMfaRecovery::getUserId, userId)
                            .eq(ExtUserMfaRecovery::getUsed, RECOVERY_UNUSED)
            );
            return total != null ? Math.toIntExact(total) : 0;
        });
    }

    /**
     * 批量统计多个用户当前剩余未使用的一次性恢复码数量（防御分页查询 N+1 隐患）。
     *
     * @param tenantId 显式定界的租户主键
     * @param userIds  用户主键集合
     * @return {@code userId -> 剩余恢复码数量} 映射（无数据时返回空映射）
     */
    public Map<Long, Integer> countUnusedRecoveryCodesBatch(Long tenantId, Collection<Long> userIds) {
        if (tenantId == null || tenantId < 0L || CollectionUtils.isEmpty(userIds)) {
            return Collections.emptyMap();
        }
        List<Long> validIds = userIds.stream()
                .filter(id -> id != null && id > 0L)
                .distinct()
                .toList();
        if (validIds.isEmpty()) {
            return Collections.emptyMap();
        }
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            List<ExtUserMfaRecovery> rows = extUserMfaRecoveryMapper.selectList(
                    Wrappers.<ExtUserMfaRecovery>lambdaQuery()
                            .select(ExtUserMfaRecovery::getUserId)
                            .eq(ExtUserMfaRecovery::getTenantId, tenantId)
                            .in(ExtUserMfaRecovery::getUserId, validIds)
                            .eq(ExtUserMfaRecovery::getUsed, RECOVERY_UNUSED)
            );
            if (CollectionUtils.isEmpty(rows)) {
                return Collections.emptyMap();
            }
            Map<Long, Integer> counts = new LinkedHashMap<>();
            for (ExtUserMfaRecovery row : rows) {
                if (row.getUserId() != null) {
                    counts.merge(row.getUserId(), 1, Integer::sum);
                }
            }
            return counts;
        });
    }

    /**
     * 按生效租户分页查询已启用 MFA 的用户凭据台账。
     *
     * @param tenantId      生效租户主键
     * @param page          分页对象
     * @param filterUserIds 可选候选用户主键筛选集合（为空表示不按用户 ID 过滤）
     * @return 分页结果
     */
    public Page<ExtUserMfa> pageActiveCredentials(
            Long tenantId,
            Page<ExtUserMfa> page,
            Collection<Long> filterUserIds
    ) {
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            var wrapper = Wrappers.<ExtUserMfa>lambdaQuery()
                    .eq(ExtUserMfa::getTenantId, tenantId)
                    .orderByDesc(ExtUserMfa::getBoundTime)
                    .orderByDesc(ExtUserMfa::getId);
            if (!CollectionUtils.isEmpty(filterUserIds)) {
                wrapper.in(ExtUserMfa::getUserId, filterUserIds);
            }
            return extUserMfaMapper.selectPage(page, wrapper);
        });
    }

    /**
     * 基于已有凭据行固化参数校验 TOTP 口令并更新防重放水位（供个人中心二次校验调用）。
     *
     * @param tenantId   租户主键
     * @param userId     用户主键
     * @param credential 持久化凭据实体
     * @param totpCode   用户提交的动态验证码
     * @return 结构化校验失败编码；通过返回 {@link MfaVerifyFailureCode#NONE}
     */
    public MfaVerifyFailureCode verifyTotpAgainstCredential(
            Long tenantId,
            Long userId,
            ExtUserMfa credential,
            String totpCode
    ) {
        TotpOptions options = resolveTotpOptions(
                credential.getTotpAlgorithm(),
                credential.getTotpDigits(),
                credential.getTotpPeriod()
        );
        return verifyTotpInternal(
                MfaStorageAccessSupport.replaySubjectKey(tenantId, userId),
                credential.getTotpSecret(),
                totpCode,
                options
        );
    }

    /**
     * 个人中心确认新绑定时持久化 {@code ext_user_mfa} 并签发首批一次性恢复码。
     *
     * @param tenantId  归属租户主键
     * @param userId    当前用户主键
     * @param secret    明文 Base32 密钥（由 StrictEncryptTypeHandler 透明加密落库）
     * @param algorithm 固化 TOTP 摘要算法
     * @param digits    固化位数
     * @param period    固化步长周期（秒）
     * @param boundTime 激活绑定时间戳
     * @return 一次性明文恢复码列表
     */
    @Transactional(rollbackFor = Exception.class)
    public List<String> activateNewEnrollment(
            Long tenantId,
            Long userId,
            String secret,
            String algorithm,
            int digits,
            int period,
            LocalDateTime boundTime
    ) {
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            if (selectActiveCredential(tenantId, userId) != null) {
                throw new BusinessException(ExtAuthMfaResultCode.MFA_ALREADY_BOUND);
            }
            TotpOptions options = resolveTotpOptions(algorithm, digits, period);
            return insertCredentialAndRecoveryCodes(
                    tenantId,
                    userId,
                    secret,
                    options,
                    boundTime != null ? boundTime : LocalDateTime.now()
            );
        });
    }

    /**
     * 个人中心同事务自助解绑：软删 {@code ext_user_mfa}、物理清除恢复码并清理防重放水位。
     *
     * @param tenantId 归属租户主键
     * @param userId   当前用户主键
     */
    @Transactional(rollbackFor = Exception.class)
    public void unbindUserCredentials(Long tenantId, Long userId) {
        clearUserCredentialsOrThrow(tenantId, userId);
    }

    /**
     * 管理员同事务重置目标用户 MFA：软删 {@code ext_user_mfa}、物理清除恢复码并清理防重放水位。
     *
     * @param tenantId 生效租户主键
     * @param userId   目标用户主键
     */
    @Transactional(rollbackFor = Exception.class)
    public void resetUserCredentials(Long tenantId, Long userId) {
        clearUserCredentialsOrThrow(tenantId, userId);
    }

    /**
     * 个人中心同事务重新生成全部一次性恢复码：物理清除旧恢复码并落库新批次，同步刷新 {@code recovery_regenerated_time}。
     *
     * @param tenantId 归属租户主键
     * @param userId   当前用户主键
     * @return 新签发的一次性明文恢复码列表
     */
    @Transactional(rollbackFor = Exception.class)
    public List<String> regenerateUserRecoveryCodes(Long tenantId, Long userId) {
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtUserMfa existing = selectActiveCredential(tenantId, userId);
            if (existing == null) {
                throw new BusinessException(ExtAuthMfaResultCode.MFA_NOT_BOUND);
            }
            extUserMfaRecoveryMapper.delete(
                    Wrappers.<ExtUserMfaRecovery>lambdaQuery()
                            .eq(ExtUserMfaRecovery::getTenantId, tenantId)
                            .eq(ExtUserMfaRecovery::getUserId, userId)
            );
            LocalDateTime now = LocalDateTime.now();
            List<String> plainCodes = saveNewRecoveryCodeBatch(tenantId, userId, now);
            extUserMfaMapper.update(
                    null,
                    Wrappers.<ExtUserMfa>lambdaUpdate()
                            .set(ExtUserMfa::getRecoveryRegeneratedTime, now)
                            .eq(ExtUserMfa::getId, existing.getId())
                            .eq(ExtUserMfa::getTenantId, tenantId)
            );
            return plainCodes;
        });
    }

    /**
     * 响应系统用户批量删除事件，在同一物理事务与工作租户隔离内彻底清除被删用户的 MFA 凭据、恢复码与防重放状态。
     *
     * @param tenantId 被删除用户所属租户主键
     * @param userIds  被删除用户主键列表
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteCredentialsForDeletedUsers(Long tenantId, List<Long> userIds) {
        if (tenantId == null || tenantId < 0L || CollectionUtils.isEmpty(userIds)) {
            return;
        }
        List<Long> validUserIds = userIds.stream()
                .filter(id -> id != null && id > 0L)
                .distinct()
                .toList();
        if (validUserIds.isEmpty()) {
            return;
        }
        TenantContextHolder.runWithTenant(tenantId, () -> {
            List<Long> credentialIds = extUserMfaMapper.selectList(
                            Wrappers.<ExtUserMfa>lambdaQuery()
                                    .select(ExtUserMfa::getId)
                                    .eq(ExtUserMfa::getTenantId, tenantId)
                                    .in(ExtUserMfa::getUserId, validUserIds)
                    ).stream()
                    .map(ExtUserMfa::getId)
                    .filter(Objects::nonNull)
                    .toList();
            if (!credentialIds.isEmpty()) {
                extUserMfaMapper.deleteByIds(credentialIds);
            }
            extUserMfaRecoveryMapper.delete(
                    Wrappers.<ExtUserMfaRecovery>lambdaQuery()
                            .eq(ExtUserMfaRecovery::getTenantId, tenantId)
                            .in(ExtUserMfaRecovery::getUserId, validUserIds)
            );
            for (Long uid : validUserIds) {
                mfaTemplate.clearReplayState(MfaStorageAccessSupport.replaySubjectKey(tenantId, uid));
            }
        });
    }

    private void clearUserCredentialsOrThrow(Long tenantId, Long userId) {
        TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtUserMfa existing = selectActiveCredential(tenantId, userId);
            if (existing == null) {
                throw new BusinessException(ExtAuthMfaResultCode.MFA_NOT_BOUND);
            }
            int affected = extUserMfaMapper.deleteByIds(List.of(existing.getId()));
            if (affected <= 0) {
                throw new BusinessException(ExtAuthMfaResultCode.MFA_NOT_BOUND);
            }
            extUserMfaRecoveryMapper.delete(
                    Wrappers.<ExtUserMfaRecovery>lambdaQuery()
                            .eq(ExtUserMfaRecovery::getTenantId, tenantId)
                            .eq(ExtUserMfaRecovery::getUserId, userId)
            );
            mfaTemplate.clearReplayState(MfaStorageAccessSupport.replaySubjectKey(tenantId, userId));
        });
    }

    private ExtUserMfa selectActiveCredential(Long tenantId, Long userId) {
        return extUserMfaMapper.selectOne(
                Wrappers.<ExtUserMfa>lambdaQuery()
                        .eq(ExtUserMfa::getTenantId, tenantId)
                        .eq(ExtUserMfa::getUserId, userId)
        );
    }

    private void touchLastVerifiedTime(Long tenantId, Long id, LocalDateTime now) {
        extUserMfaMapper.update(
                null,
                Wrappers.<ExtUserMfa>lambdaUpdate()
                        .set(ExtUserMfa::getLastVerifiedTime, now)
                        .eq(ExtUserMfa::getId, id)
                        .eq(ExtUserMfa::getTenantId, tenantId)
        );
    }

    private List<String> insertCredentialAndRecoveryCodes(
            Long tenantId,
            Long userId,
            String secret,
            TotpOptions options,
            LocalDateTime now
    ) {
        ExtUserMfa entity = new ExtUserMfa();
        entity.setTenantId(tenantId);
        entity.setUserId(userId);
        entity.setTotpSecret(secret);
        entity.setTotpAlgorithm(options.getAlgorithm().getCode());
        entity.setTotpDigits(options.getDigits());
        entity.setTotpPeriod((int) options.getPeriod().getSeconds());
        entity.setBoundTime(now);
        entity.setLastVerifiedTime(now);
        try {
            extUserMfaMapper.insert(entity);
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(ExtAuthMfaResultCode.MFA_ALREADY_BOUND, ex);
        }
        extUserMfaRecoveryMapper.delete(
                Wrappers.<ExtUserMfaRecovery>lambdaQuery()
                        .eq(ExtUserMfaRecovery::getTenantId, tenantId)
                        .eq(ExtUserMfaRecovery::getUserId, userId)
        );
        return saveNewRecoveryCodeBatch(tenantId, userId, now);
    }

    private List<String> saveNewRecoveryCodeBatch(Long tenantId, Long userId, LocalDateTime now) {
        RecoveryCodeBatch batch = mfaTemplate.generateRecoveryCodes();
        List<String> hashedCodes = batch.hashedCodes();
        List<ExtUserMfaRecovery> entities = new ArrayList<>(hashedCodes.size());
        for (String codeHash : hashedCodes) {
            ExtUserMfaRecovery row = new ExtUserMfaRecovery();
            row.setTenantId(tenantId);
            row.setUserId(userId);
            row.setCodeHash(codeHash);
            row.setUsed(RECOVERY_UNUSED);
            row.setCreateTime(now);
            entities.add(row);
        }
        for (ExtUserMfaRecovery row : entities) {
            extUserMfaRecoveryMapper.insert(row);
        }
        return batch.plainCodes();
    }

    private MfaVerifyFailureCode verifyTotpInternal(
            String subjectKey,
            String secret,
            String code,
            TotpOptions options
    ) {
        try {
            TotpVerifyResult verifyResult = mfaTemplate.verifyTotp(
                    subjectKey,
                    secret,
                    code,
                    Instant.now(),
                    options
            );
            if (verifyResult.valid()) {
                return MfaVerifyFailureCode.NONE;
            }
            MfaVerifyFailureReason reason = verifyResult.failureReason();
            return switch (reason) {
                case INVALID_FORMAT -> MfaVerifyFailureCode.TOTP_FORMAT_INVALID;
                case REPLAYED -> MfaVerifyFailureCode.TOTP_REPLAYED;
                case MISMATCH, NONE -> MfaVerifyFailureCode.TOTP_INVALID;
            };
        } catch (BusinessException ex) {
            if (MfaResultCode.REPLAY_GUARD_UNAVAILABLE.getCode().equals(ex.getCode())) {
                return MfaVerifyFailureCode.REPLAY_GUARD_UNAVAILABLE;
            }
            if (MfaResultCode.TOTP_CODE_FORMAT_INVALID.getCode().equals(ex.getCode())) {
                return MfaVerifyFailureCode.TOTP_FORMAT_INVALID;
            }
            if (MfaResultCode.TOTP_CODE_REPLAYED.getCode().equals(ex.getCode())) {
                return MfaVerifyFailureCode.TOTP_REPLAYED;
            }
            if (MfaResultCode.TOTP_CODE_INVALID.getCode().equals(ex.getCode())) {
                return MfaVerifyFailureCode.TOTP_INVALID;
            }
            throw ex;
        }
    }

    private static TotpOptions resolveTotpOptions(String algorithmCode, Integer digits, Integer periodSeconds) {
        TotpAlgorithm algorithm = StringUtils.hasText(algorithmCode)
                ? TotpAlgorithm.fromCode(algorithmCode)
                : TotpAlgorithm.SHA1;
        int resolvedDigits = digits != null && digits > 0 ? digits : 6;
        int resolvedPeriod = periodSeconds != null && periodSeconds > 0 ? periodSeconds : 30;
        return TotpOptions.builder()
                .algorithm(algorithm)
                .digits(resolvedDigits)
                .period(Duration.ofSeconds(resolvedPeriod))
                .build();
    }
}
