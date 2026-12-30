package io.github.atengk.solid.ext.file.enums;

import java.util.Locale;

/**
 * 附件业务空间域常量（区分后台台账与员工个人快传空间，不实现 {@code IBaseEnum} 以避免污染核心静态枚举端点）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
public final class ExtFileBizScope {

    /**
     * 后台不可变附件台账域（默认域）
     */
    public static final String LEDGER = "LEDGER";

    /**
     * 员工个人快传与截屏空间域
     */
    public static final String PERSONAL_DROP = "PERSONAL_DROP";

    private ExtFileBizScope() {
    }

    /**
     * 规范化可选空间域参数（空值返回 {@code null}，非空仅接受 {@code LEDGER} 或 {@code PERSONAL_DROP}）。
     *
     * @param rawScope 原始空间域字符串
     * @return 规范化大写空间域或 {@code null}
     * @throws IllegalArgumentException 非法枚举值时抛出
     */
    public static String normalizeNullable(String rawScope) {
        if (rawScope == null || rawScope.isBlank()) {
            return null;
        }
        String upper = rawScope.trim().toUpperCase(Locale.ROOT);
        if (LEDGER.equals(upper) || PERSONAL_DROP.equals(upper)) {
            return upper;
        }
        throw new IllegalArgumentException("不支持的业务空间域: " + rawScope);
    }

    /**
     * 规范化落库空间域，空白回退默认台账域 {@link #LEDGER}。
     *
     * @param rawScope 原始空间域字符串
     * @return 规范化空间域
     */
    public static String normalizeOrDefault(String rawScope) {
        String normalized = normalizeNullable(rawScope);
        return normalized != null ? normalized : LEDGER;
    }
}
