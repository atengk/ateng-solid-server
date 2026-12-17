package io.github.atengk.solid.ext.ai.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseFullEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.math.BigDecimal;

/**
 * 企业 AI 助手聚合实体（映射 {@code ext_ai_assistant}，绝对租户隔离）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true, exclude = {"systemPromptOverride"})
@TableName("ext_ai_assistant")
public class ExtAiAssistant extends BaseFullEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键（绝对隔离）
     */
    private Long tenantId;

    /**
     * 租户内唯一编码（内置通用助手固定 {@code default}）
     */
    private String assistantCode;

    /**
     * 助手显示名称
     */
    private String assistantName;

    /**
     * 说明摘要
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String description;

    /**
     * 图标标识
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String icon;

    /**
     * 是否内置通用助手（0 否，1 是；不可删除及改编码）
     */
    private Integer builtIn;

    /**
     * 绑定对话模型主键（可空；空时按本租户可用对话模型兜底）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long chatModelId;

    /**
     * 绑定版本化提示词编码（可空）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String promptCode;

    /**
     * 绑定提示词版本标签（PROD / CANARY）
     */
    private String promptVersionLabel;

    /**
     * 自定义系统提示词覆盖内容（可空）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String systemPromptOverride;

    /**
     * 绑定知识库主键 JSON 数组
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String kbIdsJson;

    /**
     * 可选精排模型主键
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long rerankModelId;

    /**
     * RAG 召回片段 TopK
     */
    private Integer topK;

    /**
     * 重排保留 TopN
     */
    private Integer rerankTopN;

    /**
     * 最低相关度得分阈值
     */
    private BigDecimal minScore;

    /**
     * 模型采样温度
     */
    private BigDecimal temperature;

    /**
     * 最大输出 Token 限制（可空）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer maxOutputTokens;

    /**
     * 携带多轮历史对话轮数（受全局配置上限约束）
     */
    private Integer historyTurns;

    /**
     * 对话开场白引导文案
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String openingMessage;

    /**
     * 推荐快捷提问 JSON 字符串数组
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String suggestedQuestionsJson;

    /**
     * 可见范围（ALL_TENANT / SPECIFIED_DEPT_ROLE / PRIVATE）
     */
    private String visibilityScope;

    /**
     * 授权部门主键 JSON 数组
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String visibilityDeptIdsJson;

    /**
     * 授权角色主键 JSON 数组
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String visibilityRoleIdsJson;

    /**
     * 创建人或私有助手归属用户主键
     */
    private Long ownerUserId;

    /**
     * 展示排序号
     */
    private Integer sort;

    /**
     * 状态（0 启用，1 停用）
     */
    private Integer status;
}
