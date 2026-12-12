package io.github.atengk.solid.ext.notice.env;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * {@code ext-notice} 与共享实时底座联动前置环境处理器。
 * <p>
 * 读取 {@code ext-notice} 与 {@code ext-screen} 各自的开关状态，以纯字符串布尔 OR 运算幂等推导并回写
 * {@code ateng.boot.realtime.{enabled,sse.enabled,websocket.enabled}} 至最低优先级默认属性源
 * {@link #DEFAULTS_PROPERTY_SOURCE_NAME}（{@code addLast}），确保在全关、单开 SSE、单开 WS 与双开共存四态下
 * 自动收敛而无需人工维护额外公共总开关，同时保留显式运维配置的更高优先级覆写能力。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-12
 */
public class ExtNoticeEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    /**
     * 共享实时底座开启态低优先级默认属性源名称
     */
    public static final String DEFAULTS_PROPERTY_SOURCE_NAME = "atengSolidSharedRealtimeDefaults";

    /**
     * 执行优先级（紧靠配置文件与环境变量解析之后）
     */
    public static final int ORDER = Ordered.LOWEST_PRECEDENCE - 20;

    static final String NOTICE_ENABLED_KEY = "ateng.solid.ext.notice.enabled";
    static final String NOTICE_REALTIME_ENABLED_KEY = "ateng.solid.ext.notice.realtime-enabled";
    static final String SCREEN_ENABLED_KEY = "ateng.solid.ext.screen.enabled";
    static final String SCREEN_REALTIME_ENABLED_KEY = "ateng.solid.ext.screen.realtime-enabled";

    static final String BOOT_REALTIME_ENABLED_KEY = "ateng.boot.realtime.enabled";
    static final String BOOT_REALTIME_SSE_ENABLED_KEY = "ateng.boot.realtime.sse.enabled";
    static final String BOOT_REALTIME_WEBSOCKET_ENABLED_KEY = "ateng.boot.realtime.websocket.enabled";

    @Override
    public int getOrder() {
        return ORDER;
    }

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        if (environment == null) {
            return;
        }
        MutablePropertySources propertySources = environment.getPropertySources();
        propertySources.remove(DEFAULTS_PROPERTY_SOURCE_NAME);

        boolean sseEffective = isTrue(environment, NOTICE_ENABLED_KEY)
                && isTrue(environment, NOTICE_REALTIME_ENABLED_KEY);
        boolean wsEffective = isTrue(environment, SCREEN_ENABLED_KEY)
                && isTrue(environment, SCREEN_REALTIME_ENABLED_KEY);
        boolean realtimeEffective = sseEffective || wsEffective;

        Map<String, Object> defaults = new LinkedHashMap<>(4);
        defaults.put(BOOT_REALTIME_ENABLED_KEY, realtimeEffective);
        defaults.put(BOOT_REALTIME_SSE_ENABLED_KEY, sseEffective);
        defaults.put(BOOT_REALTIME_WEBSOCKET_ENABLED_KEY, wsEffective);
        propertySources.addLast(new MapPropertySource(DEFAULTS_PROPERTY_SOURCE_NAME, defaults));
    }

    private static boolean isTrue(ConfigurableEnvironment environment, String key) {
        try {
            return Boolean.TRUE.equals(Binder.get(environment).bind(key, Boolean.class).orElse(null));
        } catch (Exception ex) {
            String raw = environment.getProperty(key);
            if (!StringUtils.hasText(raw)) {
                return false;
            }
            return Boolean.parseBoolean(raw.trim());
        }
    }
}
