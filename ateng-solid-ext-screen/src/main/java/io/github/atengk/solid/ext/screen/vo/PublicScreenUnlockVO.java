package io.github.atengk.solid.ext.screen.vo;

import io.github.atengk.solid.ext.screen.schema.ScreenSchema;
import lombok.Data;
import lombok.ToString;

import java.io.Serial;
import java.io.Serializable;

/**
 * 公开免登录投屏解锁成功响应视图（下发短效只读访问票据、首连 WS 短票据与已发布画布）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
@ToString(exclude = {"shareAccessToken", "wsTicket"})
public class PublicScreenUnlockVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 大屏主键
     */
    private Long screenId;

    /**
     * 大屏名称
     */
    private String screenName;

    /**
     * 当前已发布版本号
     */
    private Integer publishedVersion;

    /**
     * 对应已发布屏幕订阅群组标识
     */
    private String groupId;

    /**
     * 已发布快照画布结构
     */
    private ScreenSchema schema;

    /**
     * 只读投屏访问凭证（需置于后续请求头 {@code X-Screen-Share-Token}）
     */
    private String shareAccessToken;

    /**
     * 访问凭证有效期秒数
     */
    private Long accessExpiresInSeconds;

    /**
     * 是否启用实时 WebSocket 推流
     */
    private Boolean realtimeEnabled;

    /**
     * 首连 15 秒一次性 {@code rtkt_} WS 握手短票据（未启用实时推流时为 null）
     */
    private String wsTicket;

    /**
     * 公开投屏 WebSocket 握手路径
     */
    private String wsPath;
}
