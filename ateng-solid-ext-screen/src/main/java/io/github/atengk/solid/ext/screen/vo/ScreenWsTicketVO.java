package io.github.atengk.solid.ext.screen.vo;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 一次性 WebSocket 握手短票据签发响应视图。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ScreenWsTicketVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 15 秒一次性 {@code rtkt_} 握手短票据
     */
    private String ticket;

    /**
     * 目标 WebSocket 握手路径
     */
    private String wsPath;

    /**
     * 绑定目标逻辑端点标识
     */
    private String endpointId;

    /**
     * 票据有效期（秒）
     */
    private Integer expiresInSeconds;
}
