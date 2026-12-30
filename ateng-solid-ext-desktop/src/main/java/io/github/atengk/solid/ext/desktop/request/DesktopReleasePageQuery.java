package io.github.atengk.solid.ext.desktop.request;

import io.github.atengk.boot.core.model.PageQuery;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;

/**
 * 平台桌面端版本发布分页查询参数。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class DesktopReleasePageQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 发布通道筛选（stable / beta）
     */
    @Size(max = 16, message = "发布通道长度不能超过 16")
    private String channel;

    /**
     * 目标系统筛选（windows / darwin / linux）
     */
    @Size(max = 16, message = "目标系统长度不能超过 16")
    private String target;

    /**
     * 目标架构筛选（x86_64 / aarch64）
     */
    @Size(max = 16, message = "目标架构长度不能超过 16")
    private String arch;

    /**
     * 发布状态筛选（0已发布 1草稿或下线）
     */
    @Min(value = 0, message = "发布状态只能为 0 或 1")
    @Max(value = 1, message = "发布状态只能为 0 或 1")
    private Integer status;

    /**
     * 关键词（模糊匹配版本号、更新说明或备注）
     */
    @Size(max = 100, message = "关键词长度不能超过 100")
    private String keyword;
}
