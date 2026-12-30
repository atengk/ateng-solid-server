package io.github.atengk.solid.ext.desktop.support;

import cn.dev33.satoken.stp.StpLogic;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.spi.auth.AuthPostLogoutHook;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.annotation.AnnotationAwareOrderComparator;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * 桌面终端精准设备强退与末会话护栏协调器：执行 {@link LoginHelper#kickoutByDeviceIdByLoginType} 后，
 * 严格遵循末会话护栏仅当目标账号在 {@code admin} 体系已无任何剩余活跃会话时，才按 {@code Ordered} 触发 {@link AuthPostLogoutHook}。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Slf4j
public class DesktopDeviceSessionSupport {

    private final List<AuthPostLogoutHook> postLogoutHooks;

    public DesktopDeviceSessionSupport(List<AuthPostLogoutHook> postLogoutHooks) {
        this.postLogoutHooks = sortOrderedHooks(postLogoutHooks);
    }

    /**
     * 按设备指纹精准强退目标桌面终端会话，并在触发末会话清零时级联通知 {@link AuthPostLogoutHook}。
     * <p>
     * 若账号同时拥有其他活跃 Web 或桌面会话，绝不误触发外部 SSO 令牌家族吊销；
     * 若目标账号原本就无活跃会话，也不重复空触发登出后置钩子。
     * </p>
     *
     * @param ownerTenantId 目标员工真实归属租户主键
     * @param userId        目标员工主键
     * @param deviceId      待强退桌面终端指纹
     * @param logoutReason  标准登出触发原因编码（见 {@code AuthLogoutReasons}）
     */
    public void kickoutDeviceWithLastSessionGuard(
            Long ownerTenantId,
            Long userId,
            String deviceId,
            String logoutReason
    ) {
        if (ownerTenantId == null || userId == null || !StringUtils.hasText(deviceId)) {
            return;
        }
        String compositeLoginId = resolveCompositeLoginId(ownerTenantId, userId);
        StpLogic stpLogic = LoginHelper.getStpLogic(SolidConstants.ADMIN_LOGIN_TYPE);

        // 1. 强退前采样该账号是否存在活跃管理端会话，区分“本次强退清零”与“原本已离线”
        boolean hadActiveSessions = stpLogic != null
                && !CollectionUtils.isEmpty(stpLogic.getTokenValueListByLoginId(compositeLoginId));

        // 2. 按设备唯一指纹精准踢出对应桌面终端会话
        try {
            LoginHelper.kickoutByDeviceIdByLoginType(
                    SolidConstants.ADMIN_LOGIN_TYPE,
                    compositeLoginId,
                    deviceId.trim()
            );
        } catch (RuntimeException ex) {
            log.warn("按设备指纹强退桌面会话异常（已隔离不阻断主状态流转）: tenantId={}, userId={}, deviceId={}, error={}",
                    ownerTenantId, userId, deviceId, ex.getMessage(), ex);
            return;
        }

        // 3. 末会话护栏：仅当原本存在活跃会话且强退后已无任何剩余活跃 admin 会话时触发 AuthPostLogoutHook
        if (!hadActiveSessions || postLogoutHooks.isEmpty()) {
            return;
        }
        List<String> remainingTokens = stpLogic.getTokenValueListByLoginId(compositeLoginId);
        if (CollectionUtils.isEmpty(remainingTokens)) {
            notifyPostLogoutHooks(ownerTenantId, userId, logoutReason);
        }
    }

    /**
     * 仅按设备指纹执行精准强退（用于离职删人已由系统主链路统一触发全端钩子的场景）。
     *
     * @param ownerTenantId 员工真实归属租户主键
     * @param userId        员工主键
     * @param deviceId      待强退桌面终端指纹
     */
    public void kickoutDeviceOnly(Long ownerTenantId, Long userId, String deviceId) {
        if (ownerTenantId == null || userId == null || !StringUtils.hasText(deviceId)) {
            return;
        }
        String compositeLoginId = resolveCompositeLoginId(ownerTenantId, userId);
        try {
            LoginHelper.kickoutByDeviceIdByLoginType(
                    SolidConstants.ADMIN_LOGIN_TYPE,
                    compositeLoginId,
                    deviceId.trim()
            );
        } catch (RuntimeException ex) {
            log.warn("离职联动按设备强退桌面会话异常（已隔离）: tenantId={}, userId={}, deviceId={}, error={}",
                    ownerTenantId, userId, deviceId, ex.getMessage(), ex);
        }
    }

    private void notifyPostLogoutHooks(Long ownerTenantId, Long userId, String reason) {
        for (AuthPostLogoutHook hook : postLogoutHooks) {
            try {
                hook.afterLogout(ownerTenantId, userId, reason);
            } catch (Exception ex) {
                log.warn("桌面终端强退后置钩子执行异常（已隔离不阻断流程）: hook={}, tenantId={}, userId={}, reason={}",
                        hook.getClass().getName(), ownerTenantId, userId, reason, ex);
            }
        }
    }

    private static String resolveCompositeLoginId(Long ownerTenantId, Long userId) {
        String composite = LoginHelper.buildCompositeLoginId(
                String.valueOf(ownerTenantId),
                String.valueOf(userId)
        );
        return StringUtils.hasText(composite) ? composite : ownerTenantId + ":" + userId;
    }

    private static List<AuthPostLogoutHook> sortOrderedHooks(List<AuthPostLogoutHook> hooks) {
        if (CollectionUtils.isEmpty(hooks)) {
            return Collections.emptyList();
        }
        List<AuthPostLogoutHook> sorted = new ArrayList<>(hooks.stream()
                .filter(Objects::nonNull)
                .toList());
        if (sorted.isEmpty()) {
            return Collections.emptyList();
        }
        AnnotationAwareOrderComparator.sort(sorted);
        return List.copyOf(sorted);
    }
}
