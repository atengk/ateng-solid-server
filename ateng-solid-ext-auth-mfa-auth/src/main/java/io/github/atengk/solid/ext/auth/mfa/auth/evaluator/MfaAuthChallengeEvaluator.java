package io.github.atengk.solid.ext.auth.mfa.auth.evaluator;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.spi.auth.AuthChallengeContext;
import io.github.atengk.solid.common.spi.auth.AuthChallengeDecision;
import io.github.atengk.solid.common.spi.auth.AuthChallengeEvaluator;
import io.github.atengk.solid.common.spi.auth.AuthGrantCommand;
import io.github.atengk.solid.common.spi.auth.AuthKernelSupport;
import io.github.atengk.solid.common.spi.auth.AuthenticatedPrincipal;
import io.github.atengk.solid.ext.auth.mfa.api.dto.MfaUserStatusDTO;
import io.github.atengk.solid.ext.auth.mfa.api.enums.MfaEnforcePolicy;
import io.github.atengk.solid.ext.auth.mfa.api.properties.SolidExtAuthMfaProperties;
import io.github.atengk.solid.ext.auth.mfa.api.result.ExtAuthMfaResultCode;
import io.github.atengk.solid.ext.auth.mfa.api.service.RemoteMfaCredentialService;
import io.github.atengk.solid.ext.auth.mfa.auth.store.MfaChallengePayload;
import io.github.atengk.solid.ext.auth.mfa.auth.store.MfaChallengeStage;
import io.github.atengk.solid.ext.auth.mfa.auth.store.MfaChallengeStore;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.Ordered;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 登录二阶段 MFA 认证挑战评估器，在主凭据核验通过后、后置钩子与会话发牌前评估是否触发
 * {@code VERIFY}（已绑定核验）或 {@code SETUP}（强制首绑引导）。
 * <p>
 * 前置执行 {@code mfa:<userId>} 独立防爆破锁定检查，彻底封堵一阶段重复登录绕过二阶段 {@code 101004} 锁的风险；
 * 触发挑战时安全封存内核白名单透传参数（如 {@code socialBindTicket}）。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-11
 */
@RequiredArgsConstructor
public class MfaAuthChallengeEvaluator implements AuthChallengeEvaluator, Ordered {

    /**
     * 二阶段挑战类型标识
     */
    public static final String CHALLENGE_TYPE_MFA = "mfa";

    /**
     * 可用核验方式编码：RFC 6238 TOTP 动态口令
     */
    public static final String METHOD_TOTP = "totp";

    /**
     * 可用核验方式编码：一次性紧急恢复码
     */
    public static final String METHOD_RECOVERY_CODE = "recovery_code";

    private static final String LOCK_KEY_PREFIX = "mfa:";
    private static final int EVALUATOR_ORDER = Ordered.HIGHEST_PRECEDENCE + 100;

    private final SolidExtAuthMfaProperties mfaProperties;
    private final AuthKernelSupport authKernelSupport;
    private final MfaChallengeStore challengeStore;
    private final ObjectProvider<RemoteMfaCredentialService> remoteMfaCredentialServiceProvider;

    @Override
    public int getOrder() {
        return EVALUATOR_ORDER;
    }

    /**
     * 构造二阶段 MFA 防爆破独立通道锁定键（格式：{@code mfa:<userId>}）。
     *
     * @param userId 目标用户主键
     * @return 非空通道锁定键
     */
    public static String mfaLockAccountKey(Long userId) {
        return LOCK_KEY_PREFIX + userId;
    }

    @Override
    public AuthChallengeDecision evaluate(AuthChallengeContext context) {
        if (!mfaProperties.isEnabled()
                || context == null
                || !context.isPrimaryLoginGrant()
                || context.getPrincipal() == null) {
            return AuthChallengeDecision.none();
        }
        if (isGrantTypeExempt(context.getGrantType())) {
            return AuthChallengeDecision.none();
        }

        AuthenticatedPrincipal principal = context.getPrincipal();
        AuthGrantCommand command = context.getCommand();
        String loginType = StringUtils.hasText(principal.getLoginType())
                ? principal.getLoginType().trim()
                : SolidConstants.ADMIN_LOGIN_TYPE;
        String clientIp = command != null ? command.getClientIp() : null;

        // 1. 签发挑战前核查 mfa:<userId> 独立防爆破锁定态，杜绝一阶段重入刷新新令牌绕过 101004 锁
        authKernelSupport.assertNotLocked(
                principal.getTenantId(),
                loginType,
                mfaLockAccountKey(principal.getUserId()),
                clientIp
        );

        // 2. 查询持久化切片绑定状态并结合策略判定 VERIFY / SETUP / 放行
        RemoteMfaCredentialService credentialService = remoteMfaCredentialServiceProvider.getIfAvailable();
        if (credentialService == null) {
            throw new BusinessException(ExtAuthMfaResultCode.MFA_EXTENSION_DISABLED);
        }
        MfaUserStatusDTO status = credentialService.getStatus(principal.getTenantId(), principal.getUserId());
        boolean enrolled = status != null && status.isEnabled();
        if (enrolled) {
            return issueChallenge(context, MfaChallengeStage.VERIFY, false);
        }

        MfaEnforcePolicy enforcePolicy = mfaProperties.getEnforcePolicy() != null
                ? mfaProperties.getEnforcePolicy()
                : MfaEnforcePolicy.OPTIONAL;
        if (enforcePolicy.isEnforcedForRoles(principal.getRoles())) {
            return issueChallenge(context, MfaChallengeStage.SETUP, true);
        }
        return AuthChallengeDecision.none();
    }

