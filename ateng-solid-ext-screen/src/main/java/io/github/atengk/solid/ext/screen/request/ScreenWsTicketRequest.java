package io.github.atengk.solid.ext.screen.request;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 管理端签发 WebSocket 一次性握手短票据请求模型。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
public class ScreenWsTicketRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 可选目标大屏主键
     */
    private Long screenId;

    /**
     * 运行态模式（{@code published} 或 {@code draft}，传入 {@code draft} 时强检 {@code ext:screen:design}）
     */
    private String mode = "published";
}
