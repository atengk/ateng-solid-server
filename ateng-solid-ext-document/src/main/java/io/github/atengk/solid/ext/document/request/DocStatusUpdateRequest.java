package io.github.atengk.solid.ext.document.request;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 文档模板或视觉印章启停状态切换请求（兼容 {@code status: 0/1} 与 {@code enabled: true/false}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class DocStatusUpdateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 目标状态值（0 启用，1 停用）
     */
    @Min(value = 0, message = "状态值只能为 0 或 1")
    @Max(value = 1, message = "状态值只能为 0 或 1")
    private Integer status;

    /**
     * 布尔语义开关（true 对应启用 0，false 对应停用 1）
     */
    private Boolean enabled;

    /**
     * 解析规范化后的整型状态码（0 启用，1 停用）。
     *
     * @return 0 或 1
     */
    public int resolveStatus() {
        if (status != null) {
            return status;
        }
        if (enabled != null) {
            return Boolean.TRUE.equals(enabled) ? 0 : 1;
        }
        throw new BusinessException(CommonResultCode.BAD_REQUEST, "目标启停状态不能为空");
    }
}
