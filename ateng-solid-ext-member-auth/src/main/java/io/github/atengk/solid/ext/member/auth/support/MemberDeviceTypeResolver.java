package io.github.atengk.solid.ext.member.auth.support;

import org.springframework.util.StringUtils;

import java.util.Locale;

/**
 * C 端多终端设备类型统一推导工具（优先级：请求体 {@code deviceType} &gt; {@code X-App-Platform} &gt; 端点默认值）。
 *
 * @author Ateng
 * @since 2026-12-28
 */
public final class MemberDeviceTypeResolver {

    /**
     * 原生移动 App 默认设备类型
     */
    public static final String DEFAULT_MOBILE_APP = "MOBILE-APP";

    /**
     * 短信验证码登录默认设备类型
     */
    public static final String DEFAULT_H5 = "H5";

    /**
     * 演示模拟登录默认设备类型
     */
    public static final String DEFAULT_MOCK = "MOCK";

    /**
     * {@code X-App-Platform} 平台标识：Android
     */
    public static final String PLATFORM_ANDROID = "ANDROID";

    /**
     * {@code X-App-Platform} 平台标识：iOS
     */
    public static final String PLATFORM_IOS = "IOS";

    /**
     * 归一化设备类型：Android 原生端
     */
    public static final String DEVICE_APP_ANDROID = "APP-ANDROID";

    /**
     * 归一化设备类型：iOS 原生端
     */
    public static final String DEVICE_APP_IOS = "APP-IOS";

    private MemberDeviceTypeResolver() {
    }

    /**
     * 按 {@code body.deviceType -> X-App-Platform -> endpointDefault} 顺序推导最终设备类型。
     *
     * @param bodyDeviceType    请求体显式传入的设备类型（可空）
     * @param appPlatformHeader 请求头 {@code X-App-Platform}（仅映射 {@code ANDROID}/{@code IOS}，可空）
     * @param endpointDefault   端点缺省设备类型
     * @return 归一化大写设备类型
     */
    public static String resolve(String bodyDeviceType, String appPlatformHeader, String endpointDefault) {
        if (StringUtils.hasText(bodyDeviceType)) {
            return bodyDeviceType.trim().toUpperCase(Locale.ROOT);
        }
        if (StringUtils.hasText(appPlatformHeader)) {
            String normalizedPlatform = appPlatformHeader.trim().toUpperCase(Locale.ROOT);
            if (PLATFORM_ANDROID.equals(normalizedPlatform)) {
                return DEVICE_APP_ANDROID;
            }
            if (PLATFORM_IOS.equals(normalizedPlatform)) {
                return DEVICE_APP_IOS;
            }
        }
        return endpointDefault;
    }
}
