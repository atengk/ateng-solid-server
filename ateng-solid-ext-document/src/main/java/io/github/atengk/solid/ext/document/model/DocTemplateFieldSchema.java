package io.github.atengk.solid.ext.document.model;

import io.github.atengk.solid.ext.document.enums.DocumentFieldRenderKind;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 文档模板结构化变量元数据项（逆向抽取与管理员配置后持久化的 Schema 元素）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DocTemplateFieldSchema implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 模板占位符变量或 AcroForm 域名称
     */
    @NotBlank(message = "变量名称不能为空")
    @Size(max = 128, message = "变量名称长度不能超过 128")
    private String name;

    /**
     * 管理端展示中文标签
     */
    @Size(max = 128, message = "变量标签长度不能超过 128")
    private String label;

    /**
     * 变量渲染策略类型（用于绑定表格循环或浮动视觉印章策略）
     */
    private DocumentFieldRenderKind renderKind;

    /**
     * 是否必填变量
     */
    private Boolean required;

    /**
     * 默认填充值（印章/图片字段严禁填写外部 URL）
     */
    @Size(max = 512, message = "默认值长度不能超过 512")
    private String defaultValue;

    /**
     * 表单填报示例值（印章/图片字段严禁填写外部 URL）
     */
    @Size(max = 512, message = "示例值长度不能超过 512")
    private String exampleValue;

    /**
     * 循环表格行/列子字段列表
     */
    @Valid
    private List<DocTemplateFieldSchema> childFields;
}
