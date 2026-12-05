package io.github.atengk.solid.ext.notice.service;

import io.github.atengk.solid.ext.notice.spi.NoticeSendCommand;

/**
 * 面向后端内部业务域的内聚发信服务契约（默认生成站内信并复用通知校验、落库、异步写回执与通道触达闭环）。
 *
 * @author Ateng
 * @since 2026-12-05
 */
public interface NoticeSendService {

    /**
     * 按命令立即发送或定时发送内部通知（默认体裁为 {@code MESSAGE}）。
     *
     * @param command 内部发信命令参数
     * @return 生成的通知主键
     */
    Long sendNotice(NoticeSendCommand command);
}
