package io.github.atengk.solid.ext.message.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 消息模板变量声明 Schema 条目模型（用于变量契约校验、动态表单渲染与权威预览回退）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public class MessageTemplateVariableSchema implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 变量键名（仅允许字母或下划线开头，后接字母/数字/下划线）
     */
    @NotBlank(message = "变量键名不能为空")
    @Pattern(regexp = "^[A-Za-z_][A-Za-z0-9_]*$", message = "变量键名仅允许以字母或下划线开头，后接字母、数字或下划线")
    @Size(max = 64, message = "变量键名长度不能超过 64")
    private String key;

    /**
     * 变量中文显示标签
     */
    @Size(max = 64, message = "变量标签长度不能超过 64")
    private String label;

    /**
     * 是否必填变量（默认 true）
     */
    @Builder.Default
    private Boolean required = Boolean.TRUE;

    /**
     * 缺失变量时的默认回退值
     */
    @Size(max = 500, message = "变量默认值长度不能超过 500")
    private String defaultValue;

    /**
     * 预览调试与文档示例值
     */
    @Size(max = 500, message = "变量示例值长度不能超过 500")
    private String exampleValue;
}
