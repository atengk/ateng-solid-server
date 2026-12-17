package io.github.atengk.solid.ext.ai.enums;

/**
 * AI 知识库向量检索引擎模式枚举（纯内部枚举，严禁实现 {@code IBaseEnum}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum AiVectorStoreMode {

    /**
     * 持久化切片表 + 有界内存余弦/BM25 检索模式（默认零外部容器开箱即用）
     */
    DB,

    /**
     * Milvus 分布式多集合分区键向量模式
     */
    MILVUS
}
