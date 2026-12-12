package io.github.atengk.solid.ext.open.platform.request;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 切换开放平台应用启停状态请求。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
public class OpenAppStatusRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 目标状态（0 正常，1 停用）
     */
    @NotNull(message = "目标状态不能为空")
    private Integer status;
}
