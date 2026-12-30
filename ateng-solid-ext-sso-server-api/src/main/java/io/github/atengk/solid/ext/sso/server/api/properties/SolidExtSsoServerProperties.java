package io.github.atengk.solid.ext.sso.server.api.properties;

import io.github.atengk.solid.ext.sso.server.api.support.SsoCustomSchemeSupport;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * 企业统一身份源（{@code ext-sso-server}）强类型配置属性。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@ConfigurationProperties(prefix = "ateng.solid.ext.sso-server")
public class SolidExtSsoServerProperties {

    /**
     * 默认管理端前端基址
     */
    public static final String DEFAULT_ADMIN_FRONTEND_ORIGIN = "http://localhost:28000";

    /**
     * 默认启用客户端允许来源投影 Redis Set 键
     */
    public static final String DEFAULT_CORS_ORIGINS_REDIS_KEY = "solid:ext:sso-server:cors:origins";

    /**
     * 默认跨节点热同步 Pub/Sub 频道名
     */
    public static final String DEFAULT_RUNTIME_SYNC_CHANNEL = "solid:ext:sso-server:runtime-sync";

    /**
     * 默认首次自生 RSA-2048 签名密钥 Redisson 分布式锁键
     */
    public static final String DEFAULT_JWK_INIT_LOCK_KEY = "solid:ext:sso-server:jwk:init-lock";

    /**
     * 双层可选运行总开关（关闭时不挂载端点、迁移、监听器与白名单）
     */
    private boolean enabled = false;

    /**
     * 静态权威发行方 {@code iss}（生产环境必填且强制 {@code https://}；开发环境留空可回落请求源）
     */
    private String issuer;

    /**
     * 管理端 SPA 基址（生产环境必填且强制 {@code https://}），用于拼接 {@code /sso/consent}
     */
    private String adminFrontendOrigin = DEFAULT_ADMIN_FRONTEND_ORIGIN;

    /**
     * 是否允许本地回环 HTTP 回调（生产环境开启将触发 Fail-Fast 启动阻断）
     */
    private boolean allowInsecureHttpRedirect = false;

    /**
     * 受控放行的自定义协议 Scheme 白名单（例如 {@code solid-desktop}、{@code tauri}）。
     * 默认空集合保持 Fail-Closed；仅当非空且全部通过 RFC 3986 语法与 23 项高危协议黑名单校验时，
     * 才自动联动开启底座 {@code allow-custom-scheme-redirect}，并仅对 {@code PUBLIC} 客户端与受控自定义 Origin 生效。
     */
    private List<String> allowedCustomSchemes = Collections.emptyList();

    /**
     * RSA 签名密钥轮换后旧公钥留在 JWKS 宽限验签时长，默认 7 天
     */
    private Duration jwkRetireGraceDuration = Duration.ofDays(7);

    /**
     * 客户端密钥轮换默认副密钥宽限小时数（允许 {@code 0/1/6/24/72}）
     */
    private int defaultSecretGraceHours = 24;

    /**
     * 认证协议切片本地公开客户端元数据与 JWKS 短缓存 TTL
     */
    private Duration runtimeCacheTtl = Duration.ofSeconds(30);

    /**
     * 启用客户端 {@code allowed_origins} 并集投影 Redis Set 键
     */
    private String corsOriginsRedisKey = DEFAULT_CORS_ORIGINS_REDIS_KEY;

    /**
     * 跨节点 {@code storage -> auth} 缓存驱逐与令牌吊销 Pub/Sub 频道名
     */
    private String runtimeSyncChannel = DEFAULT_RUNTIME_SYNC_CHANNEL;

    /**
     * 首次启动自动生成 RSA-2048 主密钥 Redisson 分布式锁键
     */
    private String jwkInitLockKey = DEFAULT_JWK_INIT_LOCK_KEY;

    /**
     * 返回去除末尾斜杠后的规范化管理端前端基址；空白时回退默认值。
     *
     * @return 规范化管理端 Origin
     */
    public String resolveTrimmedAdminOrigin() {
        String candidate = StringUtils.hasText(adminFrontendOrigin)
                ? adminFrontendOrigin.trim()
                : DEFAULT_ADMIN_FRONTEND_ORIGIN;
        while (candidate.endsWith("/")) {
            candidate = candidate.substring(0, candidate.length() - 1);
        }
        return candidate;
    }

    /**
     * 返回去除首尾空白后的静态发行方地址（末尾不含斜杠）；空白时返回 {@code null}。
     *
     * @return 规范化发行方地址或 {@code null}
     */
    public String resolveTrimmedIssuer() {
        if (!StringUtils.hasText(issuer)) {
            return null;
        }
        String trimmed = issuer.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    /**
     * 返回经 RFC 3986 语法与 23 项高危协议黑名单校验并规范化为小写的自定义 Scheme 白名单集合。
     *
     * @return 不可变小写 Scheme 白名单集合（未配置时返回空集合）
     */
    public Set<String> resolveNormalizedAllowedCustomSchemes() {
        return SsoCustomSchemeSupport.normalizeAndValidateAllowedCustomSchemes(allowedCustomSchemes);
    }
}
