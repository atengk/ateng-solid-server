package io.github.atengk.solid.ext.ai.enums;

/**
 * 知识库文档来源类型枚举（纯内部枚举，严禁实现 {@code IBaseEnum}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum AiKbDocSourceType {

    /**
     * 通过三模上传归档入库的文档文件
     */
    FILE,

    /**
     * 直接录入的纯文本 / Markdown 手工 FAQ 文档
     */
    MANUAL_TEXT
}
