package io.github.atengk.solid.ext.portal.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.mybatisplus.handler.EncryptTypeHandler;
import io.github.atengk.solid.ext.portal.enums.ExtPortalResultCode;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 门户留资联系方式归一化、格式校验、确定性加密检索辅助与防轰炸摘要工具（零 Servlet 依赖）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
public final class PortalLeadCryptoHelper {

    /**
     * 兼容中国大陆 11 位手机、带区号固话及国际 E.164 常见联系电话格式（7~20 位有效字符）
     */
    private static final Pattern PHONE_PATTERN = Pattern.compile("^\\+?[0-9][0-9\\-]{5,18}[0-9]$");

    /**
     * 标准电子邮箱校验正则
     */
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,24}$");

    private PortalLeadCryptoHelper() {
    }

    /**
     * 归一化并校验可选联系电话（空串归 {@code null}，非空校验合法格式，否则抛 {@code 131014}）。
     *
     * @param rawPhone 原始联系电话
     * @return 归一化联系电话或 {@code null}
     */
    public static String normalizeAndValidatePhone(String rawPhone) {
        if (!StringUtils.hasText(rawPhone)) {
            return null;
        }
        String compact = rawPhone.trim().replaceAll("\\s+", "");
        if (!PHONE_PATTERN.matcher(compact).matches()) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_LEAD_CONTACT_REQUIRED, "联系电话格式不合法");
        }
        return compact;
    }

    /**
     * 归一化并校验可选企业邮箱（空串归 {@code null}，非空转小写并校验格式，否则抛 {@code 131014}）。
     *
     * @param rawEmail 原始邮箱地址
     * @return 归一化小写邮箱或 {@code null}
     */
    public static String normalizeAndValidateEmail(String rawEmail) {
        if (!StringUtils.hasText(rawEmail)) {
            return null;
        }
        String normalized = rawEmail.trim().toLowerCase(Locale.ROOT);
        if (normalized.length() > 128 || !EMAIL_PATTERN.matcher(normalized).matches()) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_LEAD_CONTACT_REQUIRED, "企业邮箱格式不合法");
        }
        return normalized;
    }

    /**
     * 构造用于确定性加密列等值查询的密文（MyBatis-Plus {@code LambdaQueryWrapper.eq} 需显式传密文）。
     *
     * @param rawContact 明文手机号或邮箱
     * @param lowercase  是否先转小写（邮箱为 {@code true}）
     * @return 确定性密文，空值返回 {@code null}
     */
    public static String encryptContactForExactQuery(String rawContact, boolean lowercase) {
        if (!StringUtils.hasText(rawContact)) {
            return null;
        }
        String trimmed = rawContact.trim();
        String normalized = lowercase ? trimmed.toLowerCase(Locale.ROOT) : trimmed.replaceAll("\\s+", "");
        return EncryptTypeHandler.encryptDeterministic(normalized);
    }

    /**
     * 计算单联系方式的 SHA-256 摘要（带类型前缀隔离，用于同目标小时级防轰炸频控）。
     *
     * @param kind            类型标识（{@code phone} / {@code email}）
     * @param normalizedValue 归一化后的明文联系方式
     * @return 64 位小写十六进制 SHA-256 摘要
     */
    public static String hashSingleContact(String kind, String normalizedValue) {
        return sha256Hex(kind + ":" + normalizedValue);
    }

    /**
     * 计算写入 {@code ext_portal_lead.contact_hash} 的主防轰炸摘要（优先手机，无手机取邮箱）。
     *
     * @param normalizedPhone 归一化手机号
     * @param normalizedEmail 归一化邮箱
     * @return 64 位小写十六进制 SHA-256 摘要
     */
    public static String computePrimaryContactHash(String normalizedPhone, String normalizedEmail) {
        if (StringUtils.hasText(normalizedPhone)) {
            return hashSingleContact("phone", normalizedPhone);
        }
        return hashSingleContact("email", normalizedEmail);
    }

    /**
     * 计算通用字符串的 SHA-256 十六进制摘要（用于 IP 隐私脱敏键等场景）。
     *
     * @param input 输入原文
     * @return 64 位小写十六进制摘要
     */
    public static String sha256Hex(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest((input != null ? input : "").getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("缺少 SHA-256 算法", ex);
        }
    }
}
