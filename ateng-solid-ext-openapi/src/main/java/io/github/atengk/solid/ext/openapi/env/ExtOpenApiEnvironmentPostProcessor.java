package io.github.atengk.solid.ext.openapi.env;

import io.github.atengk.boot.openapi.env.OpenApiEnvironmentPostProcessor;
import io.github.atengk.solid.common.constant.SolidConstants;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 接口文档扩展前置环境处理器（早于底座 {@link OpenApiEnvironmentPostProcessor} 执行）。
 * <p>
 * 承担两项硬职责：
 * 1. 生产三重熔断防线：当激活 {@code prod} 及其变体 Profile 时，任一文档开关解析为 {@code true} 即刻 Fail-Fast 阻断启动；
 * 2. 单开关收敛联动：当 {@code ateng.solid.ext.openapi.enabled} 非 {@code true} 时强置底座关闭，启用时补齐 {@code satoken-admin} 鉴权与白名单默认值。
 *
 * @author Ateng
 * @since 2026-12-06
 */
public class ExtOpenApiEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    /**
     * 前置覆盖属性源名称（关闭态高优先级压低，开启态低优先级兜底）
     */
    public static final String PROPERTY_SOURCE_NAME = "atengSolidExtOpenApiOverride";

    /**
     * 执行优先级（严格早于底座 OpenApiEnvironmentPostProcessor）
     */
    public static final int ORDER = OpenApiEnvironmentPostProcessor.ORDER - 10;

    static final String EXT_OPENAPI_ENABLED_KEY = "ateng.solid.ext.openapi.enabled";
    static final String BOOT_OPENAPI_ENABLED_KEY = "ateng.boot.openapi.enabled";
    static final String SPRINGDOC_API_DOCS_ENABLED_KEY = "springdoc.api-docs.enabled";
    static final String SPRINGDOC_SWAGGER_UI_ENABLED_KEY = "springdoc.swagger-ui.enabled";
    static final String SATOKEN_OPENAPI_ENABLED_KEY = "ateng.boot.satoken.openapi.enabled";
    static final String ADMIN_TOKEN_NAME = "satoken-admin";

    private static final List<String> PROD_FORBIDDEN_TRUE_KEYS = List.of(
            EXT_OPENAPI_ENABLED_KEY,
            BOOT_OPENAPI_ENABLED_KEY,
            SPRINGDOC_API_DOCS_ENABLED_KEY,
            SPRINGDOC_SWAGGER_UI_ENABLED_KEY
    );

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
        propertySources.remove(PROPERTY_SOURCE_NAME);

        // 1. 生产环境硬熔断：prod Profile 下任一文档开关被强开时直接 Fail-Fast 阻断启动
        if (isProdProfileActive(environment)) {
            for (String key : PROD_FORBIDDEN_TRUE_KEYS) {
                if (Boolean.TRUE.equals(bindBooleanOrNull(environment, key))) {
                    throw new IllegalStateException(
                            "生产环境（prod）严禁开启 OpenAPI / Swagger 文档开关，请关闭配置项: " + key
                    );
                }
            }
            applyDisabledOverrides(propertySources);
            return;
        }

        // 2. 单开关收敛：仅当 ext.openapi.enabled=true 时放行并注入对齐默认项，其余状态强置底座关闭
        boolean extEnabled = Boolean.TRUE.equals(bindBooleanOrNull(environment, EXT_OPENAPI_ENABLED_KEY));
        if (!extEnabled) {
            applyDisabledOverrides(propertySources);
            return;
        }

        applyEnabledDefaults(environment, propertySources);
    }

    private static void applyDisabledOverrides(MutablePropertySources propertySources) {
        Map<String, Object> disabled = new LinkedHashMap<>(4);
        disabled.put(BOOT_OPENAPI_ENABLED_KEY, Boolean.FALSE);
        disabled.put(SPRINGDOC_API_DOCS_ENABLED_KEY, Boolean.FALSE);
        disabled.put(SPRINGDOC_SWAGGER_UI_ENABLED_KEY, Boolean.FALSE);
        disabled.put(SATOKEN_OPENAPI_ENABLED_KEY, Boolean.FALSE);
        propertySources.addFirst(new MapPropertySource(PROPERTY_SOURCE_NAME, disabled));
    }

    private static void applyEnabledDefaults(
            ConfigurableEnvironment environment,
            MutablePropertySources propertySources
    ) {
        Map<String, Object> defaults = new LinkedHashMap<>(12);
        defaults.put(BOOT_OPENAPI_ENABLED_KEY, Boolean.TRUE);
        defaults.put(SATOKEN_OPENAPI_ENABLED_KEY, Boolean.FALSE);
        defaults.put("ateng.boot.openapi.satoken.enabled", Boolean.TRUE);
        defaults.put("ateng.boot.openapi.satoken.login-type", SolidConstants.ADMIN_LOGIN_TYPE);
        defaults.put("ateng.boot.openapi.satoken.token-name", ADMIN_TOKEN_NAME);
        defaults.put("ateng.boot.openapi.satoken.auto-whitelist", Boolean.TRUE);
        defaults.put("ateng.boot.openapi.guard.mode", "NONE");
        defaults.put("ateng.boot.openapi.headers.tenant-id", Boolean.TRUE);
        defaults.put("ateng.boot.openapi.headers.trace-id", Boolean.TRUE);

        String title = resolveNonBlankText(environment, "ateng.solid.ext.openapi.title", "企业管理后台接口文档");
        String description = resolveNonBlankText(
                environment,
                "ateng.solid.ext.openapi.description",
                "管理端认证、系统管理与可插拔扩展接口契约（仅限开发与测试环境启用）"
        );
        String version = resolveNonBlankText(environment, "ateng.solid.ext.openapi.version", "v1");
        defaults.put("ateng.boot.openapi.title", title);
        defaults.put("ateng.boot.openapi.description", description);
        defaults.put("ateng.boot.openapi.version", version);

        propertySources.addLast(new MapPropertySource(PROPERTY_SOURCE_NAME, defaults));
    }

    private static boolean isProdProfileActive(ConfigurableEnvironment environment) {
        for (String profile : environment.getActiveProfiles()) {
            if (!StringUtils.hasText(profile)) {
                continue;
            }
            String lower = profile.trim().toLowerCase(Locale.ROOT);
            if ("prod".equals(lower)
                    || "production".equals(lower)
                    || lower.startsWith("prod-")
                    || lower.startsWith("prod_")) {
                return true;
            }
        }
        return false;
    }

    private static Boolean bindBooleanOrNull(ConfigurableEnvironment environment, String key) {
        try {
            return Binder.get(environment).bind(key, Boolean.class).orElse(null);
        } catch (Exception ex) {
            String raw = environment.getProperty(key);
            if (!StringUtils.hasText(raw)) {
                return null;
            }
            return Boolean.parseBoolean(raw.trim());
        }
    }

    private static String resolveNonBlankText(
            ConfigurableEnvironment environment,
            String key,
            String fallback
    ) {
        try {
            String value = Binder.get(environment).bind(key, String.class).orElse(null);
            return StringUtils.hasText(value) ? value.trim() : fallback;
        } catch (Exception ex) {
            return fallback;
        }
    }
}
