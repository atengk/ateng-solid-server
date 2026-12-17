package io.github.atengk.solid.ext.ai.enums;

/**
 * 知识库文本分段策略枚举（纯内部枚举，严禁实现 {@code IBaseEnum}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum AiKbSplitterType {

    /**
     * 递归字符与段落边界分段器
     */
    RECURSIVE,

    /**
     * Markdown 多级标题结构分段器
     */
    MARKDOWN_HEADER
}
