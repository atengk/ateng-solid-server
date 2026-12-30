package io.github.atengk.solid.ext.file.enums;

/**
 * 受控外链分享状态常量（数据库持久化编码与对外语义编码映射）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
public final class ExtFileShareStatus {

    /**
     * 生效中（数据库编码）
     */
    public static final int CODE_ACTIVE = 0;

    /**
     * 已撤销（数据库编码）
     */
    public static final int CODE_REVOKED = 1;

    /**
     * 生效中语义名称
     */
    public static final String LABEL_ACTIVE = "ACTIVE";

    /**
     * 已撤销语义名称
     */
    public static final String LABEL_REVOKED = "REVOKED";

    private ExtFileShareStatus() {
    }

    /**
     * 将数据库状态码转换为对外语义名称。
     *
     * @param statusCode 数据库状态码
     * @return {@code ACTIVE} 或 {@code REVOKED}
     */
    public static String toLabel(Integer statusCode) {
        return Integer.valueOf(CODE_ACTIVE).equals(statusCode) ? LABEL_ACTIVE : LABEL_REVOKED;
    }
}
