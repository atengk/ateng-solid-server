package io.github.atengk.solid.ext.auth.mfa.storage.service;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.util.PasswordUtil;
import io.github.atengk.boot.mfa.enums.MfaVerifyFailureReason;
import io.github.atengk.boot.mfa.enums.TotpAlgorithm;
import io.github.atengk.boot.mfa.exception.MfaResultCode;
import io.github.atengk.boot.mfa.model.TotpEnrollment;
import io.github.atengk.boot.mfa.model.TotpOptions;
import io.github.atengk.boot.mfa.model.TotpVerifyResult;
import io.github.atengk.boot.mfa.template.MfaTemplate;
import io.github.atengk.boot.satoken.model.ChallengeFailureResult;
import io.github.atengk.boot.satoken.model.ChallengeTokenSnapshot;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.ext.auth.mfa.api.enums.MfaEnforcePolicy;
import io.github.atengk.solid.ext.auth.mfa.api.enums.MfaVerifyFailureCode;
import io.github.atengk.solid.ext.auth.mfa.api.properties.SolidExtAuthMfaProperties;
import io.github.atengk.solid.ext.auth.mfa.api.result.ExtAuthMfaResultCode;
import io.github.atengk.solid.ext.auth.mfa.storage.entity.ExtUserMfa;
import io.github.atengk.solid.ext.auth.mfa.storage.request.MfaBindConfirmRequest;
import io.github.atengk.solid.ext.auth.mfa.storage.request.MfaSelfVerifyRequest;
import io.github.atengk.solid.ext.auth.mfa.storage.support.MfaBindSessionStore;
import io.github.atengk.solid.ext.auth.mfa.storage.support.MfaBindSessionStore.MfaBindSessionPayload;
import io.github.atengk.solid.ext.auth.mfa.storage.support.MfaSensitiveOpLimiter;
import io.github.atengk.solid.ext.auth.mfa.storage.support.MfaStorageAccessSupport;
import io.github.atengk.solid.ext.auth.mfa.storage.support.MfaStorageAccessSupport.OwnerActor;
import io.github.atengk.solid.ext.auth.mfa.storage.vo.MfaBindInitVO;
import io.github.atengk.solid.ext.auth.mfa.storage.vo.MfaRecoveryCodesVO;
import io.github.atengk.solid.ext.auth.mfa.storage.vo.PersonalMfaStatusVO;
import io.github.atengk.solid.system.api.dto.AdminAuthUserDTO;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * 个人中心 MFA 自助管理服务，覆盖状态查询、初始化绑定、确认激活、自助解绑及恢复码重新生成。
 * <p>
 * 始终强制锁定当前登录账号的真实归属租户（{@code ownerTenantId}）与本人用户主键，
 * 免疫超管跨租户观察态切换头；解绑与重生成恢复码成功后保留当前登录会话继续在线。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-11
 */
@RequiredArgsConstructor
public class MfaPersonalService {

    private static final String VERIFY_MODE_TOTP = "totp";
    private static final String VERIFY_MODE_PASSWORD = "password";

    private final MfaStorageAccessSupport accessSupport;
    private final MfaCredentialStorageService credentialStorageService;
    private final MfaBindSessionStore bindSessionStore;
    private final MfaSensitiveOpLimiter sensitiveOpLimiter;
    private final MfaTemplate mfaTemplate;
    private final SolidExtAuthMfaProperties mfaProperties;
    private final RemoteUserService remoteUserService;
    private final RemotePermissionService remotePermissionService;

