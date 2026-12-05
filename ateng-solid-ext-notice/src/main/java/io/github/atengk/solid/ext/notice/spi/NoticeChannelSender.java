package io.github.atengk.solid.ext.notice.spi;

/**
 * 通知发布事务提交后外部/实时通道触达 SPI（如 SSE 实时推送等，异常不回滚主库事务）。
 *
 * @author Ateng
 * @since 2026-12-05
 */
@FunctionalInterface
public interface NoticeChannelSender {

    /**
     * 在通知主记录与回执写入完成并提交事务后触发通道触达。
     *
     * @param context 通知派发上下文（严禁包含敏感内容或完整富文本正文）
     */
    void sendAfterCommit(NoticeDispatchContext context);
}
