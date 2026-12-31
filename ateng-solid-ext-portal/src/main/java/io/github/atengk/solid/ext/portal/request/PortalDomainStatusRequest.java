package io.github.atengk.solid.ext.portal.request;

import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;

/**
 * 管理端启停门户独立域名状态请求参数。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
public class PortalDomainStatusRequest {

    /**
     * 目标状态（1启用 0停用）
     */
    @NotNull(message = "域名状态不能为空")
    private Integer status;
}
