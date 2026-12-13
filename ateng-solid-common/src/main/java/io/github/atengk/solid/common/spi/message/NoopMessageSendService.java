package io.github.atengk.solid.common.spi.message;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * {@link MessageSendService} 的无害空操作兜底实现。
 * <p>
 * 当 {@code ateng-solid-ext-message} 扩展未启用或被脚手架物理裁剪时自动生效，
 * 保障上游业务模块触发发送时静默返回 {@link MessageSendStatus#SKIPPED} 且绝不抛异常。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-13
 */
public class NoopMessageSendService implements MessageSendService {

    @Override
    public MessageSendResult send(MessageSendCommand command) {
        return new MessageSendResult("", MessageSendStatus.SKIPPED, 0, 0, 0, List.of());
    }

    @Override
    public CompletableFuture<MessageSendResult> sendAsync(MessageSendCommand command) {
        return CompletableFuture.completedFuture(send(command));
    }

    @Override
    public void sendAfterCommit(MessageSendCommand command) {
        // 扩展未启用或裁剪态下静默跳过
    }
}
