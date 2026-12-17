package io.github.atengk.solid.ext.ai.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 编辑 AI 知识库常规配置请求体（禁止就地修改检索模式、嵌入模型或向量维度，若传入变更将明确拒绝并引导走索引重建）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class AiKbUpdateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 知识库名称
     */
    @Size(max = 120, message = "知识库名称长度不能超过 120 个字符")
    private String kbName;

    /**
     * 描述说明
     */
    @Size(max = 500, message = "描述说明长度不能超过 500 个字符")
    private String description;

    /**
     * 默认分段器策略（RECURSIVE / MARKDOWN_HEADER）
     */
    private String splitterType;

    /**
     * 默认分段目标长度
     */
    @Min(value = 50, message = "分段大小不能小于 50")
    @Max(value = 4000, message = "分段大小不能超过 4000")
    private Integer chunkSize;

    /**
     * 默认分段重叠长度
     */
    @Min(value = 0, message = "分段重叠大小不能小于 0")
    @Max(value = 2000, message = "分段重叠大小不能超过 2000")
    private Integer chunkOverlap;

    /**
     * 可见范围（ALL_TENANT / SPECIFIED_DEPT_ROLE / PRIVATE）
     */
    private String visibilityScope;

    /**
     * 授权部门 ID 列表
     */
    private List<Long> visibilityDeptIds;

    /**
     * 授权角色 ID 列表
     */
    private List<Long> visibilityRoleIds;

    /**
     * 状态（0 启用，1 停用）
     */
    private Integer status;

    /**
     * 是否启用
     */
    private Boolean enabled;

    /**
     * 禁就地改写守卫字段：若传值且与当前锁定检索模式不一致则拒绝更新
     */
    private String retrievalMode;

    /**
     * 禁就地改写守卫字段：若传值且与当前锁定嵌入模型不一致则拒绝更新
     */
    private Long embeddingModelId;

    /**
     * 禁就地改写守卫字段：若传值且与当前锁定维度不一致则拒绝更新
     */
    private Integer embeddingDimension;
}
