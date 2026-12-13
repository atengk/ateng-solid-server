package io.github.atengk.solid.ext.message.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.util.NetUtil;
import io.github.atengk.solid.ext.message.enums.ExtMessageResultCode;
import io.github.atengk.solid.ext.message.properties.SolidExtMessageProperties;
import org.springframework.core.env.Environment;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * 群机器人 Webhook 出站 SSRF 硬防线与官方域名白名单校验器。
 * <p>
 * 强制校验 {@code https://} 协议、官方域名白名单（企微/钉钉/飞书与显式配置允许域名）及
 * {@link NetUtil#isInternalOrReservedAddress(InetAddress)} 全量 DNS 解析 IP 校验；仅当处于非生产
 * Profile 且显式开启 {@code allow-private-webhook-in-non-prod=true} 时允许 {@code http://} 与本地联调 Mock 地址。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-13
 */
public class MessageWebhookSecurityGuard {

    /**
     * 内置官方协同群机器人安全域名白名单
     */
    public static final Set<String> OFFICIAL_WEBHOOK_HOSTS = Set.of(
            "qyapi.weixin.qq.com",
            "oapi.dingtalk.com",
            "open.feishu.cn",
            "open.larksuite.com"
    );

    /**
     * DNS 主机名解析函数抽象（支持单元测试注入以零外网验证 DNS Rebinding 场景）。
     */
    @FunctionalInterface
    public interface HostAddressResolver {

        /**
         * 解析主机名对应的全部 IP 地址记录。
         *
         * @param host 目标主机名
         * @return 解析出的地址数组
         * @throws UnknownHostException 解析失败时抛出
         */
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    private final SolidExtMessageProperties properties;
    private final Environment environment;
    private final HostAddressResolver addressResolver;

    /**
     * 构造默认使用 JDK 原生 DNS 解析的 Webhook 安全守卫。
     *
     * @param properties  消息中心扩展配置属性
     * @param environment Spring 运行环境
     */
    public MessageWebhookSecurityGuard(SolidExtMessageProperties properties, Environment environment) {
        this(properties, environment, InetAddress::getAllByName);
    }

    /**
     * 构造可自定义 DNS 解析策略的 Webhook 安全守卫。
     *
     * @param properties      消息中心扩展配置属性
     * @param environment     Spring 运行环境
     * @param addressResolver DNS 地址解析实现
     */
    public MessageWebhookSecurityGuard(
            SolidExtMessageProperties properties,
            Environment environment,
            HostAddressResolver addressResolver
    ) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.environment = environment;
        this.addressResolver = Objects.requireNonNull(addressResolver, "addressResolver must not be null");
    }

    /**
     * 对群机器人 Webhook URL 执行严格协议、域名白名单与 SSRF 地址阻断校验。
     *
     * @param rawWebhookUrl 原始 Webhook URL
     * @return 去除首尾空白后的合法 URL
     */
    public String validateWebhookUrl(String rawWebhookUrl) {
        String webhookUrl = MessageContextSupport.trimToNull(rawWebhookUrl);
        if (webhookUrl == null) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_WEBHOOK_URL_BLOCKED, "群机器人 Webhook 地址不能为空");
        }
        URI uri;
        try {
            uri = new URI(webhookUrl);
        } catch (URISyntaxException ex) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_WEBHOOK_URL_BLOCKED, "Webhook URL 格式不合法");
        }

        if (StringUtils.hasText(uri.getUserInfo())) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_WEBHOOK_URL_BLOCKED, "Webhook URL 禁止包含用户凭据片段");
        }

        String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.ROOT) : "";
        String host = normalizeHost(uri.getHost());
        if (!StringUtils.hasText(host)) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_WEBHOOK_URL_BLOCKED, "Webhook URL 缺少合法主机名");
        }

        boolean production = isProductionProfile(environment);
        boolean privateBypassAllowed = !production && properties.isAllowPrivateWebhookInNonProd();

        if (!"https".equals(scheme)) {
            if (!("http".equals(scheme) && privateBypassAllowed)) {
                throw new BusinessException(
                        ExtMessageResultCode.MESSAGE_WEBHOOK_URL_BLOCKED,
                        "群机器人 Webhook 地址仅允许使用 HTTPS 协议"
                );
            }
        }

        if (properties.isWebhookHostWhitelistEnabled() && !privateBypassAllowed && !isAllowedHost(host)) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_WEBHOOK_URL_BLOCKED,
                    "Webhook 主机 [" + host + "] 未命中官方域名或企业私有化白名单"
            );
        }

        if (!privateBypassAllowed) {
            verifyPublicAddresses(host);
        }

        return webhookUrl;
    }

    /**
     * 判断当前环境是否激活了生产 Profile（{@code prod}/{@code production}/{@code prod-*}/{@code prod_*}）。
     *
     * @param env Spring 运行环境
     * @return true 若为生产 Profile
     */
    public static boolean isProductionProfile(Environment env) {
        if (env == null) {
            return false;
        }
        String[] activeProfiles = env.getActiveProfiles();
        if (activeProfiles == null || activeProfiles.length == 0) {
            return false;
        }
        for (String profile : activeProfiles) {
            if (profile != null) {
                String lower = profile.trim().toLowerCase(Locale.ROOT);
                if ("prod".equals(lower) || "production".equals(lower)
                        || lower.startsWith("prod-") || lower.startsWith("prod_")) {
                    return true;
                }
            }
        }
        return false;
    }

    private void verifyPublicAddresses(String host) {
        InetAddress[] addresses;
        try {
            addresses = addressResolver.resolve(host);
        } catch (UnknownHostException ex) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_WEBHOOK_URL_BLOCKED,
                    "Webhook 主机域名解析失败: " + host
            );
        }
        if (addresses == null || addresses.length == 0) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_WEBHOOK_URL_BLOCKED,
                    "Webhook 主机未解析到有效网络地址: " + host
            );
        }
        for (InetAddress address : addresses) {
            if (NetUtil.isInternalOrReservedAddress(address)) {
                throw new BusinessException(
                        ExtMessageResultCode.MESSAGE_WEBHOOK_URL_BLOCKED,
                        "禁止请求内网、回环或保留地址段 Webhook 目标"
                );
            }
        }
    }

    private boolean isAllowedHost(String normalizedHost) {
        if (OFFICIAL_WEBHOOK_HOSTS.contains(normalizedHost)) {
            return true;
        }
        Set<String> customAllowed = resolveConfiguredAllowedHosts();
        return customAllowed.contains(normalizedHost);
    }

    private Set<String> resolveConfiguredAllowedHosts() {
        List<String> configured = properties.getAllowedWebhookHosts();
        if (CollectionUtils.isEmpty(configured)) {
            return Collections.emptySet();
        }
        Set<String> result = new HashSet<>(configured.size());
        for (String item : configured) {
            String normalized = normalizeHost(item);
            if (normalized != null) {
                result.add(normalized);
            }
        }
        return result;
    }

    private static String normalizeHost(String rawHost) {
        String trimmed = MessageContextSupport.trimToNull(rawHost);
        if (trimmed == null) {
            return null;
        }
        if (trimmed.startsWith("[") && trimmed.endsWith("]") && trimmed.length() > 2) {
            trimmed = trimmed.substring(1, trimmed.length() - 1);
        }
        return trimmed.toLowerCase(Locale.ROOT);
    }
}
