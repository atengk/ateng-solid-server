package io.github.atengk.solid.common.spi.document;

/**
 * 关键字盖章命中策略（不实现 {@code IBaseEnum} 以避免暴露至内核枚举接口）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum DocumentSealMatchMode {

    /**
     * 仅在首个命中关键字位置盖章
     */
    FIRST,

    /**
     * 仅在末个命中关键字位置盖章
     */
    LAST,

    /**
     * 在全部命中关键字位置逐一盖章
     */
    ALL
}
