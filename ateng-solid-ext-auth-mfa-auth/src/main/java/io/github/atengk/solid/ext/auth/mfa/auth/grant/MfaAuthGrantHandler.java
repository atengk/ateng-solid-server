package io.github.atengk.solid.ext.auth.mfa.auth.grant;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.model.ChallengeFailureResult;
import io.github.atengk.boot.satoken.model.ChallengeTokenSnapshot;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.common.spi.auth.AuthGrantCommand;
import io.github.atengk.solid.common.spi.auth.AuthGrantHandler;
import io.github.atengk.solid.common.spi.auth.AuthKernelSupport;
import io.github.atengk.solid.common.spi.auth.AuthenticatedPrincipal;
import io.github.atengk.solid.ext.auth.mfa.api.command.CompleteForcedMfaSetupCommand;
import io.github.atengk.solid.ext.auth.mfa.api.command.VerifyRecoveryCodeCommand;
import io.github.atengk.solid.ext.auth.mfa.api.command.VerifyTotpCommand;
import io.github.atengk.solid.ext.auth.mfa.api.dto.CompleteForcedMfaSetupResultDTO;
import io.github.atengk.solid.ext.auth.mfa.api.dto.MfaVerifyOutcomeDTO;
import io.github.atengk.solid.ext.auth.mfa.api.enums.MfaVerifyFailureCode;
import io.github.atengk.solid.ext.auth.mfa.api.result.ExtAuthMfaResultCode;
import io.github.atengk.solid.ext.auth.mfa.api.service.RemoteMfaCredentialService;
import io.github.atengk.solid.ext.auth.mfa.auth.evaluator.MfaAuthChallengeEvaluator;
import io.github.atengk.solid.ext.auth.mfa.auth.store.MfaChallengePayload;
import io.github.atengk.solid.ext.auth.mfa.auth.store.MfaChallengeStage;
import io.github.atengk.solid.ext.auth.mfa.auth.store.MfaChallengeStore;
import io.github.atengk.solid.ext.auth.mfa.auth.store.MfaSetupSecretPayload;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * 二阶段 MFA 登录回流授权策略处理器（{@code grantType = "mfa"}，{@link #isPrimaryLoginGrant()} 恒为 {@code false}）。
 * <p>
 * 统一承接常规核验态（{@code VERIFY}：TOTP 动态口令 / 一次性恢复码）与强制首绑态（{@code SETUP}：一步激活并下发恢复码）；
 * 核验失败同步累进挑战令牌自毁计数与 {@code mfa:<userId>} 独立防爆破锁；成功后原子销毁挑战、清零失败计数并无状态还原
 * {@code preservedExtras} 交由 {@code SocialBindPostAuthenticateHook} 等后置钩子消费（后置钩子冲突阻断时不回滚已消费的 MFA 挑战）。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-11
 */
@RequiredArgsConstructor
public class MfaAuthGrantHandler implements AuthGrantHandler {

    /**
     * 二阶段 MFA 授权模式编码
     */
    public static final String GRANT_TYPE = "mfa";

    private static final String EXTRA_CHALLENGE_TOKEN = "challengeToken";
    private static final String EXTRA_CODE = "code";
    private static final String EXTRA_METHOD = "method";
    private static final String SESSION_METADATA_RECOVERY_CODES = "mfaRecoveryCodes";
    private static final String SESSION_METADATA_RECOVERED_EXTRAS = "_mfaRecoveredExtras";

    private final AuthKernelSupport authKernelSupport;
    private final MfaChallengeStore challengeStore;
    private final ObjectProvider<RemoteMfaCredentialService> remoteMfaCredentialServiceProvider;

    @Override
    public String getLoginType() {
        return SolidConstants.ADMIN_LOGIN_TYPE;
    }

    @Override
    public String getGrantType() {
        return GRANT_TYPE;
    }

    @Override
    public boolean isPrimaryLoginGrant() {
        return false;
    }

    @Override
    public String resolveAuditUsername(AuthGrantCommand command) {
        if (command != null && StringUtils.hasText(command.getUsername())) {
            return command.getUsername().trim();
        }
        return GRANT_TYPE;
    }

    @Override
    public String resolveLoginSuccessMessage() {
        return "多因素认证登录成功";
    }

    @Override
    public AuthenticatedPrincipal authenticate(AuthGrantCommand command) {
        if (command == null) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "登录指令不能为空");
        }
        Map<String, Object> extras = command.getExtras();
        String challengeToken = extractTrimmedExtra(extras, EXTRA_CHALLENGE_TOKEN);
        if (!StringUtils.hasText(challengeToken)) {
            throw new BusinessException(ExtAuthMfaResultCode.MFA_CHALLENGE_INVALID);
        }
        String rawMethod = extractTrimmedExtra(extras, EXTRA_METHOD);
        String method = StringUtils.hasText(rawMethod)
                ? rawMethod.toLowerCase(Locale.ROOT)
                : MfaAuthChallengeEvaluator.METHOD_TOTP;
        if (!MfaAuthChallengeEvaluator.METHOD_TOTP.equals(method)
                && !MfaAuthChallengeEvaluator.METHOD_RECOVERY_CODE.equals(method)) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "不支持的二阶段认证方式: " + method);
        }
        String code = extractTrimmedExtra(extras, EXTRA_CODE);

        // 1. 只读探查挑战并先行核查 mfa:<userId> 独立锁，杜绝跳过防爆破计数器
        ChallengeTokenSnapshot<MfaChallengePayload> inspected = challengeStore.inspect(challengeToken);
        if (inspected == null || inspected.payload() == null || inspected.payload().getStage() == null) {
            throw new BusinessException(ExtAuthMfaResultCode.MFA_CHALLENGE_INVALID);
        }
        MfaChallengePayload payload = inspected.payload();
        String sealedLoginDevice = StringUtils.hasText(payload.getLoginDevice())
                ? payload.getLoginDevice().trim()
                : SolidConstants.CLIENT_DEVICE_WEB;
        String sealedDeviceId = StringUtils.hasText(payload.getDeviceId())
                ? payload.getDeviceId().trim()
                : null;
        // 校验二阶段请求若显式携带设备头须与一阶段封存值完全一致，阻断中途降级/提权篡改
        assertDeviceHeadersNotTampered(command, sealedLoginDevice, sealedDeviceId);

        String loginType = StringUtils.hasText(payload.getLoginType())
                ? payload.getLoginType().trim()
                : SolidConstants.ADMIN_LOGIN_TYPE;
        String lockKey = MfaAuthChallengeEvaluator.mfaLockAccountKey(payload.getUserId());
        authKernelSupport.assertNotLocked(payload.getTenantId(), loginType, lockKey, command.getClientIp());

        RemoteMfaCredentialService credentialService = remoteMfaCredentialServiceProvider.getIfAvailable();
        if (credentialService == null) {
            throw new BusinessException(ExtAuthMfaResultCode.MFA_EXTENSION_DISABLED);
        }

        // 2. 按所处挑战阶段委派持久化切片执行无密钥跨服核验，失败时同步推进双轨计数
        List<String> setupRecoveryCodes = Collections.emptyList();
        String successAuditMessage;
        if (payload.getStage() == MfaChallengeStage.VERIFY) {
            MfaVerifyOutcomeDTO outcome = MfaAuthChallengeEvaluator.METHOD_RECOVERY_CODE.equals(method)
                    ? credentialService.verifyAndConsumeRecoveryCode(VerifyRecoveryCodeCommand.builder()
                            .tenantId(payload.getTenantId())
                            .userId(payload.getUserId())
                            .recoveryCode(code)
                            .build())
                    : credentialService.verifyTotp(VerifyTotpCommand.builder()
                            .tenantId(payload.getTenantId())
                            .userId(payload.getUserId())
                            .code(code)
                            .build());
            if (outcome == null || !outcome.isVerified()) {
                handleVerificationFailure(
                        challengeToken,
                        payload,
                        loginType,
                        lockKey,
                        command.getClientIp(),
                        outcome != null ? outcome.getFailureCode() : MfaVerifyFailureCode.TOTP_INVALID
                );
            }
            successAuditMessage = MfaAuthChallengeEvaluator.METHOD_RECOVERY_CODE.equals(method)
                    ? "一次性恢复码 MFA 登录成功"
                    : "TOTP 多因素认证登录成功";
        } else {
            if (!MfaAuthChallengeEvaluator.METHOD_TOTP.equals(method)) {
                throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "强制首绑阶段仅支持使用 TOTP 动态码确认");
            }
            MfaSetupSecretPayload setupSecret = challengeStore.getSetupSecret(challengeToken);
            if (setupSecret == null || !StringUtils.hasText(setupSecret.getTotpSecret())) {
                throw new BusinessException(ExtAuthMfaResultCode.MFA_CHALLENGE_INVALID);
            }
            CompleteForcedMfaSetupResultDTO setupResult = credentialService.completeForcedSetup(
                    CompleteForcedMfaSetupCommand.builder()
                            .tenantId(payload.getTenantId())
                            .userId(payload.getUserId())
                            .totpSecret(setupSecret.getTotpSecret())
                            .totpAlgorithm(setupSecret.getTotpAlgorithm())
                            .totpDigits(setupSecret.getTotpDigits())
                            .totpPeriod(setupSecret.getTotpPeriod())
                            .code(code)
                            .build()
            );
            if (setupResult == null || !setupResult.isCompleted()) {
                handleVerificationFailure(
                        challengeToken,
                        payload,
                        loginType,
                        lockKey,
                        command.getClientIp(),
                        setupResult != null ? setupResult.getFailureCode() : MfaVerifyFailureCode.TOTP_INVALID
                );
            }
            setupRecoveryCodes = CollectionUtils.isEmpty(setupResult.getRecoveryCodes())
                    ? Collections.emptyList()
                    : List.copyOf(setupResult.getRecoveryCodes());
            successAuditMessage = "MFA 强制首绑并通过验证登录成功";
        }

        // 3. 原子销毁挑战防并发重放，清零失败锁计数，并在主体元数据封装一次性恢复码与跨阶段恢复参数
        ChallengeTokenSnapshot<MfaChallengePayload> consumed = challengeStore.consumeSnapshotIfValid(challengeToken);
        if (consumed == null || consumed.payload() == null) {
            throw new BusinessException(ExtAuthMfaResultCode.MFA_CHALLENGE_INVALID);
        }
        authKernelSupport.clearLoginFailure(payload.getTenantId(), loginType, lockKey);

        Map<String, Object> sessionMetadata = buildSessionMetadata(payload.getPreservedExtras(), setupRecoveryCodes);
        return AuthenticatedPrincipal.builder()
                .userId(payload.getUserId())
                .tenantId(payload.getTenantId())
                .tenantCode(payload.getTenantCode())
                .tenantName(payload.getTenantName())
                .username(payload.getUsername())
                .nickname(payload.getNickname())
                .deptId(payload.getDeptId())
                .loginType(loginType)
                .loginDevice(sealedLoginDevice)
                .deviceId(sealedDeviceId)
                .roles(CollectionUtils.isEmpty(payload.getRoles())
                        ? Collections.emptyList()
                        : List.copyOf(payload.getRoles()))
                .permissions(CollectionUtils.isEmpty(payload.getPermissions())
                        ? Collections.emptyList()
                        : List.copyOf(payload.getPermissions()))
                .auditLoginSuccessMessage(successAuditMessage)
                .sessionMetadata(sessionMetadata)
                .build();
    }

    @Override
    public Map<String, Object> resolveRecoveredExtras(AuthGrantCommand command, AuthenticatedPrincipal principal) {
        if (principal == null || CollectionUtils.isEmpty(principal.getSessionMetadata())) {
            return Collections.emptyMap();
        }
        Object rawRecovered = principal.getSessionMetadata().get(SESSION_METADATA_RECOVERED_EXTRAS);
        if (!(rawRecovered instanceof Map<?, ?> map) || map.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, Object> result = new LinkedHashMap<>(map.size());
        map.forEach((key, value) -> {
            if (key instanceof String strKey && StringUtils.hasText(strKey) && value != null) {
                result.put(strKey, value);
            }
        });
        return result.isEmpty() ? Collections.emptyMap() : Collections.unmodifiableMap(result);
    }

    private void handleVerificationFailure(
            String challengeToken,
            MfaChallengePayload payload,
            String loginType,
            String lockKey,
            String clientIp,
            MfaVerifyFailureCode failureCode
    ) {
        MfaVerifyFailureCode safeReason = failureCode != null ? failureCode : MfaVerifyFailureCode.TOTP_INVALID;
        if (safeReason == MfaVerifyFailureCode.REPLAY_GUARD_UNAVAILABLE) {
            throw new BusinessException(
                    CommonResultCode.INTERNAL_SERVER_ERROR,
                    "MFA 防重放存储服务不可用，请稍后重试"
            );
        }
        if (safeReason == MfaVerifyFailureCode.NOT_ENROLLED) {
            throw new BusinessException(ExtAuthMfaResultCode.MFA_CHALLENGE_INVALID);
        }

        // 先累进挑战令牌自毁计数，再推进 mfa:<userId> 防爆破锁（触顶即抛 101004）
        ChallengeFailureResult tokenFailure = challengeStore.recordFailureAndConsumeIfExhausted(challengeToken);
        authKernelSupport.recordLoginFailureOrThrowLock(payload.getTenantId(), loginType, lockKey, clientIp);

        if (tokenFailure.isExhausted() || tokenFailure.isNotFoundOrExpired()) {
            throw new BusinessException(ExtAuthMfaResultCode.MFA_CHALLENGE_INVALID);
        }
        throw switch (safeReason) {
            case TOTP_REPLAYED -> new BusinessException(ExtAuthMfaResultCode.MFA_TOTP_CODE_REPLAYED);
            case RECOVERY_CODE_INVALID -> new BusinessException(ExtAuthMfaResultCode.MFA_RECOVERY_CODE_INVALID);
            default -> new BusinessException(ExtAuthMfaResultCode.MFA_TOTP_CODE_INVALID);
        };
    }

    private static void assertDeviceHeadersNotTampered(
            AuthGrantCommand command,
            String sealedLoginDevice,
            String sealedDeviceId
    ) {
        String submittedDevice = StringUtils.hasText(command.getLoginDevice())
                ? command.getLoginDevice().trim()
                : null;
        if (submittedDevice != null && !Objects.equals(submittedDevice, sealedLoginDevice)) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "二阶段认证设备类型与一阶段不一致");
        }
        String submittedDeviceId = StringUtils.hasText(command.getDeviceId())
                ? command.getDeviceId().trim()
                : null;
        if (submittedDeviceId != null && !Objects.equals(submittedDeviceId, sealedDeviceId)) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "二阶段认证设备标识与一阶段不一致");
        }
    }

    private static Map<String, Object> buildSessionMetadata(
            Map<String, String> preservedExtras,
            List<String> setupRecoveryCodes
    ) {
        Map<String, Object> metadata = new LinkedHashMap<>(2);
        if (!CollectionUtils.isEmpty(preservedExtras)) {
            metadata.put(SESSION_METADATA_RECOVERED_EXTRAS, Collections.unmodifiableMap(preservedExtras));
        }
        if (!CollectionUtils.isEmpty(setupRecoveryCodes)) {
            metadata.put(SESSION_METADATA_RECOVERY_CODES, setupRecoveryCodes);
        }
        return metadata.isEmpty() ? Collections.emptyMap() : Collections.unmodifiableMap(metadata);
    }

    private static String extractTrimmedExtra(Map<String, Object> extras, String key) {
        if (CollectionUtils.isEmpty(extras)) {
            return null;
        }
        Object raw = extras.get(key);
        if (raw == null) {
            return null;
        }
        String text = String.valueOf(raw).trim();
        return text.isEmpty() ? null : text;
    }
}
