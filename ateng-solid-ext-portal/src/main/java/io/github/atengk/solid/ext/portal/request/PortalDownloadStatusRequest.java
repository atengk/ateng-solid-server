package io.github.atengk.solid.ext.portal.request;

import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;

/**
 * 门户公开资料上下线状态切换请求参数。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
public class PortalDownloadStatusRequest {

    /**
     * 目标状态（1已发布 0下线）
     */
    @NotNull(message = "资料状态不能为空")
    private Integer status;
}
