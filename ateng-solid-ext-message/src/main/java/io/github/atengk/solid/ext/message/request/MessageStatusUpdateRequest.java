package io.github.atengk.solid.ext.message.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 消息渠道或模板启停状态切换请求模型。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@Data
public class MessageStatusUpdateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 目标状态（0 正常，1 停用）
     */
    @NotNull(message = "目标状态不能为空")
    @Min(value = 0, message = "状态取值只能为 0 或 1")
    @Max(value = 1, message = "状态取值只能为 0 或 1")
    private Integer status;
}
