package io.github.atengk.solid.ext.sso.server.storage.request;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 切换客户端启停状态请求参数。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
public class SsoClientStatusRequest {

    /**
     * 目标状态（0=正常，1=停用）
     */
    @NotNull(message = "status 不能为空")
    private Integer status;
}
