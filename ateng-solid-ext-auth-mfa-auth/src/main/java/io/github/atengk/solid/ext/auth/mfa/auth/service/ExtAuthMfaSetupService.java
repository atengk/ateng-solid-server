package io.github.atengk.solid.ext.auth.mfa.auth.service;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.mfa.model.TotpEnrollment;
import io.github.atengk.boot.mfa.template.MfaTemplate;
import io.github.atengk.boot.satoken.model.ChallengeTokenSnapshot;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.spi.auth.AuthKernelSupport;
import io.github.atengk.solid.ext.auth.mfa.api.properties.SolidExtAuthMfaProperties;
import io.github.atengk.solid.ext.auth.mfa.api.result.ExtAuthMfaResultCode;
import io.github.atengk.solid.ext.auth.mfa.auth.evaluator.MfaAuthChallengeEvaluator;
import io.github.atengk.solid.ext.auth.mfa.auth.request.MfaSetupInitRequest;
import io.github.atengk.solid.ext.auth.mfa.auth.store.MfaChallengePayload;
import io.github.atengk.solid.ext.auth.mfa.auth.store.MfaChallengeStage;
import io.github.atengk.solid.ext.auth.mfa.auth.store.MfaChallengeStore;
import io.github.atengk.solid.ext.auth.mfa.auth.store.MfaSetupSecretPayload;
import io.github.atengk.solid.ext.auth.mfa.auth.vo.MfaSetupInitVO;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;

/**
 * 强制首绑 MFA 幂等开户初始化服务（无库认证切片专用）。
 *
 * @author Ateng
 * @since 2026-12-11
 */
@RequiredArgsConstructor
public class ExtAuthMfaSetupService {

    private final SolidExtAuthMfaProperties mfaProperties;
    private final AuthKernelSupport authKernelSupport;
    private final MfaChallengeStore challengeStore;
    private final ObjectProvider<MfaTemplate> mfaTemplateProvider;

    /**
     * 基于 {@code SETUP} 阶段挑战令牌幂等生成或回放暂存 TOTP 开户密钥与标准二维码 URI。
     *
     * @param request  强制首绑初始化请求参数
     * @param clientIp 客户端来源 IP
     * @return 一致的开户密钥、{@code otpauth://totp/} URI 与剩余有效秒数
     */
    public MfaSetupInitVO initSetup(MfaSetupInitRequest request, String clientIp) {
        if (request == null || !StringUtils.hasText(request.getChallengeToken())) {
            throw new BusinessException(ExtAuthMfaResultCode.MFA_CHALLENGE_INVALID);
        }
        String challengeToken = request.getChallengeToken().trim();

        // 1. 只读探查挑战，必须存在、未耗尽且严格处于 SETUP 强制首绑阶段
        ChallengeTokenSnapshot<MfaChallengePayload> snapshot = challengeStore.inspect(challengeToken);
        if (snapshot == null
                || snapshot.payload() == null
                || snapshot.payload().getStage() != MfaChallengeStage.SETUP) {
            throw new BusinessException(ExtAuthMfaResultCode.MFA_CHALLENGE_INVALID);
        }
        MfaChallengePayload payload = snapshot.payload();
        String loginType = StringUtils.hasText(payload.getLoginType())
                ? payload.getLoginType().trim()
                : SolidConstants.ADMIN_LOGIN_TYPE;

        // 2. 前置拦截已锁定的 mfa:<userId> 防爆破账户或客户端 IP 熔断
        authKernelSupport.assertNotLocked(
                payload.getTenantId(),
                loginType,
                MfaAuthChallengeEvaluator.mfaLockAccountKey(payload.getUserId()),
                clientIp
        );

        MfaTemplate mfaTemplate = mfaTemplateProvider.getIfAvailable();
        if (mfaTemplate == null) {
            throw new BusinessException(ExtAuthMfaResultCode.MFA_EXTENSION_DISABLED);
        }

        // 3. 同一 challengeToken 多次刷新幂等返回同一开户密钥与 URI，防止用户扫码中途密钥漂移失效
        String issuer = mfaProperties.requireValidIssuer();
        String account = formatAccountLabel(payload);
        MfaSetupSecretPayload secretPayload = challengeStore.getOrCreateSetupSecret(
                challengeToken,
                snapshot.remainingTtlSeconds(),
                () -> {
                    TotpEnrollment enrollment = mfaTemplate.createTotpEnrollment(issuer, account);
                    return MfaSetupSecretPayload.builder()
                            .totpSecret(enrollment.secret())
                            .otpauthUri(enrollment.otpAuthUri())
                            .issuer(enrollment.issuer())
                            .account(enrollment.account())
                            .totpAlgorithm(enrollment.algorithm().getCode())
                            .totpDigits(enrollment.digits())
                            .totpPeriod((int) enrollment.period().getSeconds())
                            .build();
                }
        );

        return MfaSetupInitVO.builder()
                .secret(secretPayload.getTotpSecret())
                .otpauthUri(secretPayload.getOtpauthUri())
                .issuer(secretPayload.getIssuer())
                .account(secretPayload.getAccount())
                .digits(secretPayload.getTotpDigits())
                .period(secretPayload.getTotpPeriod())
                .expireSeconds(Math.max(snapshot.remainingTtlSeconds(), 0L))
                .build();
    }

    private String formatAccountLabel(MfaChallengePayload payload) {
        String username = StringUtils.hasText(payload.getUsername())
                ? payload.getUsername().trim()
                : String.valueOf(payload.getUserId());
        if (!authKernelSupport.isMultiTenantEnabled()) {
            return username;
        }
        String tenantSuffix = StringUtils.hasText(payload.getTenantCode())
                ? payload.getTenantCode().trim()
                : String.valueOf(payload.getTenantId());
        return username + "@" + tenantSuffix;
    }
}
