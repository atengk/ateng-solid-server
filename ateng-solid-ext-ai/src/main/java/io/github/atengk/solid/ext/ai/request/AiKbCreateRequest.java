package io.github.atengk.solid.ext.ai.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 新建 AI 知识库请求体（创建即锁定检索模式、嵌入模型与维度快照，严禁跨租户共享）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class AiKbCreateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 租户内唯一编码（创建后不可变更）
     */
    @NotBlank(message = "知识库编码不能为空")
    @Size(max = 64, message = "知识库编码长度不能超过 64 个字符")
    private String kbCode;

    /**
     * 知识库名称
     */
    @NotBlank(message = "知识库名称不能为空")
    @Size(max = 120, message = "知识库名称长度不能超过 120 个字符")
    private String kbName;

    /**
     * 知识库描述说明
     */
    @Size(max = 500, message = "知识库描述长度不能超过 500 个字符")
    private String description;

    /**
     * 检索模式（HYBRID / BM25_ONLY，默认 HYBRID）
     */
    private String retrievalMode;

    /**
     * 绑定嵌入模型主键（HYBRID 模式必填）
     */
    private Long embeddingModelId;

    /**
     * 分段器策略（RECURSIVE / MARKDOWN_HEADER，默认 RECURSIVE）
     */
    private String splitterType;

    /**
     * 默认分段目标长度（50 ~ 4000，默认 500）
     */
    @Min(value = 50, message = "分段大小不能小于 50")
    @Max(value = 4000, message = "分段大小不能超过 4000")
    private Integer chunkSize;

    /**
     * 默认分段重叠长度（0 ~ 2000，默认 80）
     */
    @Min(value = 0, message = "分段重叠大小不能小于 0")
    @Max(value = 2000, message = "分段重叠大小不能超过 2000")
    private Integer chunkOverlap;

    /**
     * 可见范围（ALL_TENANT / SPECIFIED_DEPT_ROLE / PRIVATE，默认 ALL_TENANT）
     */
    private String visibilityScope;

    /**
     * 授权部门 ID 列表（仅 SPECIFIED_DEPT_ROLE 生效）
     */
    private List<Long> visibilityDeptIds;

    /**
     * 授权角色 ID 列表（仅 SPECIFIED_DEPT_ROLE 生效）
     */
    private List<Long> visibilityRoleIds;

    /**
     * 状态（0 启用，1 停用）
     */
    private Integer status;

    /**
     * 是否启用（兼容布尔表单传参）
     */
    private Boolean enabled;
}
