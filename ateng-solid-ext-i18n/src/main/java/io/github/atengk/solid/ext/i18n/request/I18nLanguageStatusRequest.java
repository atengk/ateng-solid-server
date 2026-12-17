package io.github.atengk.solid.ext.i18n.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 切换语种启停状态请求载荷。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class I18nLanguageStatusRequest {

    /**
     * 目标状态（0=启用，1=停用，对齐 {@code CommonStatusEnum}）
     */
    @NotNull(message = "状态不能为空")
    @Min(value = 0, message = "状态仅允许 0（启用）或 1（停用）")
    @Max(value = 1, message = "状态仅允许 0（启用）或 1（停用）")
    private Integer status;
}