    /**
     * 查询当前登录账号的 MFA 绑定状态、是否命中强制策略及是否允许自助解绑。
     *
     * @return 个人中心 MFA 状态视图对象
     */
    public PersonalMfaStatusVO getPersonalStatus() {
        OwnerActor actor = accessSupport.requireAuthenticatedOwner();
        ExtUserMfa credential = credentialStorageService.findActiveCredential(actor.ownerTenantId(), actor.userId());
        boolean enforceRequired = isEnforcedForUser(actor.ownerTenantId(), actor.userId());
        if (credential == null) {
            return PersonalMfaStatusVO.builder()
                    .enabled(false)
                    .enforceRequired(enforceRequired)
                    .canSelfUnbind(false)
                    .remainingRecoveryCodes(0)
                    .build();
        }
        int remaining = credentialStorageService.countUnusedRecoveryCodes(actor.ownerTenantId(), actor.userId());
        return PersonalMfaStatusVO.builder()
                .enabled(true)
                .enforceRequired(enforceRequired)
                .canSelfUnbind(!enforceRequired)
                .boundTime(credential.getBoundTime())
                .lastVerifiedTime(credential.getLastVerifiedTime())
                .recoveryRegeneratedTime(credential.getRecoveryRegeneratedTime())
                .remainingRecoveryCodes(remaining)
                .build();
    }

    /**
     * 初始化当前账号 TOTP 绑定二维码与一次性绑定会话令牌（绝不提前写入数据库半绑定记录）。
     *
     * @return 初始化绑定二维码载荷视图对象
     */
    public MfaBindInitVO initPersonalBind() {
        OwnerActor actor = accessSupport.requireAuthenticatedOwner();
        if (credentialStorageService.findActiveCredential(actor.ownerTenantId(), actor.userId()) != null) {
            throw new BusinessException(ExtAuthMfaResultCode.MFA_ALREADY_BOUND);
        }
        AdminAuthUserDTO user = remoteUserService.getAuthUserById(actor.ownerTenantId(), actor.userId());
        if (user == null || !StringUtils.hasText(user.getUsername())) {
            throw new BusinessException(ExtAuthMfaResultCode.MFA_TARGET_USER_NOT_FOUND);
        }

        String issuer = mfaProperties.requireValidIssuer();
        String account = accessSupport.formatTotpAccount(user.getUsername(), actor.ownerTenantId());
        TotpEnrollment enrollment = mfaTemplate.createTotpEnrollment(issuer, account);

        int expireSeconds = mfaProperties.getSetupChallengeExpireSeconds() > 0
                ? mfaProperties.getSetupChallengeExpireSeconds()
                : 600;
        int maxAttempts = mfaProperties.getChallengeMaxAttempts() > 0
                ? mfaProperties.getChallengeMaxAttempts()
                : 5;
        MfaBindSessionPayload payload = MfaBindSessionPayload.builder()
                .tenantId(actor.ownerTenantId())
                .userId(actor.userId())
                .totpSecret(enrollment.secret())
                .totpAlgorithm(enrollment.algorithm().getCode())
                .totpDigits(enrollment.digits())
                .totpPeriod((int) enrollment.period().getSeconds())
                .build();
        String bindToken = bindSessionStore.create(payload, maxAttempts, Duration.ofSeconds(expireSeconds));

        return MfaBindInitVO.builder()
                .bindToken(bindToken)
                .secret(enrollment.secret())
                .otpauthUri(enrollment.otpAuthUri())
                .issuer(enrollment.issuer())
                .account(enrollment.account())
                .digits(enrollment.digits())
                .period((int) enrollment.period().getSeconds())
                .expireSeconds(expireSeconds)
                .build();
    }