    private boolean isGrantTypeExempt(String grantType) {
        if (!StringUtils.hasText(grantType) || CollectionUtils.isEmpty(mfaProperties.getExemptGrantTypes())) {
            return false;
        }
        String normalized = grantType.trim().toLowerCase(Locale.ROOT);
        for (String exempt : mfaProperties.getExemptGrantTypes()) {
            if (StringUtils.hasText(exempt) && exempt.trim().toLowerCase(Locale.ROOT).equals(normalized)) {
                return true;
            }
        }
        return false;
    }

    private AuthChallengeDecision issueChallenge(
            AuthChallengeContext context,
            MfaChallengeStage stage,
            boolean setupRequired
    ) {
        AuthenticatedPrincipal principal = context.getPrincipal();
        int maxAttempts = mfaProperties.getChallengeMaxAttempts() > 0
                ? mfaProperties.getChallengeMaxAttempts()
                : 5;
        long expireSeconds = setupRequired
                ? (mfaProperties.getSetupChallengeExpireSeconds() > 0 ? mfaProperties.getSetupChallengeExpireSeconds() : 600L)
                : (mfaProperties.getChallengeExpireSeconds() > 0 ? mfaProperties.getChallengeExpireSeconds() : 300L);

        AuthGrantCommand command = context.getCommand();
        String sealedLoginDevice = StringUtils.hasText(context.getLoginDevice())
                ? context.getLoginDevice().trim()
                : (command != null && StringUtils.hasText(command.getLoginDevice())
                        ? command.getLoginDevice().trim()
                        : SolidConstants.CLIENT_DEVICE_WEB);
        String sealedDeviceId = StringUtils.hasText(context.getDeviceId())
                ? context.getDeviceId().trim()
                : (command != null && StringUtils.hasText(command.getDeviceId())
                        ? command.getDeviceId().trim()
                        : null);

        MfaChallengePayload payload = MfaChallengePayload.builder()
                .stage(stage)
                .tenantId(principal.getTenantId())
                .tenantCode(principal.getTenantCode())
                .tenantName(principal.getTenantName())
                .userId(principal.getUserId())
                .deptId(principal.getDeptId())
                .username(principal.getUsername())
                .nickname(principal.getNickname())
                .loginType(principal.getLoginType())
                .roles(CollectionUtils.isEmpty(principal.getRoles())
                        ? Collections.emptyList()
                        : List.copyOf(principal.getRoles()))
                .permissions(CollectionUtils.isEmpty(principal.getPermissions())
                        ? Collections.emptyList()
                        : List.copyOf(principal.getPermissions()))
                .primaryGrantType(context.getGrantType())
                .loginDevice(sealedLoginDevice)
                .deviceId(sealedDeviceId)
                .preservedExtras(CollectionUtils.isEmpty(context.getPreservedExtras())
                        ? Collections.emptyMap()
                        : Collections.unmodifiableMap(context.getPreservedExtras()))
                .build();

        String token = challengeStore.createChallenge(payload, maxAttempts, Duration.ofSeconds(expireSeconds));
        List<String> availableMethods = setupRequired
                ? List.of(METHOD_TOTP)
                : List.of(METHOD_TOTP, METHOD_RECOVERY_CODE);

        return AuthChallengeDecision.builder()
                .challengeRequired(true)
                .challengeType(CHALLENGE_TYPE_MFA)
                .setupRequired(setupRequired)
                .challengeToken(token)
                .availableMethods(availableMethods)
                .expireSeconds(expireSeconds)
                .build();
    }
}
