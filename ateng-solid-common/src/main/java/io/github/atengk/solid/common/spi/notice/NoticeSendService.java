package io.github.atengk.solid.common.spi.notice;

/**
 * 面向后端内部业务域的站内通知投递门面 SPI（默认生成站内信并协同 SSE 红点推送）。
 * <p>
 * 扩展 {@code ext-notice} 未启用或被裁剪时自动退化为 {@link NoopNoticeSendService}，保证零跨扩展编译耦合。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
public interface NoticeSendService {

    /**
     * 指示底层站内通知服务是否已真正装配启用（默认 {@code Noop} 退化实现返回 {@code false}）。
     *
     * @return {@code true} 表示站内通知中心可用
     */
    default boolean isAvailable() {
        return false;
    }

    /**
     * 按命令立即发送或定时发送内部通知（未指定 {@code noticeType} 时默认体裁为 {@code MESSAGE}）。
     *
     * @param command 内部发信命令参数
     * @return 生成的通知主键；未启用通知中心降级实现返回 {@code null}
     */
    Long sendNotice(NoticeSendCommand command);
}
