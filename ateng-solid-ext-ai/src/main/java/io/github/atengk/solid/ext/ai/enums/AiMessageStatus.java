package io.github.atengk.solid.ext.ai.enums;

/**
 * 单线对话消息流转状态内部枚举。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum AiMessageStatus {

    /**
     * 流式生成中占位状态
     */
    STREAMING,

    /**
     * 正常生成完成
     */
    COMPLETED,

    /**
     * 用户主动取消或端断线中止（保留局部已生成内容）
     */
    CANCELLED,

    /**
     * 上游模型异常或拦截失败
     */
    FAILED
}
