package io.github.atengk.solid.ext.desktop.support;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.model.LoginUser;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.ext.desktop.result.ExtDesktopResultCode;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 桌面终端身份、真实归属租户（{@code ownerTenantId}）、管理工作租户（{@code effectiveTenantId}）及
 * 桌面请求头（{@code X-Client-Device} / {@code X-Device-Id}）校验辅助工具（零 Servlet 依赖）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@RequiredArgsConstructor
public class ExtDesktopDeviceAccessSupport {

    private static final Pattern DEVICE_ID_PATTERN = Pattern.compile("^[a-zA-Z0-9._:-]{8,64}$");

    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;

    /**
     * 解析当前管理端登录员工的真实归属租户、主键与登录账号（强锁定 {@code ownerTenantId}，免疫超管观察态）。
     *
     * @return 个人终端访问主体快照
     */
    public DeviceActor requireAuthenticatedOwner() {
        if (!LoginHelper.isLogin(SolidConstants.ADMIN_LOGIN_TYPE)) {
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "未登录或会话已失效");
        }
        Long userId = LoginHelper.getUserIdAsLong(SolidConstants.ADMIN_LOGIN_TYPE);
        if (userId == null || userId <= 0L) {
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "未识别当前登录用户");
        }
        Long ownerTenantId = resolveOwnerTenantId();
        String username = resolveCurrentAccountName(userId);
        return new DeviceActor(ownerTenantId, ownerTenantId, userId, username);
    }

    /**
     * 解析当前管理端管理员的生效工作租户（兼容超管跨租户切换观察态）与真实操作人快照。
     *
     * @return 管理端操作人快照（同时持有 {@code ownerTenantId} 与 {@code effectiveTenantId}）
     */
    public DeviceActor requireEffectiveTenantAdmin() {
        DeviceActor owner = requireAuthenticatedOwner();
        Long contextTenantId = TenantContextHolder.getTenantIdAsLong();
        Long effectiveTenantId = contextTenantId != null ? contextTenantId : owner.ownerTenantId();
        return new DeviceActor(owner.ownerTenantId(), effectiveTenantId, owner.userId(), owner.username());
    }

    /**
     * 强制校验认证心跳携带的桌面端请求头 {@code X-Client-Device == DESKTOP} 与合规 {@code X-Device-Id}。
     *
     * @param rawClientDevice 原始 {@code X-Client-Device} 请求头
     * @param rawDeviceId     原始 {@code X-Device-Id} 请求头
     * @return 校验通过且去除首尾空白的 {@code deviceId}
     * @throws BusinessException 缺失或格式非法时抛 {@code 129007}
     */
    public String requireDesktopHeartbeatDeviceId(String rawClientDevice, String rawDeviceId) {
        if (!StringUtils.hasText(rawClientDevice)
                || !SolidConstants.CLIENT_DEVICE_DESKTOP.equals(rawClientDevice.trim().toUpperCase(Locale.ROOT))) {
            throw new BusinessException(
                    ExtDesktopResultCode.DESKTOP_DEVICE_REQUEST_INVALID,
                    "桌面心跳必须携带 X-Client-Device: DESKTOP"
            );
        }
        String trimmedDeviceId = normalizeOptionalDeviceId(rawDeviceId);
        if (trimmedDeviceId == null || !isValidDeviceId(trimmedDeviceId)) {
            throw new BusinessException(
                    ExtDesktopResultCode.DESKTOP_DEVICE_REQUEST_INVALID,
                    "桌面心跳必须携带合法的 X-Device-Id（8~64 位字母、数字或 . _ : -）"
            );
        }
        return trimmedDeviceId;
    }

    /**
     * 校验设备指纹格式是否合法（8~64 位字母、数字或 {@code . _ : -}）。
     *
     * @param deviceId 设备指纹
     * @return 合法返回 {@code true}
     */
    public static boolean isValidDeviceId(String deviceId) {
        return StringUtils.hasText(deviceId) && DEVICE_ID_PATTERN.matcher(deviceId.trim()).matches();
    }

    /**
     * 规范化可选 {@code X-Device-Id} 请求头（留空返回 {@code null}）。
     *
     * @param rawDeviceId 原始请求头值
     * @return 去除首尾空白后的设备指纹或 {@code null}
     */
    public static String normalizeOptionalDeviceId(String rawDeviceId) {
        if (!StringUtils.hasText(rawDeviceId)) {
            return null;
        }
        return rawDeviceId.trim();
    }

    private Long resolveOwnerTenantId() {
        String rawTenantId = LoginHelper.getTenantId(SolidConstants.ADMIN_LOGIN_TYPE);
        if (!StringUtils.hasText(rawTenantId)) {
            SolidTenantProperties tenantProps = tenantPropertiesProvider != null
                    ? tenantPropertiesProvider.getIfAvailable()
                    : null;
            if (tenantProps == null || !tenantProps.isEnabled()) {
                return SolidConstants.PLATFORM_TENANT_ID;
            }
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "会话归属租户上下文无效");
        }
        try {
            return Long.parseLong(rawTenantId.trim());
        } catch (NumberFormatException ex) {
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "会话归属租户标识格式无效", ex);
        }
    }

    private String resolveCurrentAccountName(Long fallbackUserId) {
        LoginUser loginUser = LoginHelper.getLoginUser(SolidConstants.ADMIN_LOGIN_TYPE);
        if (loginUser != null) {
            if (StringUtils.hasText(loginUser.getUserAccount())) {
                return loginUser.getUserAccount().trim();
            }
            if (StringUtils.hasText(loginUser.getUserName())) {
                return loginUser.getUserName().trim();
            }
        }
        return String.valueOf(fallbackUserId);
    }

    /**
     * 桌面终端访问主体上下文快照。
     *
     * @param ownerTenantId     登录人真实归属租户主键
     * @param effectiveTenantId 当前生效工作租户主键（个人接口等于 {@code ownerTenantId}，管理端允许超管切换）
     * @param userId            当前员工用户主键
     * @param username          当前员工登录账号
     */
    public record DeviceActor(
            Long ownerTenantId,
            Long effectiveTenantId,
            Long userId,
            String username
    ) {
    }
}
