package io.github.atengk.solid.auth.service;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.constant.SolidConstants;
import org.springframework.util.StringUtils;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 管理端员工多设备请求头（{@code X-Client-Device} / {@code X-Device-Id}）Fail-Closed 解析与格式校验辅助工具。
 *
 * @author Ateng
 * @since 2026-12-30
 */
final class ClientDeviceHeaderSupport {

    /**
     * 终端持久指纹合法字符集与长度约束：8~64 位字母、数字或 {@code . _ : -}
     */
    private static final Pattern DEVICE_ID_PATTERN = Pattern.compile("^[a-zA-Z0-9._:-]{8,64}$");

    private ClientDeviceHeaderSupport() {
    }

    /**
     * 解析并严格校验登录入口的设备类型与设备指纹请求头。
     * <p>
     * 规则约定：
     * 1. 一阶段主登录（{@code primaryLoginGrant == true}）中 {@code X-Client-Device} 留空默认归一为 {@code WEB}；
     *    二阶段回流（{@code primaryLoginGrant == false}，如 {@code grantType=mfa}）中留空保留 {@code null}，
     *    交由二阶段处理器按一阶段封存设备上下文恢复，一旦显式携带则须与一阶段一致；
     * 2. 非空 {@code X-Client-Device} 去首尾空白转大写后不在 {@code {WEB, DESKTOP}} 立即抛出 {@code 400}；
     * 3. 判定为 {@code DESKTOP} 时强制校验 {@code X-Device-Id} 非空且匹配 {@code ^[a-zA-Z0-9._:-]{8,64}$}；
     * 4. 非 {@code DESKTOP} 场景若携带非空 {@code X-Device-Id} 同样校验上述格式正则，非法抛出 {@code 400}。
     * </p>
     *
     * @param rawClientDevice   原始 {@code X-Client-Device} 请求头
     * @param rawDeviceId       原始 {@code X-Device-Id} 请求头
     * @param primaryLoginGrant 当前授权处理器是否属于一阶段主登录入口
     * @return 校验并归一后的设备上下文
     * @throws BusinessException 设备类型不在白名单或设备指纹缺失/格式非法时抛出 {@code 400}
     */
    static ResolvedDeviceContext resolveForLogin(
            String rawClientDevice,
            String rawDeviceId,
            boolean primaryLoginGrant
    ) {
        String normalizedDevice = normalizeDeviceHeader(rawClientDevice, primaryLoginGrant);
        String trimmedDeviceId = StringUtils.hasText(rawDeviceId) ? rawDeviceId.trim() : null;

        if (SolidConstants.CLIENT_DEVICE_DESKTOP.equals(normalizedDevice)) {
            if (trimmedDeviceId == null || !DEVICE_ID_PATTERN.matcher(trimmedDeviceId).matches()) {
                throw new BusinessException(
                        CommonResultCode.BAD_REQUEST,
                        "桌面端登录必须提供合法的 X-Device-Id（8~64 位字母、数字或 . _ : -）"
                );
            }
        } else if (trimmedDeviceId != null && !DEVICE_ID_PATTERN.matcher(trimmedDeviceId).matches()) {
            throw new BusinessException(
                    CommonResultCode.BAD_REQUEST,
                    "X-Device-Id 格式不合法（仅允许 8~64 位字母、数字或 . _ : -）"
            );
        }

        return new ResolvedDeviceContext(normalizedDevice, trimmedDeviceId);
    }

    /**
     * 校验并归一化在线会话分页查询的可选 {@code loginDevice} 筛选条件。
     *
     * @param rawLoginDevice 原始终端类型筛选参数
     * @return 留空返回 {@code null}，合法返回大写 {@code WEB} 或 {@code DESKTOP}
     * @throws BusinessException 非空但不在白名单时抛出 {@code 400}
     */
    static String normalizeOptionalLoginDeviceFilter(String rawLoginDevice) {
        return normalizeDeviceHeader(rawLoginDevice, false);
    }

    private static String normalizeDeviceHeader(String rawClientDevice, boolean defaultToWebWhenBlank) {
        if (!StringUtils.hasText(rawClientDevice)) {
            return defaultToWebWhenBlank ? SolidConstants.CLIENT_DEVICE_WEB : null;
        }
        String normalized = rawClientDevice.trim().toUpperCase(Locale.ROOT);
        if (!SolidConstants.CLIENT_DEVICE_WEB.equals(normalized)
                && !SolidConstants.CLIENT_DEVICE_DESKTOP.equals(normalized)) {
            throw new BusinessException(
                    CommonResultCode.BAD_REQUEST,
                    "不支持的客户端设备类型（仅允许 WEB 或 DESKTOP）"
            );
        }
        return normalized;
    }

    /**
     * 解析后的登录设备上下文。
     *
     * @param loginDevice 归一后的设备类型（主登录非空；二阶段未传头时为 {@code null}）
     * @param deviceId    校验通过的客户端终端指纹（可为空）
     */
    record ResolvedDeviceContext(String loginDevice, String deviceId) {
    }
}
