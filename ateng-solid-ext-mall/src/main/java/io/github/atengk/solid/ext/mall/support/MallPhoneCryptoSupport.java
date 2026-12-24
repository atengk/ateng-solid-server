package io.github.atengk.solid.ext.mall.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.mybatisplus.handler.EncryptTypeHandler;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import org.springframework.util.StringUtils;

import java.util.regex.Pattern;

/**
 * 商城收货手机号校验与确定性加密查询辅助工具。
 * <p>
 * MyBatis-Plus 默认条件构造器不自动触发字段 {@code TypeHandler}，
 * 所有针对加密列 {@code receiver_phone} 的等值查询须显式传入 {@link #encryptPhoneForQuery(String)} 返回值。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-25
 */
public final class MallPhoneCryptoSupport {

    private static final Pattern PHONE_PATTERN = Pattern.compile("^1[3-9]\\d{9}$");

    private MallPhoneCryptoSupport() {
    }

    /**
     * 去除首尾空白并校验中国大陆 11 位手机号格式。
     *
     * @param rawPhone 原始手机号
     * @return 归一化后的 11 位手机号
     */
    public static String requireValidPhone(String rawPhone) {
        if (!StringUtils.hasText(rawPhone)) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "收货手机号不能为空");
        }
        String normalized = rawPhone.trim();
        if (!PHONE_PATTERN.matcher(normalized).matches()) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "收货手机号格式不正确");
        }
        return normalized;
    }

    /**
     * 生成用于确定性加密列等值查询的密文。
     *
     * @param rawPhone 原始或归一化手机号
     * @return 确定性密文；为空时返回 {@code null}
     */
    public static String encryptPhoneForQuery(String rawPhone) {
        if (!StringUtils.hasText(rawPhone)) {
            return null;
        }
        return EncryptTypeHandler.encryptDeterministic(rawPhone.trim());
    }
}
