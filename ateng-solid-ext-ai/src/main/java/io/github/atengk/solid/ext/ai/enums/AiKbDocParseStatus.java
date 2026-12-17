package io.github.atengk.solid.ext.ai.enums;

/**
 * 知识库文档异步摄取与解析租约状态枚举（纯内部枚举，严禁实现 {@code IBaseEnum}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum AiKbDocParseStatus {

    /**
     * 已接收并等待摄取线程调度
     */
    PENDING,

    /**
     * 已被摄取工作线程持有租约正在解析切片或计算向量
     */
    INDEXING,

    /**
     * 已完成切片入库并可参与检索
     */
    READY,

    /**
     * 摄取失败或 5 分钟租约超时未决（需人工确认重试，严禁自动无限重跑）
     */
    FAILED
}
