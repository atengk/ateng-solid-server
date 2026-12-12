package io.github.atengk.solid.ext.screen.vo;

import io.github.atengk.solid.ext.screen.schema.ScreenSchema;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 管理端大屏运行态基础元信息与画布下发视图。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
public class ScreenRuntimeVO implements Serializable {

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
     * 大屏生命周期状态
     */
    private String status;

    /**
     * 当前运行模式（published 或 draft）
     */
    private String mode;

    /**
     * 当前运行画布对应版本号（publishedVersion 或 draftVersion）
     */
    private Integer version;

    /**
     * 对应 WebSocket 群组标识
     */
    private String groupId;

    /**
     * 当前运行态画布结构
     */
    private ScreenSchema schema;

    /**
     * 是否已启用实时 WebSocket 推流
     */
    private Boolean realtimeEnabled;

    /**
     * 管理端 WebSocket 握手路径
     */
    private String wsPath;
}
