package io.github.atengk.solid.ext.ai.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 版本化提示词模板变量描述项。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AiPromptVariableSchema implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 变量占位符键名（对应 {@code {{name}}}）
     */
    @NotBlank(message = "变量名称不能为空")
    @Size(max = 64, message = "变量名称长度不能超过 64")
    private String name;

    /**
     * 变量中文展示名称
     */
    @Size(max = 120, message = "变量显示名长度不能超过 120")
    private String label;

    /**
     * 是否必填
     */
    private Boolean required;

    /**
     * 默认回退值
     */
    @Size(max = 500, message = "变量默认值长度不能超过 500")
    private String defaultValue;

    /**
     * 变量用途说明
     */
    @Size(max = 255, message = "变量说明长度不能超过 255")
    private String description;
}
