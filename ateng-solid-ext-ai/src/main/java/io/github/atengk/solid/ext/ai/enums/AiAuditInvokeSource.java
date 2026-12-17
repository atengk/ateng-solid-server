package io.github.atengk.solid.ext.ai.enums;

/**
 * AI 调用审计来源内部枚举。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum AiAuditInvokeSource {

    /**
     * 智能对话工作台命名 SSE 流式调用
     */
    CHAT_STREAM,

    /**
     * 核心域或行业扩展通过 {@code SolidAiService} 发起的同步对话调用
     */
    SPI_CHAT,

    /**
     * 核心域或行业扩展通过 {@code SolidAiService} 发起的知识库融合检索调用
     */
    SPI_SEARCH,

    /**
     * 已落库 AI 模型最小受限连通性探活
     */
    MODEL_TEST,

    /**
     * 知识库文档解析切片及向量化摄取
     */
    KB_INGEST
}
