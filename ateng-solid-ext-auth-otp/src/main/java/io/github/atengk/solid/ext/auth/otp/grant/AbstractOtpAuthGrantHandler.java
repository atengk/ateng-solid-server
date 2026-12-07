package io.github.atengk.solid.ext.auth.otp.grant;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.spi.auth.AuthGrantCommand;
import io.github.atengk.solid.common.spi.auth.AuthGrantHandler;
import io.github.atengk.solid.common.spi.auth.AuthKernelSupport;
import io.github.atengk.solid.common.spi.auth.AuthenticatedPrincipal;
import io.github.atengk.solid.common.spi.auth.ResolvedAuthTenant;
import io.github.atengk.solid.ext.auth.otp.enums.ExtAuthOtpResultCode;
import io.github.atengk.solid.ext.auth.otp.enums.OtpChannel;
import io.github.atengk.solid.ext.auth.otp.store.OtpCodeStore;
import io.github.atengk.solid.ext.auth.otp.store.OtpVerifyStatus;
import io.github.atengk.solid.ext.auth.otp.support.OtpTargetNormalizer;
import io.github.atengk.solid.system.api.dto.AdminAuthUserDTO;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import lombok.RequiredArgsConstructor;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 一次性验证码授权策略共享基类：统一实现参数核验、通道隔离防爆破、原子删码消费与用户状态复核 6 步登录链。
 *
 * @author Ateng
 * @since 2026-12-07
 */
@RequiredArgsConstructor
public abstract class AbstractOtpAuthGrantHandler implements AuthGrantHandler {

    private static final String EXTRA_TARGET_KEY = "target";
    private static final String EXTRA_CODE_KEY = "code";

    private final OtpChannel channel;
    private final AuthKernelSupport authKernelSupport;
    private final OtpCodeStore otpCodeStore;
    private final RemoteUserService remoteUserService;
    private final RemotePermissionService remotePermissionService;

    @Override
    public String getGrantType() {
        return channel.getCode();
    }

    @Override
    public String resolveAuditUsername(AuthGrantCommand command) {
        String rawTarget = command != null ? extractExtraText(command.getExtras(), EXTRA_TARGET_KEY) : null;
        return channel.buildAuditUsername(OtpTargetNormalizer.maskTarget(channel, rawTarget));
    }

    @Override
    public String resolveLoginSuccessMessage() {
        return channel.getLoginSuccessMessage();
    }

    @Override
    public AuthenticatedPrincipal authenticate(AuthGrantCommand command) {
        // 1. 提取并校验核心扩展入参（不要求也不二次消费图形验证码）
        Map<String, Object> extras = command != null ? command.getExtras() : Collections.emptyMap();
        String rawTarget = extractExtraText(extras, EXTRA_TARGET_KEY);
        String submittedCode = extractExtraText(extras, EXTRA_CODE_KEY);
        if (!StringUtils.hasText(rawTarget) || !StringUtils.hasText(submittedCode)) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "验证码接收目标与验证码不能为空");
        }
        String normalizedTarget = OtpTargetNormalizer.normalizeAndValidate(channel, rawTarget);
        String trimmedCode = submittedCode.trim();

        // 2. 解析并验证目标租户存在性、状态与有效期
        ResolvedAuthTenant tenant = authKernelSupport.resolveAvailableTenant(
                command.getTenantCode(), command.getTenantIdHeader()
        );
        String loginType = StringUtils.hasText(command.getLoginType())
                ? command.getLoginType().trim()
                : SolidConstants.ADMIN_LOGIN_TYPE;

        // 3. 通道防爆破前置锁定检查（主体键与账密用户名完全物理隔离）
        String lockAccountKey = channel.buildLockAccountKey(normalizedTarget);
        authKernelSupport.assertNotLocked(tenant.tenantId(), loginType, lockAccountKey, command.getClientIp());

        // 4. 原子核销验证码并联动跨重发防爆破失败计数
        OtpVerifyStatus verifyStatus = otpCodeStore.verifyAndConsume(
                tenant.tenantId(), channel, normalizedTarget, trimmedCode
        );
        if (verifyStatus != OtpVerifyStatus.CONSUMED) {
            authKernelSupport.recordLoginFailureOrThrowLock(
                    tenant.tenantId(), loginType, lockAccountKey, command.getClientIp()
            );
            if (verifyStatus == OtpVerifyStatus.FROZEN) {
                throw new BusinessException(ExtAuthOtpResultCode.OTP_CODE_FROZEN);
            }
            throw new BusinessException(ExtAuthOtpResultCode.OTP_CODE_INVALID);
        }

        // 5. 在显式租户定界内复核当前用户存在性与启停状态（停用时验证码已在上步核销删除）
        AdminAuthUserDTO authUser = TenantContextHolder.runWithTenant(tenant.tenantId(), () -> switch (channel) {
            case SMS -> remoteUserService.getAuthUserByPhone(tenant.tenantId(), normalizedTarget);
            case EMAIL -> remoteUserService.getAuthUserByEmail(tenant.tenantId(), normalizedTarget);
        });
        if (authUser == null) {
            authKernelSupport.recordLoginFailureOrThrowLock(
                    tenant.tenantId(), loginType, lockAccountKey, command.getClientIp()
            );
            throw new BusinessException(ExtAuthOtpResultCode.OTP_CODE_INVALID);
        }
        if (!CommonStatusEnum.NORMAL.getCode().equals(authUser.getStatus())) {
            throw new BusinessException(SolidConstants.ACCOUNT_DISABLED_CODE, SolidConstants.ACCOUNT_DISABLED_MSG);
        }

        // 6. 清理该通道防爆破失败计数并构建标准登录主体（由 AuthService 统一记录 sys_user.username 成功审计）
        authKernelSupport.clearLoginFailure(tenant.tenantId(), loginType, lockAccountKey);
        List<String> roleKeys = safeList(
                remotePermissionService.getRoleKeysByUserId(tenant.tenantId(), authUser.getUserId())
        );

        return AuthenticatedPrincipal.builder()
                .userId(authUser.getUserId())
                .tenantId(tenant.tenantId())
                .tenantCode(tenant.tenantCode())
                .tenantName(tenant.tenantName())
                .deptId(authUser.getDeptId())
                .username(authUser.getUsername())
                .nickname(authUser.getNickname())
                .loginType(loginType)
                .roles(roleKeys)
                .permissions(Collections.emptyList())
                .build();
    }

    private static String extractExtraText(Map<String, Object> extras, String key) {
        if (CollectionUtils.isEmpty(extras)) {
            return null;
        }
        Object raw = extras.get(key);
        return raw != null ? raw.toString() : null;
    }

    private static List<String> safeList(List<String> values) {
        return CollectionUtils.isEmpty(values) ? Collections.emptyList() : values;
    }
}
