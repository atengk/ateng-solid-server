package io.github.atengk.solid.ext.ai.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 编辑指定提示词版本请求体（禁止直接篡改线上 {@code PROD} 正文）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class AiPromptUpdateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 提示词展示名称
     */
    @Size(max = 120, message = "提示词名称长度不能超过 120")
    private String promptName;

    /**
     * 业务分类
     */
    @Size(max = 64, message = "业务分类长度不能超过 64")
    private String category;

    /**
     * 提示词模板正文（仅 DRAFT / CANARY 允许修改，PROD 严禁就地覆盖）
     */
    @Size(max = 100_000, message = "提示词正文长度超出上限")
    private String content;

    /**
     * 变量描述元数据列表
     */
    @Valid
    private List<AiPromptVariableSchema> variablesSchema;

    /**
     * 状态（0 启用，1 停用）
     */
    @Min(value = 0, message = "状态值只能为 0 或 1")
    @Max(value = 1, message = "状态值只能为 0 或 1")
    private Integer status;

    /**
     * 布尔启用状态（可选）
     */
    private Boolean enabled;

    /**
     * 版本说明
     */
    @Size(max = 500, message = "版本说明长度不能超过 500")
    private String remark;
}
