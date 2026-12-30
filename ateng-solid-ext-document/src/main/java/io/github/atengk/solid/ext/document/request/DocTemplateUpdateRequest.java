package io.github.atengk.solid.ext.document.request;

import io.github.atengk.solid.ext.document.model.DocPrintPresetDTO;
import io.github.atengk.solid.ext.document.model.DocTemplateFieldSchema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 文档模板元数据与变量 Schema 更新请求。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class DocTemplateUpdateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 模板显示名称
     */
    @NotBlank(message = "模板名称不能为空")
    @Size(max = 120, message = "模板名称长度不能超过 120")
    private String templateName;

    /**
     * 业务分类标签
     */
    @Size(max = 64, message = "业务分类长度不能超过 64")
    private String category;

    /**
     * 模板描述摘要
     */
    @Size(max = 500, message = "说明摘要长度不能超过 500")
    private String description;

    /**
     * 默认产物保留策略（TRIAL_TEMP / STANDARD / PERMANENT）
     */
    @Size(max = 32, message = "默认保留策略长度不能超过 32")
    private String defaultRetentionPolicy;

    /**
     * 是否开启平台共享（仅平台零租户允许设置）
     */
    private Boolean platformShared;

    /**
     * 结构化变量元数据配置列表
     */
    @Valid
    private List<DocTemplateFieldSchema> fieldSchema;

    /**
     * 可选模板级本机打印预设（显式传 {@code null} 时清空，不传 {@code printPreset} 键时保持原值）
     */
    private DocPrintPresetDTO printPreset;

    /**
     * 标记请求 JSON 是否显式包含 {@code printPreset} 字段，以区分“未传保持原值”与“显式清空为 null”
     */
    private transient boolean printPresetSpecified;

    /**
     * 可选乐观锁版本号
     */
    private Integer version;

    /**
     * 设置打印预设并记录该字段已被显式提交。
     *
     * @param printPreset 打印预设对象（允许为 {@code null} 表示清空）
     */
    public void setPrintPreset(DocPrintPresetDTO printPreset) {
        this.printPreset = printPreset;
        this.printPresetSpecified = true;
    }
}
