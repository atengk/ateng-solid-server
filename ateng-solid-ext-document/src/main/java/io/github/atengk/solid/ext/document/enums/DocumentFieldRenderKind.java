package io.github.atengk.solid.ext.document.enums;

/**
 * 文档模板变量渲染策略类型枚举（用于绑定 Word 动态策略与 AcroForm 字段语义，不实现 {@code IBaseEnum}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum DocumentFieldRenderKind {

    /**
     * 普通文本变量
     */
    TEXT,

    /**
     * 图片变量（必须通过受权 {@code sealId} 解析）
     */
    IMAGE,

    /**
     * 浮动视觉印章变量（绑定 {@code FloatingPictureRenderPolicy} 并通过 {@code sealId} 解析）
     */
    FLOATING_SEAL,

    /**
     * 表格行循环（绑定 {@code LoopRowTableRenderPolicy}）
     */
    LOOP_ROW,

    /**
     * 表格列循环（绑定 {@code LoopColumnTableRenderPolicy}）
     */
    LOOP_COLUMN,

    /**
     * 条件区块
     */
    CONDITION
}
