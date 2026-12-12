package io.github.atengk.solid.ext.screen.vo;

import io.github.atengk.solid.ext.screen.schema.ScreenSchema;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 实时数据大屏详情视图（含物理隔离的草稿与已发布双画布结构）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
public class ScreenDetailVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 大屏主键
     */
    private Long id;

    /**
     * 大屏名称
     */
    private String screenName;

    /**
     * 大屏编码
     */
    private String screenCode;

    /**
     * 大屏描述
     */
    private String description;

    /**
     * 生命周期状态（DRAFT / PUBLISHED / OFFLINE）
     */
    private String status;

    /**
     * 基准宽度（px）
     */
    private Integer canvasWidth;

    /**
     * 基准高度（px）
     */
    private Integer canvasHeight;

    /**
     * 主题编码
     */
    private String themeCode;

    /**
     * 草稿画布结构
     */
    private ScreenSchema draftSchema;

    /**
     * 已发布快照画布结构（尚未发布时为 null）
     */
    private ScreenSchema publishedSchema;

    /**
     * 当前草稿版本号
     */
    private Integer draftVersion;

    /**
     * 当前已发布版本号（0 表示未发布）
     */
    private Integer publishedVersion;

    /**
     * 乐观锁版本号
     */
    private Integer version;

    /**
     * 是否存在尚未发布的草稿改动
     */
    private Boolean hasUnpublishedChanges;

    /**
     * 有效且未撤销未过期分享数量
     */
    private Long activeShareCount;

    /**
     * 实时在线观众连接数量
     */
    private Long onlineViewerCount;

    /**
     * 最近发布时间
     */
    private LocalDateTime publishedTime;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

    /**
     * 更新时间
     */
    private LocalDateTime updateTime;
}
