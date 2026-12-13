package io.github.atengk.solid.common.spi.message;

import java.util.concurrent.CompletableFuture;

/**
 * 跨模块编程式外部消息触达门面 SPI（扩展关闭或被物理裁剪时自动装配 {@link NoopMessageSendService} 空实现）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
public interface MessageSendService {

    /**
     * 同步发送外部消息并逐目标记录发送台账。
     *
     * @param command 编程式发信指令
     * @return 批次汇总与单目标投递明细结果
     */
    MessageSendResult send(MessageSendCommand command);

    /**
     * 在受管异步线程池中派发消息（自动透传租户、用户与链路追踪上下文快照）。
     *
     * @param command 编程式发信指令
     * @return 包含批次发送结果的异步 {@link CompletableFuture}
     */
    CompletableFuture<MessageSendResult> sendAsync(MessageSendCommand command);

    /**
     * 若当前线程存在活跃 Spring 事务则挂接 {@code afterCommit} 异步触发发送，否则立即异步触发。
     *
     * @param command 编程式发信指令
     */
    void sendAfterCommit(MessageSendCommand command);
}
