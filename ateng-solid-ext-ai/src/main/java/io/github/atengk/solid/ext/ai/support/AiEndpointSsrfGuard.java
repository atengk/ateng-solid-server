package io.github.atengk.solid.ext.ai.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.util.NetUtil;
import io.github.atengk.solid.ext.ai.enums.ExtAiResultCode;
import io.github.atengk.solid.ext.ai.properties.SolidExtAiProperties;
import org.springframework.core.env.Environment;
import org.springframework.util.StringUtils;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * AI 模型端点 SSRF 安全双检守卫（保存期与运行期统一拦截私网/回环/云元数据与未授权内网地址）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class AiEndpointSsrfGuard {

    private static final Set<String> METADATA_HOST_BLACKLIST = Set.of(
            "169.254.169.254",
            "169.254.170.2",
            "100.100.100.200",
            "fd00:ec2::254",
            "[fd00:ec2::254]",
            "metadata.google.internal",
            "metadata.goog",
            "metadata"
    );

    private static final String LINK_LOCAL_IPV4_CIDR = "169.254.0.0/16";

    private final SolidExtAiProperties properties;
    private final Environment environment;
    private final DnsResolver dnsResolver;

    /**
     * 使用默认 JVM DNS 解析器构造 SSRF 守卫。
     *
     * @param properties  AI 扩展配置属性
     * @param environment Spring 运行环境
     */
    public AiEndpointSsrfGuard(SolidExtAiProperties properties, Environment environment) {
        this(properties, environment, InetAddress::getAllByName);
    }

    /**
     * 使用自定义 DNS 解析器构造 SSRF 守卫（供单元测试确定性覆盖 DNS 解析场景）。
     *
     * @param properties  AI 扩展配置属性
     * @param environment Spring 运行环境
     * @param dnsResolver DNS 解析函数
     */
    public AiEndpointSsrfGuard(
            SolidExtAiProperties properties,
            Environment environment,
            DnsResolver dnsResolver
    ) {
        this.properties = properties;
        this.environment = environment;
        this.dnsResolver = dnsResolver != null ? dnsResolver : InetAddress::getAllByName;
    }

    /**
     * 判断给定主机或 CIDR 白名单规则是否命中或覆盖云元数据黑名单地址。
     *
     * @param rawHostOrCidr 主机名、IP 或 CIDR
     * @return 若命中黑名单或覆盖元数据地址返回 {@code true}
     */
    public static boolean isCloudMetadataHostOrCidr(String rawHostOrCidr) {
        if (!StringUtils.hasText(rawHostOrCidr)) {
            return false;
        }
        String normalized = stripIpv6Brackets(rawHostOrCidr.trim().toLowerCase(Locale.ROOT));
        if (METADATA_HOST_BLACKLIST.contains(normalized)
                || LINK_LOCAL_IPV4_CIDR.equals(normalized)
                || normalized.startsWith("169.254.")) {
            return true;
        }
        if (normalized.contains("/")) {
            return NetUtil.matchCidr("169.254.169.254", normalized)
                    || NetUtil.matchCidr("100.100.100.200", normalized);
        }
        return false;
    }

    /**
     * 校验模型 API 基址是否满足当前环境的 SSRF 安全防线，通过后返回归一化 URL（去除末尾冗余斜杠）。
     *
     * @param rawUrl 原始模型基址 URL
     * @return 校验通过且规范化后的基址 URL
     */
    public String validateAndNormalizeBaseUrl(String rawUrl) {
        List<String> allowlist = properties != null ? properties.getAllowedInternalHosts() : List.of();
        return validateAndNormalizeBaseUrl(rawUrl, allowlist);
    }

    /**
     * 使用显式白名单列表校验模型 API 基址是否满足 SSRF 安全防线。
     *
     * @param rawUrl    原始模型基址 URL
     * @param allowlist 允许放行的内网主机/IP/CIDR 列表
     * @return 校验通过且规范化后的基址 URL
     */
    public String validateAndNormalizeBaseUrl(String rawUrl, List<String> allowlist) {
        String trimmed = AiContextSupport.trimToNull(rawUrl);
        if (trimmed == null) {
            throw new BusinessException(ExtAiResultCode.AI_MODEL_SSRF_BLOCKED, "模型服务地址不能为空");
        }
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ExtAiResultCode.AI_MODEL_SSRF_BLOCKED, "模型服务地址不是合法 URI", ex);
        }

        String scheme = uri.getScheme();
        String rawHost = uri.getHost();
        if ((!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))
                || !StringUtils.hasText(rawHost)) {
            throw new BusinessException(
                    ExtAiResultCode.AI_MODEL_SSRF_BLOCKED,
                    "模型服务地址仅允许合法 http 或 https 协议且必须包含主机名"
            );
        }
        if (StringUtils.hasText(uri.getRawUserInfo())
                || (uri.getRawAuthority() != null && uri.getRawAuthority().contains("@"))) {
            throw new BusinessException(
                    ExtAiResultCode.AI_MODEL_SSRF_BLOCKED,
                    "模型服务地址严禁包含用户名或口令凭据"
            );
        }
        if (uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new BusinessException(
                    ExtAiResultCode.AI_MODEL_SSRF_BLOCKED,
                    "模型服务地址严禁包含查询参数(?)或锚点(#)"
            );
        }

        String normalizedHost = stripIpv6Brackets(rawHost.trim().toLowerCase(Locale.ROOT));
        if (isCloudMetadataHostOrCidr(normalizedHost)) {
            throw new BusinessException(
                    ExtAiResultCode.AI_MODEL_SSRF_BLOCKED,
                    "严禁访问云厂商元数据敏感地址: " + normalizedHost
            );
        }

        // 生产环境对外网推理地址强制 https，仅命中运维内网白名单放行内网网关 http
        boolean hostWhitelisted = matchesAllowlistHost(normalizedHost, allowlist);
        if (AiContextSupport.isProductionProfile(environment)
                && "http".equalsIgnoreCase(scheme)
                && !hostWhitelisted) {
            throw new BusinessException(
                    ExtAiResultCode.AI_MODEL_SSRF_BLOCKED,
                    "生产环境未列入内网白名单的模型服务地址必须使用 https 协议"
            );
        }

        // 1. 解析全部 DNS A / AAAA 记录并逐条检验内网/保留段与云元数据黑名单
        InetAddress[] resolvedAddresses;
        try {
            resolvedAddresses = dnsResolver.resolveAll(normalizedHost);
        } catch (UnknownHostException ex) {
            throw new BusinessException(
                    ExtAiResultCode.AI_MODEL_SSRF_BLOCKED,
                    "模型服务域名无法解析，拒绝请求: " + normalizedHost,
                    ex
            );
        }
        if (resolvedAddresses == null || resolvedAddresses.length == 0) {
            throw new BusinessException(ExtAiResultCode.AI_MODEL_SSRF_BLOCKED, "模型服务域名未解析到有效网络地址");
        }

        for (InetAddress address : resolvedAddresses) {
            if (address == null) {
                continue;
            }
            String hostAddress = stripIpv6Brackets(address.getHostAddress().toLowerCase(Locale.ROOT));
            if (isCloudMetadataHostOrCidr(hostAddress) || address.isLinkLocalAddress()) {
                throw new BusinessException(
                        ExtAiResultCode.AI_MODEL_SSRF_BLOCKED,
                        "目标地址解析命中云元数据或链路本地保留地址: " + hostAddress
                );
            }
            boolean internalOrReserved = NetUtil.isInternalOrReservedAddress(address)
                    || address.isAnyLocalAddress()
                    || address.isLoopbackAddress()
                    || address.isSiteLocalAddress()
                    || address.isMulticastAddress()
                    || !NetUtil.isPublicAddress(address);
            if (internalOrReserved && !isPermittedInternal(normalizedHost, hostAddress, allowlist)) {
                throw new BusinessException(
                        ExtAiResultCode.AI_MODEL_SSRF_BLOCKED,
                        "模型服务地址命中私网或保留网段且未列入运维内网白名单: " + normalizedHost
                );
            }
        }

        // 去除末尾多余斜杠并保持合法端口与路径前缀
        String result = uri.toString();
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }

    private static boolean isPermittedInternal(String normalizedHost, String ipAddress, List<String> allowlist) {
        if (allowlist == null || allowlist.isEmpty()) {
            return false;
        }
        for (String rawEntry : allowlist) {
            String entry = sanitizeValidAllowlistEntry(rawEntry);
            if (entry == null) {
                continue;
            }
            if (entry.contains("/")) {
                if (NetUtil.matchCidr(ipAddress, entry)) {
                    return true;
                }
            } else if (entry.equalsIgnoreCase(normalizedHost) || entry.equalsIgnoreCase(ipAddress)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesAllowlistHost(String normalizedHost, List<String> allowlist) {
        if (allowlist == null || allowlist.isEmpty()) {
            return false;
        }
        for (String rawEntry : allowlist) {
            String entry = sanitizeValidAllowlistEntry(rawEntry);
            if (entry == null) {
                continue;
            }
            if (entry.equalsIgnoreCase(normalizedHost)) {
                return true;
            }
            if (entry.contains("/") && isIpv4Literal(normalizedHost) && NetUtil.matchCidr(normalizedHost, entry)) {
                return true;
            }
        }
        return false;
    }

    private static String sanitizeValidAllowlistEntry(String rawEntry) {
        String trimmed = AiContextSupport.trimToNull(rawEntry);
        if (trimmed == null) {
            return null;
        }
        String lower = stripIpv6Brackets(trimmed.toLowerCase(Locale.ROOT));
        if (lower.contains("*") || "0.0.0.0/0".equals(lower) || "::/0".equals(lower)
                || isCloudMetadataHostOrCidr(lower)) {
            return null;
        }
        return lower;
    }

    private static String stripIpv6Brackets(String host) {
        if (host.startsWith("[") && host.endsWith("]") && host.length() > 2) {
            return host.substring(1, host.length() - 1);
        }
        return host;
    }

    private static boolean isIpv4Literal(String host) {
        return host.matches("^\\d{1,3}(\\.\\d{1,3}){3}$");
    }

    /**
     * DNS 地址解析抽象接口（便于生产执行真实解析并在单测注入离线解析桩）。
     */
    @FunctionalInterface
    public interface DnsResolver {

        /**
         * 解析给定主机名对应的全部网络地址。
         *
         * @param host 主机名或 IP
         * @return 解析结果数组
         * @throws UnknownHostException 域名不存在或解析失败
         */
        InetAddress[] resolveAll(String host) throws UnknownHostException;
    }
}
