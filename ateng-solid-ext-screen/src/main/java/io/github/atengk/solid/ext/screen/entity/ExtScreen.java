package io.github.atengk.solid.ext.screen.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseFullEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * 实时数据大屏主实体（物理隔离草稿画布 JSON 与已发布快照画布 JSON，支持乐观锁与逻辑删除）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("ext_screen")
public class ExtScreen extends BaseFullEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键（0 为平台默认租户）
     */
    private Long tenantId;

    /**
     * 大屏名称
     */
    private String screenName;

    /**
     * 大屏编码（租户内唯一）
     */
    private String screenCode;

    /**
     * 大屏业务说明
     */
    private String description;

    /**
     * 生命周期状态（DRAFT / PUBLISHED / OFFLINE）
     */
    private String status;

    /**
     * 基准设计宽度（px）
     */
    private Integer canvasWidth;

    /**
     * 基准设计高度（px）
     */
    private Integer canvasHeight;

    /**
     * 画布主题标识
     */
    private String themeCode;

    /**
     * 草稿画布结构 JSON（<= 512KB）
     */
    private String draftSchemaJson;

    /**
     * 已发布快照画布结构 JSON（与草稿物理隔离）
     */
    private String publishedSchemaJson;

    /**
     * 草稿递增版本号
     */
    private Integer draftVersion;

    /**
     * 已发布版本号（0 表示尚未发布）
     */
    private Integer publishedVersion;

    /**
     * 最近一次发布时间
     */
    private LocalDateTime publishedTime;
}
