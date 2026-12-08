package io.github.atengk.solid.ext.auth.social.auth.properties;

import io.github.atengk.boot.social.config.DingtalkAppConfig;
import io.github.atengk.boot.social.config.GiteeAppConfig;
import io.github.atengk.boot.social.config.GithubAppConfig;
import io.github.atengk.boot.social.config.OidcAppConfig;
import io.github.atengk.boot.social.config.WecomAppConfig;
import io.github.atengk.boot.social.http.SocialProxyConfig;
import io.github.atengk.boot.social.model.SocialProviderType;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 第三方社交登录扩展（{@code ateng.solid.ext.auth-social.*}）强类型配置属性与启动期边界校验。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Data
@Slf4j
@ConfigurationProperties(prefix = "ateng.solid.ext.auth-social")
public class SolidExtAuthSocialProperties implements InitializingBean {

    private static final int MIN_LOGIN_TICKET_SECONDS = 15;
    private static final int MAX_LOGIN_TICKET_SECONDS = 300;
    private static final int MIN_BIND_TICKET_SECONDS = 60;
    private static final int MAX_BIND_TICKET_SECONDS = 1800;
    private static final int MAX_PROVIDER_KEY_LENGTH = 64;
    private static final Pattern PROVIDER_KEY_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9_-]*$");

    /**
     * 扩展总开关（默认 {@code false}）
     */
    private boolean enabled = false;

    /**
     * 允许动态回调与站内回跳校验的精确 Origin 白名单（格式 {@code scheme://host[:port]}）
     */
    private List<String> allowedRedirectOrigins = new ArrayList<>();

    /**
     * 社交直登一次性票据（{@code socialLoginTicket}）有效时长（秒，默认 {@code 60}，允许 {@code 15 ~ 300}）
     */
    private int loginTicketExpireSeconds = 60;

    /**
     * 社交首登绑定一次性票据（{@code socialBindTicket}）有效时长（秒，默认 {@code 600}，允许 {@code 60 ~ 1800}）
     */
    private int bindTicketExpireSeconds = 600;

    /**
     * 非生产环境无 Redis 时单机降级票据缓存容量上限（默认 {@code 10000}）
     */
    private int inMemoryMaxEntries = 10000;

    /**
     * 全局是否拒绝第三方快照虚拟账号（后台管理默认 {@code true}）
     */
    private boolean rejectSnapshotUser = true;

    /**
     * 各社交渠道实例配置表（键为小写渠道配置键 {@code providerKey}，映射底层 {@code appKey}）
     */
    private Map<String, ProviderItem> providers = new LinkedHashMap<>();

    /**
     * 启动期自动执行数值范围与渠道键格式校验。
     */
    @Override
    public void afterPropertiesSet() {
        validate();
    }

    /**
     * 校验全部基础配置边界与渠道配置键规范。
     */
    public void validate() {
        if (loginTicketExpireSeconds < MIN_LOGIN_TICKET_SECONDS || loginTicketExpireSeconds > MAX_LOGIN_TICKET_SECONDS) {
            throw new IllegalArgumentException(
                    "ateng.solid.ext.auth-social.login-ticket-expire-seconds 必须介于 15 与 300 之间: "
                            + loginTicketExpireSeconds
            );
        }
        if (bindTicketExpireSeconds < MIN_BIND_TICKET_SECONDS || bindTicketExpireSeconds > MAX_BIND_TICKET_SECONDS) {
            throw new IllegalArgumentException(
                    "ateng.solid.ext.auth-social.bind-ticket-expire-seconds 必须介于 60 与 1800 之间: "
                            + bindTicketExpireSeconds
            );
        }
        if (inMemoryMaxEntries < 1) {
            throw new IllegalArgumentException(
                    "ateng.solid.ext.auth-social.in-memory-max-entries 必须大于等于 1: " + inMemoryMaxEntries
            );
        }
        if (providers != null) {
            for (Map.Entry<String, ProviderItem> entry : providers.entrySet()) {
                String key = entry.getKey();
                if (!StringUtils.hasText(key)
                        || key.length() > MAX_PROVIDER_KEY_LENGTH
                        || !PROVIDER_KEY_PATTERN.matcher(key).matches()) {
                    throw new IllegalArgumentException(
                            "ateng.solid.ext.auth-social.providers.<key> 必须为 1~64 位小写字母/数字/连字符/下划线标识: " + key
                    );
                }
            }
        }
        if (!enabled && hasAnyEnabledProvider()) {
            log.warn("检测到 ateng.solid.ext.auth-social.enabled=false 而存在已启用的渠道配置，社交登录入口保持关闭态");
        }
    }

    /**
     * 判断是否至少存在一个启用状态的社交渠道。
     *
     * @return 至少一个渠道启用时返回 {@code true}
     */
    public boolean hasAnyEnabledProvider() {
        if (providers == null || providers.isEmpty()) {
            return false;
        }
        return providers.values().stream().anyMatch(item -> item != null && item.isEnabled());
    }

    /**
     * 在扩展开启态下查询指定 {@code providerKey} 对应的已启用渠道配置。
     *
     * @param providerKey 社交渠道配置键（不区分大小写输入，按小写匹配）
     * @return 命中的已启用渠道配置；未配置或未启用时返回 {@code null}
     */
    public ProviderItem findEnabledProvider(String providerKey) {
        if (!enabled || !StringUtils.hasText(providerKey) || providers == null || providers.isEmpty()) {
            return null;
        }
        String normalizedKey = providerKey.trim().toLowerCase(Locale.ROOT);
        ProviderItem item = providers.get(normalizedKey);
        return item != null && item.isEnabled() ? item : null;
    }

    /**
     * 检索全部已启用的社交渠道并按 {@code sort ASC, providerKey ASC} 确定性排序。
     *
     * @return 排序后的已启用渠道条目列表
     */
    public List<EnabledProviderEntry> listEnabledProvidersSorted() {
        if (!enabled || providers == null || providers.isEmpty()) {
            return List.of();
        }
        return providers.entrySet().stream()
                .filter(entry -> StringUtils.hasText(entry.getKey())
                        && entry.getValue() != null
                        && entry.getValue().isEnabled())
                .map(entry -> new EnabledProviderEntry(
                        entry.getKey().trim().toLowerCase(Locale.ROOT),
                        entry.getValue()
                ))
                .sorted(Comparator
                        .comparingInt((EnabledProviderEntry e) -> e.config().getSort())
                        .thenComparing(EnabledProviderEntry::providerKey))
                .toList();
    }

    /**
     * 解析指定渠道实际生效的“拒绝快照虚拟账号”开关。
     *
     * @param item 渠道配置项
     * @return 拒绝快照号时返回 {@code true}
     */
    public boolean resolveEffectiveRejectSnapshotUser(ProviderItem item) {
        if (item != null && item.getRejectSnapshotUser() != null) {
            return item.getRejectSnapshotUser();
        }
        return rejectSnapshotUser;
    }

    /**
     * 已启用社交渠道键与配置聚合条目。
     *
     * @param providerKey 小写渠道配置键
     * @param config      渠道强类型配置
     */
    public record EnabledProviderEntry(String providerKey, ProviderItem config) {
    }

    /**
     * 单个社交渠道实例强类型配置（复用底座平台嵌套配置与代理配置）。
     */
    @Data
    public static class ProviderItem {

        /**
         * 单渠道启用开关（默认 {@code false}）
         */
        private boolean enabled = false;

        /**
         * 底层社交平台协议类型（WECOM / DINGTALK / FEISHU / WECHAT_OPEN / GITHUB / GITEE / OIDC）
         */
        private String provider;

        /**
         * 前端登录页与个人中心展示名称
         */
        private String displayName;

        /**
         * 前端图标标识（留空回退归一化平台标识）
         */
        private String icon;

        /**
         * 展示排序（升序，默认 {@code 100}）
         */
        private int sort = 100;

        /**
         * OAuth2 client_id / appid / 企微 corpid
         */
        private String clientId;

        /**
         * OAuth2 client_secret（通过环境变量或密文占位符注入）
         */
        private String clientSecret;

        /**
         * 静态兜底回调 URL（动态请求携带 {@code redirectUri} 时经底座 B50 覆写）
         */
        private String redirectUri = "";

        /**
         * 可选覆写授权 Scope 列表
         */
        private List<String> scopes = new ArrayList<>();

        /**
         * 可选覆写 PKCE 开关（为空由协议适配器默认决策）
         */
        private Boolean pkce;

        /**
         * 跳过 OAuth2 state 核验（生产环境严禁开启）
         */
        private boolean ignoreCheckState = false;

        /**
         * 可选覆盖全局拒绝快照虚拟账号开关
         */
        private Boolean rejectSnapshotUser;

        /**
         * 可选单渠道 HTTP 连接超时
         */
        private Duration connectTimeout;

        /**
         * 可选单渠道 HTTP 读取超时
         */
        private Duration readTimeout;

        /**
         * 企业微信（WECOM）扩展配置
         */
        private WecomAppConfig wecom;

        /**
         * 钉钉（DINGTALK）扩展配置
         */
        private DingtalkAppConfig dingtalk;

        /**
         * GitHub 扩展配置
         */
        private GithubAppConfig github;

        /**
         * Gitee 扩展配置
         */
        private GiteeAppConfig gitee;

        /**
         * OIDC 扩展配置
         */
        private OidcAppConfig oidc;

        /**
         * 出口网络代理配置
         */
        private SocialProxyConfig proxy;

        /**
         * 平台透传附加参数
         */
        private Map<String, String> extra = new LinkedHashMap<>();

        /**
         * 解析并归一化大写平台类型字符串（未识别返回原大写或空串）。
         *
         * @return 归一化大写平台类型编码
         */
        public String resolveNormalizedProviderType() {
            return StringUtils.hasText(provider)
                    ? SocialProviderType.normalize(provider)
                    : "";
        }
    }
}