    /**
     * 核验临时绑定会话中的 TOTP 确认码，抢占防重放水位并正式落库激活与签发一次性恢复码。
     *
     * @param request 确认绑定请求参数
     * @return 一次性签发的明文恢复码列表
     */
    public MfaRecoveryCodesVO confirmPersonalBind(MfaBindConfirmRequest request) {
        OwnerActor actor = accessSupport.requireAuthenticatedOwner();
        if (request == null || !StringUtils.hasText(request.getBindToken())) {
            throw new BusinessException(ExtAuthMfaResultCode.MFA_BIND_SESSION_INVALID);
        }

        // 1. 只读探查并校验绑定会话归属，提前拦断已绑定重复确认
        ChallengeTokenSnapshot<MfaBindSessionPayload> snapshot = bindSessionStore.inspect(request.getBindToken());
        if (snapshot == null || snapshot.payload() == null
                || !Objects.equals(snapshot.payload().getTenantId(), actor.ownerTenantId())
                || !Objects.equals(snapshot.payload().getUserId(), actor.userId())) {
            throw new BusinessException(ExtAuthMfaResultCode.MFA_BIND_SESSION_INVALID);
        }
        if (credentialStorageService.findActiveCredential(actor.ownerTenantId(), actor.userId()) != null) {
            throw new BusinessException(ExtAuthMfaResultCode.MFA_ALREADY_BOUND);
        }

        // 2. 先核验动态验证码并抢占防重放高水位，失败时原子累进试错并在满次数自毁
        MfaBindSessionPayload payload = snapshot.payload();
        TotpOptions options = TotpOptions.builder()
                .algorithm(TotpAlgorithm.fromCode(payload.getTotpAlgorithm()))
                .digits(payload.getTotpDigits())
                .period(Duration.ofSeconds(payload.getTotpPeriod()))
                .build();
        TotpVerifyResult verifyResult = verifyPendingTotp(
                MfaStorageAccessSupport.replaySubjectKey(actor.ownerTenantId(), actor.userId()),
                payload.getTotpSecret(),
                request.getTotpCode(),
                options
        );
        if (!verifyResult.valid()) {
            ChallengeFailureResult failureResult = bindSessionStore.recordFailureAndConsumeIfExhausted(request.getBindToken());
            if (failureResult.isExhausted() || failureResult.isNotFoundOrExpired()) {
                throw new BusinessException(ExtAuthMfaResultCode.MFA_BIND_SESSION_INVALID);
            }
            if (verifyResult.failureReason() == MfaVerifyFailureReason.REPLAYED) {
                throw new BusinessException(ExtAuthMfaResultCode.MFA_TOTP_CODE_REPLAYED);
            }
            throw new BusinessException(ExtAuthMfaResultCode.MFA_TOTP_CODE_INVALID);
        }

        // 3. 原子消费绑定令牌并正式加密写库与生成 8 组恢复码
        ChallengeTokenSnapshot<MfaBindSessionPayload> consumed =
                bindSessionStore.consumeSnapshotIfValid(request.getBindToken());
        if (consumed == null || consumed.payload() == null) {
            throw new BusinessException(ExtAuthMfaResultCode.MFA_BIND_SESSION_INVALID);
        }
        List<String> recoveryCodes = credentialStorageService.activateNewEnrollment(
                actor.ownerTenantId(),
                actor.userId(),
                payload.getTotpSecret(),
                payload.getTotpAlgorithm(),
                payload.getTotpDigits(),
                payload.getTotpPeriod(),
                LocalDateTime.now()
        );
        return MfaRecoveryCodesVO.builder()
                .recoveryCodes(recoveryCodes)
                .build();
    }

    /**
     * 在非强制策略约束下通过 TOTP/密码二选一核验后自助解绑当前账号 MFA（保留当前登录会话）。
     *
     * @param request 二选一安全核验请求参数
     */
    public void unbindPersonalMfa(MfaSelfVerifyRequest request) {
        OwnerActor actor = accessSupport.requireAuthenticatedOwner();
        ExtUserMfa credential = requireActiveCredential(actor.ownerTenantId(), actor.userId());
        if (isEnforcedForUser(actor.ownerTenantId(), actor.userId())) {
            throw new BusinessException(ExtAuthMfaResultCode.MFA_SELF_UNBIND_FORBIDDEN);
        }
        verifySecondaryCredential(actor, credential, request);
        credentialStorageService.unbindUserCredentials(actor.ownerTenantId(), actor.userId());
    }

    /**
     * 通过 TOTP/密码二选一核验后作废旧恢复码并重新生成一批一次性明文恢复码（保留当前登录会话）。
     *
     * @param request 二选一安全核验请求参数
     * @return 新签发的一次性明文恢复码列表
     */
    public MfaRecoveryCodesVO regenerateRecoveryCodes(MfaSelfVerifyRequest request) {
        OwnerActor actor = accessSupport.requireAuthenticatedOwner();
        ExtUserMfa credential = requireActiveCredential(actor.ownerTenantId(), actor.userId());
        verifySecondaryCredential(actor, credential, request);
        List<String> recoveryCodes = credentialStorageService.regenerateUserRecoveryCodes(
                actor.ownerTenantId(),
                actor.userId()
        );
        return MfaRecoveryCodesVO.builder()
                .recoveryCodes(recoveryCodes)
                .build();
    }

