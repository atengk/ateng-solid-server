package io.github.atengk.solid.ext.ai.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 创建提示词首个版本或为既有编码追加新版本请求体。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class AiPromptCreateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 提示词业务编码（租户内按同编码递增版本）
     */
    @NotBlank(message = "提示词编码不能为空")
    @Size(max = 64, message = "提示词编码长度不能超过 64")
    private String promptCode;

    /**
     * 提示词展示名称
     */
    @NotBlank(message = "提示词名称不能为空")
    @Size(max = 120, message = "提示词名称长度不能超过 120")
    private String promptName;

    /**
     * 业务分类
     */
    @Size(max = 64, message = "业务分类长度不能超过 64")
    private String category;

    /**
     * 初始生命周期标签（DRAFT / CANARY / PROD，默认 DRAFT）
     */
    @Size(max = 16, message = "版本标签长度不能超过 16")
    private String label;

    /**
     * 提示词正文（支持 {@code {{var}}} 变量占位符）
     */
    @NotBlank(message = "提示词内容不能为空")
    @Size(max = 100_000, message = "提示词正文长度超出上限")
    private String content;

    /**
     * 变量描述元数据列表
     */
    @Valid
    private List<AiPromptVariableSchema> variablesSchema;

    /**
     * 是否平台只读共享（仅平台零租户非观察态可设为 true）
     */
    private Boolean platformShared;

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
