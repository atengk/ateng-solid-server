package io.github.atengk.solid.ext.desktop.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 桌面版本发布/下线状态切换请求参数。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
public class DesktopReleaseStatusRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 目标发布状态（0已发布 1草稿或下线）
     */
    @NotNull(message = "目标发布状态不能为空")
    @Min(value = 0, message = "发布状态只能为 0 或 1")
    @Max(value = 1, message = "发布状态只能为 0 或 1")
    private Integer status;
}