    private ExtUserMfa requireActiveCredential(Long ownerTenantId, Long userId) {
        ExtUserMfa credential = credentialStorageService.findActiveCredential(ownerTenantId, userId);
        if (credential == null) {
            throw new BusinessException(ExtAuthMfaResultCode.MFA_NOT_BOUND);
        }
        return credential;
    }

    private boolean isEnforcedForUser(Long ownerTenantId, Long userId) {
        MfaEnforcePolicy policy = mfaProperties.getEnforcePolicy() != null
                ? mfaProperties.getEnforcePolicy()
                : MfaEnforcePolicy.OPTIONAL;
        if (policy == MfaEnforcePolicy.OPTIONAL) {
            return false;
        }
        if (policy == MfaEnforcePolicy.ALL_USERS) {
            return true;
        }
        List<String> roleKeys = remotePermissionService.getRoleKeysByUserId(ownerTenantId, userId);
        return policy.isEnforcedForRoles(roleKeys != null ? roleKeys : Collections.emptyList());
    }

    private TotpVerifyResult verifyPendingTotp(
            String subjectKey,
            String secret,
            String code,
            TotpOptions options
    ) {
        try {
            return mfaTemplate.verifyTotp(subjectKey, secret, code, Instant.now(), options);
        } catch (BusinessException ex) {
            if (MfaResultCode.REPLAY_GUARD_UNAVAILABLE.getCode().equals(ex.getCode())) {
                throw new BusinessException(
                        CommonResultCode.INTERNAL_SERVER_ERROR,
                        "MFA 防重放存储服务不可用，请稍后重试",
                        ex
                );
            }
            throw ex;
        }
    }

    private void verifySecondaryCredential(
            OwnerActor actor,
            ExtUserMfa credential,
            MfaSelfVerifyRequest request
    ) {
        if (request == null || !StringUtils.hasText(request.getVerifyMode())
                || !StringUtils.hasText(request.getVerifyCode())) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "核验方式与核验凭据不能为空");
        }
        String mode = request.getVerifyMode().trim().toLowerCase(Locale.ROOT);
        if (!VERIFY_MODE_TOTP.equals(mode) && !VERIFY_MODE_PASSWORD.equals(mode)) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "不支持的二次核验方式: " + mode);
        }

        // 1. 敏感操作频控锁前置拦截（115014）
        sensitiveOpLimiter.assertNotLocked(actor.ownerTenantId(), actor.userId());

        // 2. 执行 TOTP 或当前登录密码二选一核验
        boolean passed;
        if (VERIFY_MODE_TOTP.equals(mode)) {
            MfaVerifyFailureCode outcome = credentialStorageService.verifyTotpAgainstCredential(
                    actor.ownerTenantId(),
                    actor.userId(),
                    credential,
                    request.getVerifyCode()
            );
            if (outcome == MfaVerifyFailureCode.REPLAY_GUARD_UNAVAILABLE) {
                throw new BusinessException(
                        CommonResultCode.INTERNAL_SERVER_ERROR,
                        "MFA 防重放存储服务不可用，请稍后重试"
                );
            }
            passed = outcome == MfaVerifyFailureCode.NONE;
        } else {
            AdminAuthUserDTO user = remoteUserService.getAuthUserById(actor.ownerTenantId(), actor.userId());
            if (user == null || !StringUtils.hasText(user.getPasswordHash())) {
                PasswordUtil.constantTimeDummyCheck(request.getVerifyCode());
                passed = false;
            } else {
                passed = PasswordUtil.matches(request.getVerifyCode(), user.getPasswordHash());
            }
        }

        // 3. 失败累加触发 115014/115010；通过则清零频控计数
        if (!passed) {
            sensitiveOpLimiter.recordFailureAndThrowIfLocked(actor.ownerTenantId(), actor.userId());
            throw new BusinessException(ExtAuthMfaResultCode.MFA_SECONDARY_VERIFY_FAILED);
        }
        sensitiveOpLimiter.clearFailures(actor.ownerTenantId(), actor.userId());
    }
}
