package io.github.atengk.solid.ext.open.platform.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.util.CidrMatcher;
import io.github.atengk.boot.web.util.IpUtil;
import io.github.atengk.solid.ext.open.platform.enums.ExtOpenPlatformResultCode;
import org.springframework.util.StringUtils;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 开放平台凭据签发、密钥脱敏、轮换宽限期校验与 IP/CIDR 白名单校验辅助工具（零 Servlet 依赖）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
public final class OpenPlatformSecretSupport {

    /**
     * 入站应用公钥前缀
     */
    public static final String APP_KEY_PREFIX = "ak_";

    /**
     * 入站应用签名密钥前缀
     */
    public static final String APP_SECRET_PREFIX = "sk_";

    /**
     * 默认验签算法
     */
    public static final String SIGN_ALGORITHM_HMAC_SHA256 = "HMAC_SHA256";

    private static final String BASE62_ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";
    private static final int APP_KEY_RANDOM_LEN = 24;
    private static final int APP_SECRET_RANDOM_BYTES = 32;
    private static final Set<Integer> ALLOWED_GRACE_PERIOD_HOURS = Set.of(0, 1, 6, 24, 72);
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private OpenPlatformSecretSupport() {
    }

    /**
     * 生成高熵开放应用公钥标识（{@code ak_} + 24 位 Base62）。
     *
     * @return 新生成的 {@code AppKey}
     */
    public static String generateAppKey() {
        StringBuilder sb = new StringBuilder(APP_KEY_PREFIX.length() + APP_KEY_RANDOM_LEN);
        sb.append(APP_KEY_PREFIX);
        for (int i = 0; i < APP_KEY_RANDOM_LEN; i++) {
            sb.append(BASE62_ALPHABET.charAt(SECURE_RANDOM.nextInt(BASE62_ALPHABET.length())));
        }
        return sb.toString();
    }

    /**
     * 生成高熵入站签名密钥（{@code sk_} + 32 字节安全随机 Base64Url）。
     *
     * @return 新生成的 {@code AppSecret}
     */
    public static String generateAppSecret() {
        byte[] bytes = new byte[APP_SECRET_RANDOM_BYTES];
        SECURE_RANDOM.nextBytes(bytes);
        return APP_SECRET_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /**
     * 生成永久不可逆的密钥脱敏摘要（如 {@code sk_****abcd}），确保管理台永不回显真实密钥。
     *
     * @param secret 原始密钥（可空）
     * @return 脱敏摘要；空值返回空串
     */
    public static String maskSecret(String secret) {
        if (!StringUtils.hasText(secret)) {
            return "";
        }
        String trimmed = secret.trim();
        int prefixEnd = trimmed.indexOf('_') >= 0 ? trimmed.indexOf('_') + 1 : Math.min(3, trimmed.length());
        String prefix = trimmed.substring(0, prefixEnd);
        String tail = trimmed.length() > prefixEnd + 4
                ? trimmed.substring(trimmed.length() - 4)
                : "";
        return prefix + "****" + tail;
    }

    /**
     * 校验并解析密钥轮换宽限期小时数，允许值固定为 {@code 0 / 1 / 6 / 24 / 72}。
     *
     * @param requestedHours 前端请求传入宽限小时数（可空，空时取默认值）
     * @param defaultHours   全局配置默认宽限小时数
     * @return 合法宽限小时数
     */
    public static int resolveGracePeriodHours(Integer requestedHours, int defaultHours) {
        int candidate = requestedHours != null ? requestedHours : defaultHours;
        if (!ALLOWED_GRACE_PERIOD_HOURS.contains(candidate)) {
            throw new BusinessException(
                    ExtOpenPlatformResultCode.OPEN_CONFIG_PARAM_INVALID,
                    "密钥轮换宽限期仅支持 0、1、6、24 或 72 小时"
            );
        }
        return candidate;
    }

    /**
     * 校验并规范化逗号/换行分隔的 IP 或 CIDR 白名单文本；空白输入返回 {@code null}（表示不限制来源 IP）。
     *
     * @param rawWhitelist 原始白名单文本（可空）
     * @return 规范化后的逗号分隔白名单或 {@code null}
     */
    public static String validateAndNormalizeIpWhitelist(String rawWhitelist) {
        List<String> entries = parseIpWhitelistEntries(rawWhitelist);
        if (entries.isEmpty()) {
            return null;
        }
        for (String entry : entries) {
            if (!isValidIpOrCidr(entry)) {
                throw new BusinessException(
                        ExtOpenPlatformResultCode.OPEN_CONFIG_PARAM_INVALID,
                        "IP 白名单包含非法 IP 或 CIDR 网段: " + entry
                );
            }
        }
        String normalized = String.join(",", entries);
        if (normalized.length() > 2000) {
            throw new BusinessException(
                    ExtOpenPlatformResultCode.OPEN_CONFIG_PARAM_INVALID,
                    "IP 白名单总长度不能超过 2000 个字符"
            );
        }
        return normalized;
    }

    /**
     * 判断请求来源 IP 是否命中应用的 IP/CIDR 白名单；白名单为空时默认放行。
     *
     * @param clientIp    请求来源 IP
     * @param ipWhitelist 数据库存储的白名单串（可空）
     * @return 允许访问返回 {@code true}
     */
    public static boolean matchesIpWhitelist(String clientIp, String ipWhitelist) {
        List<String> entries = parseIpWhitelistEntries(ipWhitelist);
        if (entries.isEmpty()) {
            return true;
        }
        if (!StringUtils.hasText(clientIp)) {
            return false;
        }
        return CidrMatcher.matchesAny(clientIp.trim(), entries);
    }

    private static List<String> parseIpWhitelistEntries(String rawWhitelist) {
        if (!StringUtils.hasText(rawWhitelist)) {
            return List.of();
        }
        String[] tokens = rawWhitelist.split("[,;\\r\\n\\s]+");
        Set<String> deduplicated = new LinkedHashSet<>(tokens.length);
        for (String token : tokens) {
            if (StringUtils.hasText(token)) {
                deduplicated.add(token.trim());
            }
        }
        return new ArrayList<>(deduplicated);
    }

    private static boolean isValidIpOrCidr(String entry) {
        if (!StringUtils.hasText(entry)) {
            return false;
        }
        int slashIdx = entry.indexOf('/');
        if (slashIdx < 0) {
            return IpUtil.isValidIp(entry);
        }
        if (entry.indexOf('/', slashIdx + 1) >= 0) {
            return false;
        }
        String ipPart = entry.substring(0, slashIdx).trim();
        String prefixPart = entry.substring(slashIdx + 1).trim();
        if (!IpUtil.isValidIp(ipPart) || !StringUtils.hasText(prefixPart)) {
            return false;
        }
        try {
            int prefixLen = Integer.parseInt(prefixPart);
            InetAddress address = InetAddress.getByName(ipPart);
            int maxPrefix = address instanceof Inet6Address ? 128 : 32;
            return prefixLen >= 0 && prefixLen <= maxPrefix;
        } catch (Exception ex) {
            return false;
        }
    }
}
