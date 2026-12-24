package io.github.atengk.solid.ext.member.storage.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 后台切换会员或终端应用启停状态请求。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Data
public class MemberStatusUpdateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 目标状态（0正常/启用，1停用）
     */
    @NotNull(message = "状态不能为空")
    @Min(value = 0, message = "状态值只能为 0 或 1")
    @Max(value = 1, message = "状态值只能为 0 或 1")
    private Integer status;
}
