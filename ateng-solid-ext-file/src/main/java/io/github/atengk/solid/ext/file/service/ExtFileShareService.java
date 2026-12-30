package io.github.atengk.solid.ext.file.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.mybatisplus.util.PageUtil;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.file.entity.ExtFile;
import io.github.atengk.solid.ext.file.entity.ExtFileShare;
import io.github.atengk.solid.ext.file.enums.ExtFileBizScope;
import io.github.atengk.solid.ext.file.enums.ExtFileResultCode;
import io.github.atengk.solid.ext.file.enums.ExtFileShareStatus;
import io.github.atengk.solid.ext.file.mapper.ExtFileMapper;
import io.github.atengk.solid.ext.file.mapper.ExtFileShareMapper;
import io.github.atengk.solid.ext.file.properties.SolidExtFileProperties;
import io.github.atengk.solid.ext.file.request.FileShareAccessRequest;
import io.github.atengk.solid.ext.file.request.FileShareCreateRequest;
import io.github.atengk.solid.ext.file.request.FileSharePageQueryRequest;
import io.github.atengk.solid.ext.file.support.ExtFileAccessControlSupport;
import io.github.atengk.solid.ext.file.support.ExtFileAccessUrlSupport;
import io.github.atengk.solid.ext.file.support.ExtFileContextSupport;
import io.github.atengk.solid.ext.file.support.ExtFileShareVerifyGuard;
import io.github.atengk.solid.ext.file.support.ExtFileUploadSupport;
import io.github.atengk.solid.ext.file.vo.FileAccessUrlVO;
import io.github.atengk.solid.ext.file.vo.FileShareAccessVO;
import io.github.atengk.solid.ext.file.vo.FileSharePublicMetaVO;
import io.github.atengk.solid.ext.file.vo.FileShareVO;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 受控文件外链分享治理与公开匿名两步提取服务。
 * <p>
 * 主流程概览：
 * 1. 个人外链（{@code /my/shares}）：强锁定归属租户 {@code ownerTenantId} 与本人文件，本人列表安全回显自己设置的提取码以便复制。
 * 2. 后台外链治理（{@code /shares}）：受 {@code ext:file:share:manage} 保护，管理列表恒不返回他人提取码明文（仅暴露 {@code hasExtractCode} 布尔态）。
 * 3. 公开两步提取（{@code /public/ext/file/share/**}）：零信赖外部租户头，按 {@code share_code} 反查租户并复核租户可用与源文件未删；
 *    提取码防爆破（5 次错锁 15 分钟）+ 恒定时间比对 + 单条原子 SQL 限次扣减 + 签发 3 分钟强制 {@code attachment} 预签名链接。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-30
 */
@RequiredArgsConstructor
public class ExtFileShareService {

    private static final int SHARE_CODE_LENGTH = 12;
    private static final int MAX_SHARE_CODE_RETRIES = 5;
    private static final String SHARE_CODE_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz";
    private static final Pattern EXTRACT_CODE_PATTERN = Pattern.compile("^[a-zA-Z0-9]{4,8}$");
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final ExtFileShareMapper extFileShareMapper;
    private final ExtFileMapper extFileMapper;
    private final SolidExtFileProperties extFileProperties;
    private final ExtFileAccessControlSupport accessControlSupport;
    private final ExtFileShareVerifyGuard verifyGuard;
    private final ObjectProvider<StorageOperations> storageOperationsProvider;
    private final ObjectProvider<RemoteTenantService> remoteTenantServiceProvider;

    // ==================== 个人空间外链管理 ====================

    /**
     * 个人空间为本人上传的文件创建受控外链（强锁定归属租户与本人文件，响应回显创建人设置的提取码）。
     *
     * @param request 创建外链参数
     * @return 创建成功的外链视图
     */
    public FileShareVO createMyShare(FileShareCreateRequest request) {
        ExtFileAccessControlSupport.PersonalActor actor = accessControlSupport.requirePersonalActorWithPackageGate();
        ExtFile targetFile = requireFileInTenant(actor.ownerTenantId(), request.getFileId());
        if (!Objects.equals(targetFile.getUploadUserId(), actor.userId())) {
            throw new BusinessException(
                    ExtFileResultCode.FILE_PERSONAL_SCOPE_FORBIDDEN,
                    "个人空间仅允许为本人上传的文件创建外链"
            );
        }
        return doCreateShare(actor.ownerTenantId(), actor.userId(), actor.userName(), targetFile, request, true);
    }

    /**
     * 个人空间分页查询本人创建的受控外链（支持回显自己设置的提取码便于一键复制）。
     *
     * @param query 分页与筛选参数
     * @return 个人外链分页结果
     */
    public PageResult<FileShareVO> pageMyShares(FileSharePageQueryRequest query) {
        ExtFileAccessControlSupport.PersonalActor actor = accessControlSupport.requirePersonalActorWithPackageGate();
        return doPageShares(actor.ownerTenantId(), actor.userId(), query, true);
    }

    /**
     * 个人空间撤销本人创建的受控外链。
     *
     * @param shareId 外链主键
     */
    public void revokeMyShare(Long shareId) {
        ExtFileAccessControlSupport.PersonalActor actor = accessControlSupport.requirePersonalActorWithPackageGate();
        ExtFileShare existing = requireShareInTenant(actor.ownerTenantId(), shareId);
        if (!Objects.equals(existing.getCreatorUserId(), actor.userId())) {
            throw new BusinessException(
                    ExtFileResultCode.FILE_PERSONAL_SCOPE_FORBIDDEN,
                    "无权撤销其他用户创建的外链分享"
            );
        }
        doRevokeShare(actor.ownerTenantId(), existing, actor.userName());
    }

    // ==================== 后台全租户外链治理 ====================

    /**
     * 管理台为当前工作租户下的任意有效附件创建受控外链。
     *
     * @param request 创建外链参数
     * @return 创建成功的外链视图
     */
    public FileShareVO createAdminShare(FileShareCreateRequest request) {
        Long tenantId = accessControlSupport.requireEffectiveTenantIdWithPackageGate();
        ExtFileUploadSupport.OperatorSnapshot operator = ExtFileUploadSupport.resolveCurrentOperator();
        ExtFile targetFile = requireFileInTenant(tenantId, request.getFileId());
        return doCreateShare(tenantId, operator.userId(), operator.userName(), targetFile, request, true);
    }

    /**
     * 管理台分页治理当前工作租户下全部受控外链（严禁暴露任何提取码明文，仅返回 {@code hasExtractCode} 布尔态）。
     *
     * @param query 分页与筛选参数
     * @return 全租户外链治理分页结果
     */
    public PageResult<FileShareVO> pageAdminShares(FileSharePageQueryRequest query) {
        Long tenantId = accessControlSupport.requireEffectiveTenantIdWithPackageGate();
        return doPageShares(tenantId, null, query, false);
    }

    /**
     * 管理台强制撤销当前工作租户下的任意受控外链。
     *
     * @param shareId 外链主键
     */
    public void revokeAdminShare(Long shareId) {
        Long tenantId = accessControlSupport.requireEffectiveTenantIdWithPackageGate();
        ExtFileUploadSupport.OperatorSnapshot operator = ExtFileUploadSupport.resolveCurrentOperator();
        ExtFileShare existing = requireShareInTenant(tenantId, shareId);
        doRevokeShare(tenantId, existing, operator.userName());
    }

    // ==================== 公开匿名两步提取 ====================

    /**
     * 公开匿名查询受控外链脱敏元信息（严禁暴露 {@code objectKey}、{@code tenantId} 与上传人/创建人隐私）。
     *
     * @param shareCode 公开分享短码
     * @return 脱敏元信息视图
     */
    public FileSharePublicMetaVO getPublicShareMeta(String shareCode) {
        ExtFileShare share = requireShareByCodePublic(shareCode);
        if (!isTenantAvailable(share.getTenantId())) {
            throw new BusinessException(ExtFileResultCode.FILE_SHARE_NOT_FOUND);
        }
        ExtFile file = findActiveFileInTenant(share.getTenantId(), share.getFileId());
        if (file == null) {
            throw new BusinessException(ExtFileResultCode.FILE_SHARE_NOT_FOUND, "源文件已删除或不存在，外链已失效");
        }

        LocalDateTime now = LocalDateTime.now(ExtFileAccessUrlSupport.SHANGHAI_ZONE);
        Integer maxDownloads = share.getMaxDownloads();
        int usedDownloads = share.getDownloadCount() != null ? share.getDownloadCount() : 0;
        Integer remainingDownloads = maxDownloads != null ? Math.max(0, maxDownloads - usedDownloads) : null;
        boolean notExpired = share.getExpireTime() == null || share.getExpireTime().isAfter(now);
        boolean active = Integer.valueOf(ExtFileShareStatus.CODE_ACTIVE).equals(share.getStatus());
        boolean underLimit = remainingDownloads == null || remainingDownloads > 0;

        return FileSharePublicMetaVO.builder()
                .shareCode(share.getShareCode())
                .originalName(file.getOriginalName())
                .fileSize(file.getFileSize())
                .fileExt(file.getFileExt())
                .hasExtractCode(isExtractCodeEnabled(share))
                .expireTime(share.getExpireTime())
                .maxDownloads(maxDownloads)
                .remainingDownloads(remainingDownloads)
                .available(active && notExpired && underLimit)
                .build();
    }

    /**
     * 公开匿名校验受控外链与提取码，原子扣减下载次数并签发 3 分钟强制 {@code attachment} 预签名下载链接。
     *
     * @param shareCode 公开分享短码
     * @param request   提取校验请求（含可选提取码）
     * @param clientIp  客户端来源 IP（用于防爆破计数与锁定）
     * @return 短效强制下载链接响应
     */
    public FileShareAccessVO accessPublicShare(
            String shareCode,
            FileShareAccessRequest request,
            String clientIp
    ) {
        // 1. 零信赖反查外链并核验归属租户、状态、有效期与源文件存活性
        ExtFileShare share = requireShareByCodePublic(shareCode);
        if (!isTenantAvailable(share.getTenantId())) {
            throw new BusinessException(ExtFileResultCode.FILE_SHARE_NOT_FOUND);
        }

        LocalDateTime now = LocalDateTime.now(ExtFileAccessUrlSupport.SHANGHAI_ZONE);
        if (!Integer.valueOf(ExtFileShareStatus.CODE_ACTIVE).equals(share.getStatus())
                || (share.getExpireTime() != null && !share.getExpireTime().isAfter(now))) {
            throw new BusinessException(ExtFileResultCode.FILE_SHARE_EXPIRED_OR_REVOKED);
        }

        ExtFile file = findActiveFileInTenant(share.getTenantId(), share.getFileId());
        if (file == null) {
            throw new BusinessException(ExtFileResultCode.FILE_SHARE_NOT_FOUND, "源文件已删除或不存在，外链已失效");
        }

        int currentDownloads = share.getDownloadCount() != null ? share.getDownloadCount() : 0;
        if (share.getMaxDownloads() != null && currentDownloads >= share.getMaxDownloads()) {
            throw new BusinessException(ExtFileResultCode.FILE_SHARE_DOWNLOAD_LIMIT_EXCEEDED);
        }

        // 2. 提取码防爆破锁定检查与恒定时间比对
        if (isExtractCodeEnabled(share)) {
            if (verifyGuard.isLocked(share.getShareCode(), clientIp)) {
                throw new BusinessException(ExtFileResultCode.FILE_SHARE_LOCKED);
            }
            String provided = request != null && request.getExtractCode() != null
                    ? request.getExtractCode().trim()
                    : "";
            String expected = share.getExtractCodeEnc() != null ? share.getExtractCodeEnc() : "";
            if (provided.isEmpty() || !constantTimeEquals(expected, provided)) {
                boolean lockedNow = verifyGuard.recordFailure(share.getShareCode(), clientIp);
                if (lockedNow) {
                    throw new BusinessException(ExtFileResultCode.FILE_SHARE_LOCKED);
                }
                throw new BusinessException(ExtFileResultCode.FILE_SHARE_EXTRACT_CODE_INVALID);
            }
            verifyGuard.clearFailures(share.getShareCode(), clientIp);
        }

        // 3. 单条原子条件 SQL 扣减可下载次数，彻底杜绝并发超发
        int updatedRows = TenantContextHolder.runWithTenant(
                share.getTenantId(),
                () -> extFileShareMapper.incrementDownloadCountAtomically(share.getTenantId(), share.getId(), now)
        );
        if (updatedRows == 0) {
            ExtFileShare latest = requireShareByCodePublic(share.getShareCode());
            if (!Integer.valueOf(ExtFileShareStatus.CODE_ACTIVE).equals(latest.getStatus())
                    || (latest.getExpireTime() != null && !latest.getExpireTime().isAfter(now))) {
                throw new BusinessException(ExtFileResultCode.FILE_SHARE_EXPIRED_OR_REVOKED);
            }
            throw new BusinessException(ExtFileResultCode.FILE_SHARE_DOWNLOAD_LIMIT_EXCEEDED);
        }

        // 4. 签发短效强制 attachment 预签名下载链接（默认 3 分钟）
        StorageOperations storage = requireStorageOperations();
        FileAccessUrlVO downloadVo = ExtFileAccessUrlSupport.resolveForcedAttachmentPresignedUrl(
                file,
                extFileProperties.getShareDownloadUrlTtl(),
                storage
        );
        Integer remainingAfter = share.getMaxDownloads() != null
                ? Math.max(0, share.getMaxDownloads() - (currentDownloads + 1))
                : null;

        return FileShareAccessVO.builder()
                .shareCode(share.getShareCode())
                .originalName(file.getOriginalName())
                .fileSize(file.getFileSize())
                .downloadUrl(downloadVo.getUrl())
                .expireAt(downloadVo.getExpireAt())
                .remainingDownloads(remainingAfter)
                .build();
    }

    /**
     * 离职删人联动：批量撤销指定员工名下全部处于生效态的外链分享，不触碰企业附件台账文件本身。
     *
     * @param tenantId 归属租户主键
     * @param userId   被删除员工主键
     * @return 实际撤销外链条数
     */
    public int revokeActiveSharesForDeletedUser(Long tenantId, Long userId) {
        if (tenantId == null || userId == null || userId <= 0L) {
            return 0;
        }
        LocalDateTime now = LocalDateTime.now(ExtFileAccessUrlSupport.SHANGHAI_ZONE);
        return TenantContextHolder.runWithTenant(
                tenantId,
                () -> extFileShareMapper.revokeActiveSharesByCreator(tenantId, userId, now, "SYSTEM")
        );
    }

    // ==================== 内部核心实现 ====================

    private FileShareVO doCreateShare(
            Long tenantId,
            Long creatorUserId,
            String creatorUserName,
            ExtFile targetFile,
            FileShareCreateRequest request,
            boolean includeExtractCode
    ) {
        LocalDateTime now = LocalDateTime.now(ExtFileAccessUrlSupport.SHANGHAI_ZONE);
        LocalDateTime expireTime = resolveAndValidateExpireTime(request, now);
        String extractCode = normalizeAndValidateExtractCode(request.getExtractCode());
        Integer maxDownloads = validateMaxDownloads(request.getMaxDownloads());

        ExtFileShare entity = new ExtFileShare();
        entity.setTenantId(tenantId);
        entity.setFileId(targetFile.getId());
        entity.setExtractCodeEnc(extractCode);
        entity.setHasExtractCode(extractCode != null ? 1 : 0);
        entity.setExpireTime(expireTime);
        entity.setMaxDownloads(maxDownloads);
        entity.setDownloadCount(0);
        entity.setStatus(ExtFileShareStatus.CODE_ACTIVE);
        entity.setCreatorUserId(creatorUserId);
        entity.setCreatorUserName(creatorUserName != null ? creatorUserName : "");

        boolean inserted = false;
        for (int attempt = 0; attempt < MAX_SHARE_CODE_RETRIES; attempt++) {
            entity.setShareCode(generateShareCode());
            try {
                TenantContextHolder.runWithTenant(tenantId, () -> extFileShareMapper.insert(entity));
                inserted = true;
                break;
            } catch (DuplicateKeyException ignored) {
                // 短码碰撞极小概率重试
            }
        }
        if (!inserted) {
            throw new BusinessException(ExtFileResultCode.FILE_STORAGE_UNAVAILABLE, "生成唯一外链分享短码失败，请重试");
        }
        return toVO(entity, targetFile, includeExtractCode);
    }

    private PageResult<FileShareVO> doPageShares(
            Long tenantId,
            Long creatorUserIdFilter,
            FileSharePageQueryRequest query,
            boolean includeExtractCode
    ) {
        FileSharePageQueryRequest safeQuery = query != null ? query : new FileSharePageQueryRequest();
        Integer statusCode = parseOptionalStatus(safeQuery.getStatus());
        String shareCode = ExtFileContextSupport.trimToNull(safeQuery.getShareCode());
        String nameKeyword = ExtFileContextSupport.trimToNull(safeQuery.getOriginalName());

        Set<Long> matchedFileIdsByName = null;
        if (nameKeyword != null) {
            LambdaQueryWrapper<ExtFile> fileNameWrapper = Wrappers.<ExtFile>lambdaQuery()
                    .select(ExtFile::getId)
                    .eq(ExtFile::getTenantId, tenantId);
            ExtFileContextSupport.applyContainsLike(fileNameWrapper, ExtFile::getOriginalName, nameKeyword);
            List<ExtFile> matchedFiles = TenantContextHolder.runWithTenant(
                    tenantId, () -> extFileMapper.selectList(fileNameWrapper)
            );
            if (CollectionUtils.isEmpty(matchedFiles)) {
                return PageResult.empty();
            }
            matchedFileIdsByName = matchedFiles.stream().map(ExtFile::getId).collect(Collectors.toSet());
        }

        Page<ExtFileShare> pageRequest = PageUtil.toPage(
                safeQuery, ExtFileShare.class, true, ExtFileContextSupport.DEFAULT_MAX_PAGE_SIZE
        );
        LambdaQueryWrapper<ExtFileShare> wrapper = Wrappers.<ExtFileShare>lambdaQuery()
                .eq(ExtFileShare::getTenantId, tenantId)
                .eq(creatorUserIdFilter != null, ExtFileShare::getCreatorUserId, creatorUserIdFilter)
                .eq(statusCode != null, ExtFileShare::getStatus, statusCode)
                .eq(shareCode != null, ExtFileShare::getShareCode, shareCode)
                .eq(safeQuery.getFileId() != null, ExtFileShare::getFileId, safeQuery.getFileId())
                .in(matchedFileIdsByName != null, ExtFileShare::getFileId, matchedFileIdsByName);
        if (CollectionUtils.isEmpty(pageRequest.orders())) {
            wrapper.orderByDesc(ExtFileShare::getCreateTime).orderByDesc(ExtFileShare::getId);
        }

        Page<ExtFileShare> result = TenantContextHolder.runWithTenant(
                tenantId, () -> extFileShareMapper.selectPage(pageRequest, wrapper)
        );
        if (result == null || CollectionUtils.isEmpty(result.getRecords())) {
            return ExtFileContextSupport.toPageResult(result, s -> toVO(s, null, includeExtractCode));
        }

        // 批量回填关联附件元信息，零 N+1 查询
        Set<Long> fileIds = result.getRecords().stream()
                .map(ExtFileShare::getFileId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Long, ExtFile> fileMap = loadFileMapInTenant(tenantId, fileIds);
        return ExtFileContextSupport.toPageResult(
                result,
                share -> toVO(share, fileMap.get(share.getFileId()), includeExtractCode)
        );
    }

    private void doRevokeShare(Long tenantId, ExtFileShare existing, String operator) {
        if (Integer.valueOf(ExtFileShareStatus.CODE_REVOKED).equals(existing.getStatus())) {
            return;
        }
        LocalDateTime now = LocalDateTime.now(ExtFileAccessUrlSupport.SHANGHAI_ZONE);
        TenantContextHolder.runWithTenant(tenantId, () -> extFileShareMapper.update(
                null,
                Wrappers.<ExtFileShare>lambdaUpdate()
                        .eq(ExtFileShare::getTenantId, tenantId)
                        .eq(ExtFileShare::getId, existing.getId())
                        .eq(ExtFileShare::getStatus, ExtFileShareStatus.CODE_ACTIVE)
                        .set(ExtFileShare::getStatus, ExtFileShareStatus.CODE_REVOKED)
                        .set(ExtFileShare::getRevokedTime, now)
                        .set(ExtFileShare::getUpdateBy, StringUtils.hasText(operator) ? operator : "SYSTEM")
                        .set(ExtFileShare::getUpdateTime, now)
        ));
    }

    private LocalDateTime resolveAndValidateExpireTime(FileShareCreateRequest request, LocalDateTime now) {
        int maxDays = extFileProperties.getShareMaxExpireDays();
        LocalDateTime maxAllowed = now.plusDays(maxDays);

        if (Boolean.TRUE.equals(request.getPermanent())) {
            if (!extFileProperties.isShareAllowPermanent()) {
                throw new BusinessException(
                        ExtFileResultCode.FILE_SHARE_INVALID_PARAMS,
                        "系统当前禁止创建永不过期外链，有效期不得超过 " + maxDays + " 天"
                );
            }
            return null;
        }
        if (request.getExpireTime() != null) {
            LocalDateTime target = request.getExpireTime();
            if (!target.isAfter(now) || target.isAfter(maxAllowed)) {
                throw new BusinessException(
                        ExtFileResultCode.FILE_SHARE_INVALID_PARAMS,
                        "外链过期时间必须晚于当前时间且不得超过 " + maxDays + " 天"
                );
            }
            return target;
        }
        if (request.getExpireDays() != null) {
            int days = request.getExpireDays();
            if (days < 1 || days > maxDays) {
                throw new BusinessException(
                        ExtFileResultCode.FILE_SHARE_INVALID_PARAMS,
                        "外链有效天数必须介于 1 ~ " + maxDays + " 天之间"
                );
            }
            return now.plusDays(days);
        }
        return now.plusDays(extFileProperties.getShareDefaultExpireDays());
    }

    private String normalizeAndValidateExtractCode(String rawExtractCode) {
        if (!StringUtils.hasText(rawExtractCode)) {
            return null;
        }
        String trimmed = rawExtractCode.trim();
        if (!EXTRACT_CODE_PATTERN.matcher(trimmed).matches()) {
            throw new BusinessException(
                    ExtFileResultCode.FILE_SHARE_INVALID_PARAMS,
                    "提取码仅支持 4 ~ 8 位字母或数字组合"
            );
        }
        return trimmed;
    }

    private Integer validateMaxDownloads(Integer maxDownloads) {
        if (maxDownloads == null) {
            return null;
        }
        int cap = extFileProperties.getShareMaxDownloadsCap();
        if (maxDownloads < 1 || maxDownloads > cap) {
            throw new BusinessException(
                    ExtFileResultCode.FILE_SHARE_INVALID_PARAMS,
                    "最大下载次数必须介于 1 ~ " + cap + " 之间"
            );
        }
        return maxDownloads;
    }

    private Integer parseOptionalStatus(String rawStatus) {
        if (!StringUtils.hasText(rawStatus)) {
            return null;
        }
        String upper = rawStatus.trim().toUpperCase(Locale.ROOT);
        if (ExtFileShareStatus.LABEL_ACTIVE.equals(upper) || "0".equals(upper)) {
            return ExtFileShareStatus.CODE_ACTIVE;
        }
        if (ExtFileShareStatus.LABEL_REVOKED.equals(upper) || "1".equals(upper)) {
            return ExtFileShareStatus.CODE_REVOKED;
        }
        throw new BusinessException(
                ExtFileResultCode.FILE_SHARE_INVALID_PARAMS,
                "外链状态筛选仅支持 ACTIVE 或 REVOKED"
        );
    }

    private ExtFile requireFileInTenant(Long tenantId, Long fileId) {
        ExtFile file = findActiveFileInTenant(tenantId, fileId);
        if (file == null) {
            throw new BusinessException(ExtFileResultCode.FILE_NOT_FOUND);
        }
        return file;
    }

    private ExtFile findActiveFileInTenant(Long tenantId, Long fileId) {
        if (fileId == null || fileId <= 0L) {
            return null;
        }
        return TenantContextHolder.runWithTenant(tenantId, () -> extFileMapper.selectOne(
                Wrappers.<ExtFile>lambdaQuery()
                        .eq(ExtFile::getTenantId, tenantId)
                        .eq(ExtFile::getId, fileId)
        ));
    }

    private ExtFileShare requireShareInTenant(Long tenantId, Long shareId) {
        if (shareId == null || shareId <= 0L) {
            throw new BusinessException(ExtFileResultCode.FILE_SHARE_NOT_FOUND);
        }
        ExtFileShare share = TenantContextHolder.runWithTenant(tenantId, () -> extFileShareMapper.selectOne(
                Wrappers.<ExtFileShare>lambdaQuery()
                        .eq(ExtFileShare::getTenantId, tenantId)
                        .eq(ExtFileShare::getId, shareId)
        ));
        if (share == null) {
            throw new BusinessException(ExtFileResultCode.FILE_SHARE_NOT_FOUND);
        }
        return share;
    }

    private ExtFileShare requireShareByCodePublic(String shareCode) {
        String normalized = ExtFileContextSupport.trimToNull(shareCode);
        if (normalized == null || normalized.length() > 32) {
            throw new BusinessException(ExtFileResultCode.FILE_SHARE_NOT_FOUND);
        }
        ExtFileShare share = TenantContextHolder.runWithoutTenant(() -> extFileShareMapper.selectOne(
                Wrappers.<ExtFileShare>lambdaQuery()
                        .eq(ExtFileShare::getShareCode, normalized)
        ));
        if (share == null) {
            throw new BusinessException(ExtFileResultCode.FILE_SHARE_NOT_FOUND);
        }
        return share;
    }

    private Map<Long, ExtFile> loadFileMapInTenant(Long tenantId, Set<Long> fileIds) {
        if (CollectionUtils.isEmpty(fileIds)) {
            return Collections.emptyMap();
        }
        List<ExtFile> files = TenantContextHolder.runWithTenant(tenantId, () -> extFileMapper.selectList(
                Wrappers.<ExtFile>lambdaQuery()
                        .select(ExtFile::getId, ExtFile::getOriginalName, ExtFile::getFileSize,
                                ExtFile::getFileExt, ExtFile::getBizScope)
                        .eq(ExtFile::getTenantId, tenantId)
                        .in(ExtFile::getId, fileIds)
        ));
        if (CollectionUtils.isEmpty(files)) {
            return Collections.emptyMap();
        }
        Map<Long, ExtFile> map = new HashMap<>(files.size());
        for (ExtFile file : files) {
            map.put(file.getId(), file);
        }
        return map;
    }

    private boolean isTenantAvailable(Long tenantId) {
        if (tenantId == null) {
            return false;
        }
        if (SolidConstants.PLATFORM_TENANT_ID.equals(tenantId)) {
            return true;
        }
        RemoteTenantService remoteTenantService = remoteTenantServiceProvider != null
                ? remoteTenantServiceProvider.getIfAvailable()
                : null;
        return remoteTenantService == null || remoteTenantService.isTenantAvailable(tenantId);
    }

    private StorageOperations requireStorageOperations() {
        StorageOperations storage = storageOperationsProvider.getIfAvailable();
        if (storage == null) {
            throw new BusinessException(ExtFileResultCode.FILE_STORAGE_UNAVAILABLE, "对象存储服务未启用");
        }
        return storage;
    }

    private static boolean isExtractCodeEnabled(ExtFileShare share) {
        return Integer.valueOf(1).equals(share.getHasExtractCode())
                || StringUtils.hasText(share.getExtractCodeEnc());
    }

    private static boolean constantTimeEquals(String expected, String actual) {
        if (expected == null || actual == null) {
            return false;
        }
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                actual.getBytes(StandardCharsets.UTF_8)
        );
    }

    private static String generateShareCode() {
        StringBuilder sb = new StringBuilder(SHARE_CODE_LENGTH);
        for (int i = 0; i < SHARE_CODE_LENGTH; i++) {
            sb.append(SHARE_CODE_ALPHABET.charAt(SECURE_RANDOM.nextInt(SHARE_CODE_ALPHABET.length())));
        }
        return sb.toString();
    }

    private static FileShareVO toVO(ExtFileShare share, ExtFile file, boolean includeExtractCode) {
        boolean hasCode = isExtractCodeEnabled(share);
        return FileShareVO.builder()
                .id(share.getId())
                .fileId(share.getFileId())
                .originalName(file != null ? file.getOriginalName() : null)
                .fileSize(file != null ? file.getFileSize() : null)
                .fileExt(file != null ? file.getFileExt() : null)
                .bizScope(file != null ? ExtFileBizScope.normalizeOrDefault(file.getBizScope()) : null)
                .fileDeleted(file == null)
                .shareCode(share.getShareCode())
                .hasExtractCode(hasCode)
                .extractCode(includeExtractCode && hasCode ? share.getExtractCodeEnc() : null)
                .expireTime(share.getExpireTime())
                .maxDownloads(share.getMaxDownloads())
                .downloadCount(share.getDownloadCount() != null ? share.getDownloadCount() : 0)
                .status(ExtFileShareStatus.toLabel(share.getStatus()))
                .revokedTime(share.getRevokedTime())
                .creatorUserId(share.getCreatorUserId())
                .creatorUserName(share.getCreatorUserName())
                .createTime(share.getCreateTime())
                .build();
    }
}
