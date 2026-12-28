package io.github.atengk.solid.ext.member.storage.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.mybatisplus.handler.EncryptTypeHandler;
import io.github.atengk.solid.ext.member.api.result.ExtMemberResultCode;
import org.springframework.util.StringUtils;

import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 会员手机号归一化与确定性加密、终端密钥不可逆脱敏及微信逻辑应用键编解码工具。
 * <p>
 * MyBatis-Plus 默认条件构造器不触发字段 TypeHandler，所有 {@code eq(ExtMemberUser::getPhone, ...)}
 * 与 {@code set(ExtMemberUser::getPhone, ...)} 必须显式传入 {@link #encryptPhoneForQuery(String)} 返回值。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-24
 */
public final class MemberCryptoSupport {

    /**
     * 终端应用渠道类型常量：微信小程序
     */
    public static final String CHANNEL_WECHAT_MP = "WECHAT_MP";

    /**
     * 终端应用渠道类型常量：微信 App（开放平台移动应用）
     */
    public static final String CHANNEL_WECHAT_APP = "WECHAT_APP";

    /**
     * 终端应用渠道类型常量：Sign in with Apple
     */
    public static final String CHANNEL_APPLE = "APPLE";

    /**
     * 终端应用渠道类型常量：原生 App 零密钥逻辑外壳
     */
    public static final String CHANNEL_MOBILE_APP = "MOBILE_APP";

    /**
     * 全部受支持的终端应用渠道类型集合
     */
    public static final Set<String> SUPPORTED_CLIENT_CHANNELS = Set.of(
            CHANNEL_WECHAT_MP,
            CHANNEL_WECHAT_APP,
            CHANNEL_APPLE,
            CHANNEL_MOBILE_APP
    );

    /**
     * 经由 {@code ateng-boot-social} 动态配置驱动的社交渠道类型集合
     */
    public static final Set<String> SOCIAL_CLIENT_CHANNELS = Set.of(
            CHANNEL_WECHAT_APP,
            CHANNEL_APPLE
    );

    /**
     * 独立终端模式标识
     */
    public static final String CLIENT_MODE_STANDALONE = "STANDALONE";

    /**
     * 平台聚合共享模式标识
     */
    public static final String CLIENT_MODE_PLATFORM_AGGREGATED = "PLATFORM_AGGREGATED";

    private static final String LOGICAL_KEY_PREFIX = "extmember_t";
    private static final String SOCIAL_LOGICAL_KEY_PREFIX = "extmember_social_t";
    private static final String APPLE_PRIVATE_KEY_MASKED = "P8****已配置";
    private static final Pattern PHONE_PATTERN = Pattern.compile("^1[3-9]\\d{9}$");

    private MemberCryptoSupport() {
    }

    /**
     * 去除首尾空白并校验中国大陆 11 位手机号格式；合法返回归一化明文，非法抛出 {@code 127004}。
     *
     * @param rawPhone 原始手机号文本
     * @return 归一化后的 11 位手机号
     */
    public static String requireValidPhone(String rawPhone) {
        if (!StringUtils.hasText(rawPhone)) {
            throw new BusinessException(ExtMemberResultCode.PHONE_INVALID);
        }
        String normalized = rawPhone.trim();
        if (!PHONE_PATTERN.matcher(normalized).matches()) {
            throw new BusinessException(ExtMemberResultCode.PHONE_INVALID);
        }
        return normalized;
    }

    /**
     * 空白归一化手机号（纯空白转 {@code null}，避免空串撞唯一键）。
     *
     * @param rawPhone 原始手机号
     * @return 归一化手机号或 {@code null}
     */
    public static String normalizePhoneOrNull(String rawPhone) {
        if (!StringUtils.hasText(rawPhone)) {
            return null;
        }
        String trimmed = rawPhone.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * 生成用于确定性加密列等值查询与 {@code LambdaUpdateWrapper#set} 的密文。
     *
     * @param rawPhone 原始或归一化手机号
     * @return 确定性密文；输入为空或空白时返回 {@code null}
     */
    public static String encryptPhoneForQuery(String rawPhone) {
        String normalized = normalizePhoneOrNull(rawPhone);
        return normalized == null ? null : EncryptTypeHandler.encryptDeterministic(normalized);
    }

    /**
     * 对敏感密钥生成不可逆掩码快照（长度大于等于 8 保留前 4 后 4，否则统一返回 {@code ****}）。
     *
     * @param secret 原始密钥
     * @return 不可逆脱敏快照
     */
    public static String maskSecret(String secret) {
        if (!StringUtils.hasText(secret)) {
            return null;
        }
        String trimmed = secret.trim();
        if (trimmed.length() < 8) {
            return "****";
        }
        return trimmed.substring(0, 4) + "****" + trimmed.substring(trimmed.length() - 4);
    }

    /**
     * 对 Apple {@code .p8} 私钥生成不可逆掩码摘要（非空固定返回 {@code P8****已配置}，防止泄漏任意私钥片段）。
     *
     * @param privateKeyPem 私钥 PEM 文本
     * @return 不可逆摘要或 {@code null}
     */
    public static String maskApplePrivateKey(String privateKeyPem) {
        return StringUtils.hasText(privateKeyPem) ? APPLE_PRIVATE_KEY_MASKED : null;
    }

    /**
     * 对手机号进行展示级脱敏（如 {@code 138****1234}）。
     *
     * @param phone 原始明文手机号
     * @return 脱敏文本；空值返回 {@code null}
     */
    public static String maskPhone(String phone) {
        String normalized = normalizePhoneOrNull(phone);
        if (normalized == null) {
            return null;
        }
        if (normalized.length() < 7) {
            return "****";
        }
        return normalized.substring(0, 3) + "****" + normalized.substring(normalized.length() - 4);
    }

    /**
     * 构造底座 {@code WechatMpTemplate} 使用的租户隔离逻辑应用键：{@code extmember_t{tenantId}_{appId}}。
     * <p>
     * 底座 {@code WechatMpAppConfig} 禁止 {@code appKey} 含空白、控制字符或冒号 {@code ':'}，
     * 故采用下划线分隔；{@code tenantId} 为纯非负数字，解析时取首个下划线即可无歧义还原。
     * </p>
     *
     * @param tenantId 所属租户主键
     * @param appId    微信小程序 AppID
     * @return 逻辑应用键
     */
    public static String buildLogicalAppKey(Long tenantId, String appId) {
        if (tenantId == null || tenantId < 0) {
            throw new IllegalArgumentException("tenantId 必须为非负整数");
        }
        if (!StringUtils.hasText(appId)) {
            throw new IllegalArgumentException("appId 不能为空");
        }
        String trimmedAppId = appId.trim();
        for (int i = 0; i < trimmedAppId.length(); i++) {
            char ch = trimmedAppId.charAt(i);
            if (Character.isWhitespace(ch) || Character.isISOControl(ch) || ch == ':') {
                throw new IllegalArgumentException("appId 禁止包含空白、控制字符或冒号 ':'");
            }
        }
        return LOGICAL_KEY_PREFIX + tenantId + "_" + trimmedAppId;
    }

    /**
     * 解析逻辑应用键 {@code extmember_t{tenantId}_{appId}}。
     *
     * @param logicalKey 待解析键
     * @return 解析结果；格式不合法时返回 {@link Optional#empty()}
     */
    public static Optional<ParsedAppKey> parseLogicalAppKey(String logicalKey) {
        if (!StringUtils.hasText(logicalKey)) {
            return Optional.empty();
        }
        String trimmed = logicalKey.trim();
        if (!trimmed.startsWith(LOGICAL_KEY_PREFIX)) {
            return Optional.empty();
        }
        String remainder = trimmed.substring(LOGICAL_KEY_PREFIX.length());
        int sepIdx = remainder.indexOf('_');
        if (sepIdx <= 0 || sepIdx >= remainder.length() - 1) {
            return Optional.empty();
        }
        String tenantPart = remainder.substring(0, sepIdx);
        String appIdPart = remainder.substring(sepIdx + 1).trim();
        if (!StringUtils.hasText(appIdPart)) {
            return Optional.empty();
        }
        try {
            long tenantId = Long.parseLong(tenantPart);
            if (tenantId < 0) {
                return Optional.empty();
            }
            return Optional.of(new ParsedAppKey(tenantId, appIdPart));
        } catch (NumberFormatException ex) {
            return Optional.empty();
        }
    }

    /**
     * 构造底座 {@code ateng-boot-social} 链式供给器使用的隔离逻辑应用键：
     * {@code extmember_social_t{tenantId}_{channelType}_{appId}}。
     *
     * @param tenantId    归属租户主键
     * @param channelType 社交渠道类型（仅支持 {@code WECHAT_APP} / {@code APPLE}）
     * @param appId       外部客户端 AppID / Services ID
     * @return 隔离逻辑应用键
     */
    public static String buildSocialLogicalAppKey(Long tenantId, String channelType, String appId) {
        if (tenantId == null || tenantId < 0) {
            throw new IllegalArgumentException("tenantId 必须为非负整数");
        }
        if (!StringUtils.hasText(channelType)) {
            throw new IllegalArgumentException("channelType 不能为空");
        }
        String normalizedChannel = channelType.trim().toUpperCase(java.util.Locale.ROOT);
        if (!SOCIAL_CLIENT_CHANNELS.contains(normalizedChannel)) {
            throw new IllegalArgumentException("社交逻辑应用键仅支持 WECHAT_APP 或 APPLE 渠道");
        }
        String trimmedAppId = requireSafeAppId(appId);
        return SOCIAL_LOGICAL_KEY_PREFIX + tenantId + "_" + normalizedChannel + "_" + trimmedAppId;
    }

    /**
     * 解析社交隔离逻辑应用键 {@code extmember_social_t{tenantId}_{channelType}_{appId}}。
     * <p>
     * 因 {@code WECHAT_APP} 本身含下划线，解析 {@code tenantId} 后显式按已知渠道前缀匹配，
     * 以无歧义支持 {@code appId} 内含下划线或点号（如 Bundle ID）。
     * </p>
     *
     * @param logicalKey 待解析键
     * @return 解析结果；未命中前缀或格式非法时返回 {@link Optional#empty()}
     */
    public static Optional<ParsedSocialAppKey> parseSocialLogicalAppKey(String logicalKey) {
        if (!StringUtils.hasText(logicalKey)) {
            return Optional.empty();
        }
        String trimmed = logicalKey.trim();
        if (!trimmed.startsWith(SOCIAL_LOGICAL_KEY_PREFIX)) {
            return Optional.empty();
        }
        String remainder = trimmed.substring(SOCIAL_LOGICAL_KEY_PREFIX.length());
        int tenantSepIdx = remainder.indexOf('_');
        if (tenantSepIdx <= 0 || tenantSepIdx >= remainder.length() - 1) {
            return Optional.empty();
        }
        long tenantId;
        try {
            tenantId = Long.parseLong(remainder.substring(0, tenantSepIdx));
            if (tenantId < 0) {
                return Optional.empty();
            }
        } catch (NumberFormatException ex) {
            return Optional.empty();
        }
        String afterTenant = remainder.substring(tenantSepIdx + 1);
        for (String channel : SOCIAL_CLIENT_CHANNELS) {
            String channelPrefix = channel + "_";
            if (afterTenant.startsWith(channelPrefix)) {
                String appIdPart = afterTenant.substring(channelPrefix.length()).trim();
                if (StringUtils.hasText(appIdPart)) {
                    return Optional.of(new ParsedSocialAppKey(tenantId, channel, appIdPart));
                }
                return Optional.empty();
            }
        }
        return Optional.empty();
    }

    private static String requireSafeAppId(String appId) {
        if (!StringUtils.hasText(appId)) {
            throw new IllegalArgumentException("appId 不能为空");
        }
        String trimmedAppId = appId.trim();
        for (int i = 0; i < trimmedAppId.length(); i++) {
            char ch = trimmedAppId.charAt(i);
            if (Character.isWhitespace(ch) || Character.isISOControl(ch) || ch == ':') {
                throw new IllegalArgumentException("appId 禁止包含空白、控制字符或冒号 ':'");
            }
        }
        return trimmedAppId;
    }

    /**
     * 解析后的逻辑应用键载体。
     *
     * @param tenantId 归属租户主键
     * @param appId    外部客户端 AppID
     */
    public record ParsedAppKey(Long tenantId, String appId) {
    }

    /**
     * 解析后的社交逻辑应用键载体。
     *
     * @param tenantId    归属租户主键
     * @param channelType 社交渠道类型（{@code WECHAT_APP} / {@code APPLE}）
     * @param appId       外部客户端 AppID / Services ID
     */
    public record ParsedSocialAppKey(Long tenantId, String channelType, String appId) {
    }
}
