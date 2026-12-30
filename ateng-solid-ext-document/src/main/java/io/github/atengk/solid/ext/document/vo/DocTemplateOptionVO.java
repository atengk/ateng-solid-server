package io.github.atengk.solid.ext.document.vo;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.github.atengk.solid.ext.document.model.DocPrintPresetDTO;
import io.github.atengk.solid.ext.document.model.DocTemplateFieldSchema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 文档模板套打下拉选项精简视图（含变量 Schema 供渲染抽屉动态生成填报表单）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DocTemplateOptionVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 模板主键
     */
    private Long id;

    /**
     * 归属租户主键
     */
    private Long tenantId;

    /**
     * 模板编码
     */
    private String templateCode;

    /**
     * 模板名称
     */
    private String templateName;

    /**
     * 模板格式类型（WORD_DOCX / PDF_FORM）
     */
    private String templateType;

    /**
     * 业务分类标签
     */
    private String category;

    /**
     * 模板版本号
     */
    private Integer templateRevision;

    /**
     * 默认产物保留策略
     */
    private String defaultRetentionPolicy;

    /**
     * 是否来自平台共享模板
     */
    @JsonProperty("isShared")
    private Boolean shared;

    /**
     * 解析并配置后的变量元数据清单
     */
    private List<DocTemplateFieldSchema> fieldSchema;

    /**
     * 模板级本机打印预设（未配置时为 {@code null}）
     */
    private DocPrintPresetDTO printPreset;
}
