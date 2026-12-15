package io.github.atengk.solid.ext.sso.server.api.env;

import io.github.atengk.solid.ext.sso.server.api.properties.SolidExtSsoServerProperties;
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
 * {@code ext-sso-server} 单开关联动前置环境处理器。
 * <p>
 * 以最低优先级（{@code addLast}，允许高优先级 YAML/环境变量显式覆写）将单开关
 * {@code ateng.solid.ext.sso-server.enabled} 联动推导至底座 {@code ateng.boot.oauth2.server.*}：
 * 关闭态强制压制底座开关为 {@code false}（避免底座默认 {@code matchIfMissing=true} 误挂载协议端点与白名单）；
 * 开启态注入经校准的令牌寿命、{@code ALL_CLIENTS} 吊销范围、{@code openid} 自定义租户声明、
 * {@code logout-primary-session=false} 与 {@code jwk.auto-generate-dev-key=false} 安全基线。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
public class ExtSsoServerEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    /**
     * 低优先级默认兜底属性源名称
     */
    public static final String DEFAULTS_PROPERTY_SOURCE_NAME = "atengSolidExtSsoServerDefaults";

    /**
     * 执行优先级（紧靠配置文件与环境变量解析之后）
     */
    public static final int ORDER = Ordered.LOWEST_PRECEDENCE - 20;

    static final String EXT_ENABLED_KEY = "ateng.solid.ext.sso-server.enabled";
    static final String EXT_ISSUER_KEY = "ateng.solid.ext.sso-server.issuer";
    static final String EXT_ADMIN_ORIGIN_KEY = "ateng.solid.ext.sso-server.admin-frontend-origin";
    static final String EXT_ALLOW_INSECURE_HTTP_KEY = "ateng.solid.ext.sso-server.allow-insecure-http-redirect";

    static final String BOOT_ENABLED_KEY = "ateng.boot.oauth2.server.enabled";
    static final String BOOT_ISSUER_KEY = "ateng.boot.oauth2.server.issuer";
    static final String BOOT_ALLOW_INSECURE_HTTP_KEY = "ateng.boot.oauth2.server.allow-insecure-http-redirect";
    static final String BOOT_INCLUDE_USER_CLAIMS_KEY = "ateng.boot.oauth2.server.include-user-claims-in-id-token";
    static final String BOOT_CUSTOM_OPENID_CLAIM_0_KEY = "ateng.boot.oauth2.server.custom-scope-claims.openid[0]";
    static final String BOOT_CUSTOM_OPENID_CLAIM_1_KEY = "ateng.boot.oauth2.server.custom-scope-claims.openid[1]";
    static final String BOOT_LOGIN_PAGE_URL_KEY = "ateng.boot.oauth2.server.login-page-url";
    static final String BOOT_CONSENT_PAGE_URL_KEY = "ateng.boot.oauth2.server.consent-page-url";
    static final String BOOT_AUTH_REQ_TTL_KEY = "ateng.boot.oauth2.server.token.authorization-request-ttl";
    static final String BOOT_AUTH_CODE_TTL_KEY = "ateng.boot.oauth2.server.token.authorization-code-ttl";
    static final String BOOT_ACCESS_TOKEN_TTL_KEY = "ateng.boot.oauth2.server.token.access-token-ttl";
    static final String BOOT_ID_TOKEN_TTL_KEY = "ateng.boot.oauth2.server.token.id-token-ttl";
    static final String BOOT_REFRESH_TOKEN_TTL_KEY = "ateng.boot.oauth2.server.token.refresh-token-ttl";
    static final String BOOT_REFRESH_TOKEN_MAX_LIFETIME_KEY =
            "ateng.boot.oauth2.server.token.refresh-token-max-lifetime";
    static final String BOOT_JWKS_CACHE_MAX_AGE_KEY = "ateng.boot.oauth2.server.token.jwks-cache-max-age";
    static final String BOOT_LOGOUT_SCOPE_KEY = "ateng.boot.oauth2.server.logout.revocation-scope";
    static final String BOOT_LOGOUT_PRIMARY_SESSION_KEY = "ateng.boot.oauth2.server.logout.logout-primary-session";
    static final String BOOT_SATOKEN_LOGIN_TYPE_KEY = "ateng.boot.oauth2.server.satoken.login-type";
    static final String BOOT_JWK_AUTO_GEN_DEV_KEY = "ateng.boot.oauth2.server.jwk.auto-generate-dev-key";
    static final String BOOT_REDIS_KEY_PREFIX_KEY = "ateng.boot.oauth2.server.store.redis-key-prefix";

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

        boolean extEnabled = Boolean.TRUE.equals(bindBooleanOrNull(environment, EXT_ENABLED_KEY));
        Map<String, Object> defaults = new LinkedHashMap<>();
        if (!extEnabled) {
            // 底座 ateng-boot-oauth2-server 默认 matchIfMissing=true，关闭态必须显式压制为 false
            defaults.put(BOOT_ENABLED_KEY, Boolean.FALSE);
            propertySources.addLast(new MapPropertySource(DEFAULTS_PROPERTY_SOURCE_NAME, defaults));
            return;
        }

        String adminOrigin = trimTrailingSlashes(
                StringUtils.hasText(bindStringOrNull(environment, EXT_ADMIN_ORIGIN_KEY))
                        ? bindStringOrNull(environment, EXT_ADMIN_ORIGIN_KEY)
                        : SolidExtSsoServerProperties.DEFAULT_ADMIN_FRONTEND_ORIGIN
        );
        String consentUrl = adminOrigin + "/sso/consent";
        String issuer = bindStringOrNull(environment, EXT_ISSUER_KEY);
        boolean allowInsecureHttp = Boolean.TRUE.equals(bindBooleanOrNull(environment, EXT_ALLOW_INSECURE_HTTP_KEY));

        defaults.put(BOOT_ENABLED_KEY, Boolean.TRUE);
        if (StringUtils.hasText(issuer)) {
            defaults.put(BOOT_ISSUER_KEY, trimTrailingSlashes(issuer));
        }
        defaults.put(BOOT_ALLOW_INSECURE_HTTP_KEY, allowInsecureHttp);
        defaults.put(BOOT_INCLUDE_USER_CLAIMS_KEY, Boolean.TRUE);
        defaults.put(BOOT_CUSTOM_OPENID_CLAIM_0_KEY, "tenant_id");
        defaults.put(BOOT_CUSTOM_OPENID_CLAIM_1_KEY, "tenant_code");
        defaults.put(BOOT_LOGIN_PAGE_URL_KEY, consentUrl);
        defaults.put(BOOT_CONSENT_PAGE_URL_KEY, consentUrl);
        defaults.put(BOOT_AUTH_REQ_TTL_KEY, "5m");
        defaults.put(BOOT_AUTH_CODE_TTL_KEY, "60s");
        defaults.put(BOOT_ACCESS_TOKEN_TTL_KEY, "1h");
        defaults.put(BOOT_ID_TOKEN_TTL_KEY, "1h");
        defaults.put(BOOT_REFRESH_TOKEN_TTL_KEY, "7d");
        defaults.put(BOOT_REFRESH_TOKEN_MAX_LIFETIME_KEY, "30d");
        defaults.put(BOOT_JWKS_CACHE_MAX_AGE_KEY, "600s");
        defaults.put(BOOT_LOGOUT_SCOPE_KEY, "ALL_CLIENTS");
        defaults.put(BOOT_LOGOUT_PRIMARY_SESSION_KEY, Boolean.FALSE);
        defaults.put(BOOT_SATOKEN_LOGIN_TYPE_KEY, "admin");
        defaults.put(BOOT_JWK_AUTO_GEN_DEV_KEY, Boolean.FALSE);
        defaults.put(BOOT_REDIS_KEY_PREFIX_KEY, "solid:ext:sso-server:");
        propertySources.addLast(new MapPropertySource(DEFAULTS_PROPERTY_SOURCE_NAME, defaults));
    }

    private static Boolean bindBooleanOrNull(ConfigurableEnvironment environment, String key) {
        try {
            return Binder.get(environment).bind(key, Boolean.class).orElse(null);
        } catch (Exception ex) {
            String raw = environment.getProperty(key);
            return StringUtils.hasText(raw) ? Boolean.parseBoolean(raw.trim()) : null;
        }
    }

    private static String bindStringOrNull(ConfigurableEnvironment environment, String key) {
        try {
            return Binder.get(environment).bind(key, String.class).orElse(null);
        } catch (Exception ex) {
            return environment.getProperty(key);
        }
    }

    private static String trimTrailingSlashes(String raw) {
        String result = raw.trim();
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }
}
