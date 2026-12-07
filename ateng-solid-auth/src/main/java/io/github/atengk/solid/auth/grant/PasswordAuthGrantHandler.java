package io.github.atengk.solid.auth.grant;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.util.PasswordUtil;
import io.github.atengk.solid.auth.result.AuthResultCode;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.spi.auth.AuthGrantCommand;
import io.github.atengk.solid.common.spi.auth.AuthGrantHandler;
import io.github.atengk.solid.common.spi.auth.AuthKernelSupport;
import io.github.atengk.solid.common.spi.auth.AuthenticatedPrincipal;
import io.github.atengk.solid.common.spi.auth.ResolvedAuthTenant;
import io.github.atengk.solid.system.api.dto.AdminAuthUserDTO;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.List;

/**
 * 账号密码授权策略处理器：严格执行账密非空下沉校验、验证码、租户可用性、IP/账号防爆破与 PBKDF2 防枚举校验链。
 *
 * @author Ateng
 * @since 2026-11-25
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PasswordAuthGrantHandler implements AuthGrantHandler {

    /**
     * 不存在用户恒定耗时防枚举哑哈希（合法 310,000 次迭代 PBKDF2-SHA256 载荷，16 字节盐 + 32 字节摘要）
     */
    private static final String DUMMY_PASSWORD_HASH =
            "$pbkdf2-sha256$310000$AAECAwQFBgcICQoLDA0ODw$AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8";

    private final AuthKernelSupport authKernelSupport;
    private final RemoteUserService remoteUserService;
    private final RemotePermissionService remotePermissionService;

    @Override
    public String getGrantType() {
        return SolidConstants.DEFAULT_GRANT_TYPE;
    }

    @Override
    public AuthenticatedPrincipal authenticate(AuthGrantCommand command) {
        if (command == null || !StringUtils.hasText(command.getUsername())) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "登录账号不能为空");
        }
        if (!StringUtils.hasText(command.getPassword())) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "登录密码不能为空");
        }

        // 1. 校验一次一密图形验证码，失败直接阻断且不扣除密码重试次数
        authKernelSupport.verifyCaptchaIfEnabled(command.getCaptchaKey(), command.getCaptchaCode());

        // 2. 解析并验证目标租户存在性、启用状态与有效期，不可用时不计密码失败次数
        ResolvedAuthTenant tenant = authKernelSupport.resolveAvailableTenant(
                command.getTenantCode(), command.getTenantIdHeader()
        );
        String loginType = StringUtils.hasText(command.getLoginType())
                ? command.getLoginType().trim()
                : SolidConstants.ADMIN_LOGIN_TYPE;
        String username = command.getUsername().trim();

        // 3. 防爆破前置检查：先查客户端 IP 熔断，再查租户作用域账号锁定
        authKernelSupport.assertNotLocked(tenant.tenantId(), loginType, username, command.getClientIp());

        // 4. 在显式租户定界内校验账号与 PBKDF2 口令（防计时枚举 + 停用检查 + 低迭代哈希平滑升级）
        AdminAuthUserDTO authUser = verifyPasswordAndUpgradeIfNeeded(
                tenant.tenantId(), loginType, username, command.getPassword(), command.getClientIp()
        );

        authKernelSupport.clearLoginFailure(tenant.tenantId(), loginType, username);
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

    private AdminAuthUserDTO verifyPasswordAndUpgradeIfNeeded(
            Long tenantId,
            String loginType,
            String username,
            String rawPassword,
            String clientIp
    ) {
        AdminAuthUserDTO authUser = TenantContextHolder.runWithTenant(
                tenantId,
                () -> remoteUserService.getAuthUserByUsername(tenantId, username)
        );
        if (authUser == null) {
            PasswordUtil.matches(rawPassword, DUMMY_PASSWORD_HASH);
            recordFailureAndThrow(tenantId, loginType, username, clientIp);
        }
        if (!PasswordUtil.matches(rawPassword, authUser.getPasswordHash())) {
            recordFailureAndThrow(tenantId, loginType, username, clientIp);
        }
        if (!CommonStatusEnum.NORMAL.getCode().equals(authUser.getStatus())) {
            throw new BusinessException(AuthResultCode.ACCOUNT_DISABLED);
        }
        if (PasswordUtil.needsUpgrade(authUser.getPasswordHash())) {
            String upgradedHash = PasswordUtil.hash(rawPassword);
            try {
                TenantContextHolder.runWithTenant(
                        tenantId,
                        () -> remoteUserService.upgradePasswordHash(tenantId, authUser.getUserId(), upgradedHash)
                );
            } catch (RuntimeException ex) {
                log.warn("平滑升级用户口令慢哈希失败，跳过本次写入: tenantId={}, userId={}",
                        tenantId, authUser.getUserId(), ex);
            }
        }
        return authUser;
    }

    private void recordFailureAndThrow(Long tenantId, String loginType, String username, String clientIp) {
        authKernelSupport.recordLoginFailureOrThrowLock(tenantId, loginType, username, clientIp);
        throw new BusinessException(AuthResultCode.BAD_CREDENTIALS);
    }

    private static List<String> safeList(List<String> values) {
        return CollectionUtils.isEmpty(values) ? Collections.emptyList() : values;
    }
}
