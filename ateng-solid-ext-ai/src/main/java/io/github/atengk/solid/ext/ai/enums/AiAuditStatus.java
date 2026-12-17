package io.github.atengk.solid.ext.ai.enums;

/**
 * AI 调用永久脱敏审计执行结果状态内部枚举。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum AiAuditStatus {

    /**
     * 执行成功
     */
    SUCCESS,

    /**
     * 调用方主动取消流式生成
     */
    CANCELLED,

    /**
     * 客户端断线或 SSE 连接超时中止
     */
    CLIENT_ABORTED,

    /**
     * 执行异常或安全护栏拦截失败
     */
    ERROR
}
