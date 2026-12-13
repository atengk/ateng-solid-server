package io.github.atengk.solid.common.spi.message;

/**
 * 批次消息发送汇总状态枚举。
 *
 * @author Ateng
 * @since 2026-12-13
 */
public enum MessageSendStatus {

    /**
     * 批次内全部目标均发送成功
     */
    SUCCESS,

    /**
     * 批次内部分目标成功、部分失败
     */
    PARTIAL_SUCCESS,

    /**
     * 批次内全部目标发送失败
     */
    FAILED,

    /**
     * 扩展未启用、被物理裁剪或无有效目标时静默跳过
     */
    SKIPPED
}
