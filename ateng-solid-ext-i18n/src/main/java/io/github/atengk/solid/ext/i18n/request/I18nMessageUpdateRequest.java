package io.github.atengk.solid.ext.i18n.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 修改多语言词条请求载荷。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class I18nMessageUpdateRequest {

    /**
     * 译文内容（最大 4000 字符）
     */
    @NotBlank(message = "译文内容不能为空")
    @Size(max = 4000, message = "译文内容长度不能超过 4000 个字符")
    private String messageValue;

    /**
     * 启停状态（0=启用，1=停用；为 {@code null} 时保留原状态）
     */
    @Min(value = 0, message = "状态仅允许 0（启用）或 1（停用）")
    @Max(value = 1, message = "状态仅允许 0（启用）或 1（停用）")
    private Integer status;

    /**
     * 备注
     */
    @Size(max = 255, message = "备注长度不能超过 255 个字符")
    private String remark;
}
