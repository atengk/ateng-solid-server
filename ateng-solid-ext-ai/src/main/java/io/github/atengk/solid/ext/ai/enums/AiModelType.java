package io.github.atengk.solid.ext.ai.enums;

/**
 * AI 模型业务类型枚举（纯内部枚举，严禁实现 {@code IBaseEnum} 污染内核全局枚举字典）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum AiModelType {

    /**
     * 对话与生成模型
     */
    CHAT,

    /**
     * 文本向量嵌入模型
     */
    EMBEDDING,

    /**
     * 检索结果精排模型
     */
    RERANK
}
