package io.github.atengk.solid.ext.portal.request;

import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;

/**
 * 门户首页结构化区块显隐开关请求参数。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
public class PortalBlockEnabledRequest {

    /**
     * 是否启用展示（1启用 0隐藏）
     */
    @NotNull(message = "显隐状态不能为空")
    private Integer enabled;
}
