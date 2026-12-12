package io.github.atengk.solid.ext.screen.env;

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
 * {@code ext-screen} 与共享实时底座联动前置环境处理器。
 * <p>
 * 与 {@code ExtNoticeEnvironmentPostProcessor} 共享幂等布尔 OR 推导并更新
 * {@link #DEFAULTS_PROPERTY_SOURCE_NAME}（{@code addLast}）；当大屏 WebSocket 实时通道启用时，
 * 自动兜底注入后台/公开双端点配置、{@code 512KB} 文本帧上限、{@code DROP_OLDEST_DROPPABLE} 背压策略
 * 以及客户端只读订阅权限基线，同时保持高优先级显式 YAML/环境变量可覆盖能力。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-12
 */
public class ExtScreenEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    /**
     * 共享实时底座开启态低优先级默认属性源名称（与 ext-notice 共享同源键）
     */
    public static final String DEFAULTS_PROPERTY_SOURCE_NAME = "atengSolidSharedRealtimeDefaults";

    /**
     * 执行优先级（紧随 ExtNoticeEnvironmentPostProcessor 之后运行以追加 WS 端点基线）
     */
    public static final int ORDER = Ordered.LOWEST_PRECEDENCE - 19;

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

        Map<String, Object> defaults = new LinkedHashMap<>(24);
        defaults.put(BOOT_REALTIME_ENABLED_KEY, realtimeEffective);
        defaults.put(BOOT_REALTIME_SSE_ENABLED_KEY, sseEffective);
        defaults.put(BOOT_REALTIME_WEBSOCKET_ENABLED_KEY, wsEffective);

        if (wsEffective) {
            defaults.put("ateng.boot.realtime.websocket.path", "/admin/ext/screen/ws");
            defaults.put("ateng.boot.realtime.websocket.max-text-message-buffer-size", "512KB");
            defaults.put("ateng.boot.realtime.websocket.overflow-policy", "DROP_OLDEST_DROPPABLE");
            defaults.put("ateng.boot.realtime.group.client-subscribe-enabled", Boolean.TRUE);
            defaults.put("ateng.boot.realtime.group.allow-subscribe-on-read-only", Boolean.TRUE);

            defaults.put("ateng.boot.realtime.websocket.endpoints.default.path", "/admin/ext/screen/ws");
            defaults.put("ateng.boot.realtime.websocket.endpoints.default.allowed-auth-types[0]", "ws_ticket");
            defaults.put("ateng.boot.realtime.websocket.endpoints.default.allow-anonymous", Boolean.FALSE);
            defaults.put("ateng.boot.realtime.websocket.endpoints.default.read-only", Boolean.TRUE);
            defaults.put("ateng.boot.realtime.websocket.endpoints.default.token-query-param-names[0]", "ticket");
            defaults.put("ateng.boot.realtime.websocket.endpoints.default.token-query-param-names[1]", "ws_ticket");

            defaults.put("ateng.boot.realtime.websocket.endpoints.screen-public.path", "/public/ext/screen/ws");
            defaults.put("ateng.boot.realtime.websocket.endpoints.screen-public.allowed-auth-types[0]", "share_ticket");
            defaults.put("ateng.boot.realtime.websocket.endpoints.screen-public.allow-anonymous", Boolean.FALSE);
            defaults.put("ateng.boot.realtime.websocket.endpoints.screen-public.read-only", Boolean.TRUE);
            defaults.put("ateng.boot.realtime.websocket.endpoints.screen-public.max-connections-per-user", 0);
            defaults.put("ateng.boot.realtime.websocket.endpoints.screen-public.token-query-param-names[0]", "ticket");
            defaults.put("ateng.boot.realtime.websocket.endpoints.screen-public.token-query-param-names[1]", "ws_ticket");
        }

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
