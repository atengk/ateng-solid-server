package io.github.atengk.solid.ext.ai.request;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.List;

/**
 * 更新企业 AI 助手请求体（内置 {@code built_in = 1} 助手禁止篡改编码）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class AiAssistantUpdateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 若传入且与内置助手原编码不一致将触发保护拦截（123018）
     */
    @Size(max = 64, message = "助手编码长度不能超过 64 个字符")
    private String assistantCode;

    /**
     * 助手显示名称
     */
    @Size(max = 120, message = "助手名称长度不能超过 120 个字符")
    private String assistantName;

    /**
     * 说明摘要
     */
    @Size(max = 500, message = "助手说明不能超过 500 个字符")
    private String description;

    /**
     * 图标标识
     */
    @Size(max = 128, message = "图标标识长度不能超过 128 个字符")
    private String icon;

    /**
     * 绑定对话模型主键
     */
    private Long chatModelId;

    /**
     * 是否显式清空绑定对话模型并恢复默认路由
     */
    private Boolean clearChatModel;

    /**
     * 绑定版本化提示词编码
     */
    @Size(max = 64, message = "提示词编码长度不能超过 64 个字符")
    private String promptCode;

    /**
     * 是否显式清空绑定提示词编码
     */
    private Boolean clearPromptCode;

    /**
     * 提示词版本标签（PROD / CANARY）
     */
    private String promptVersionLabel;

    /**
     * 自定义系统提示词覆盖内容
     */
    private String systemPromptOverride;

    /**
     * 绑定知识库主键列表
     */
    private List<Long> kbIds;

    /**
     * 可选精排模型主键
     */
    private Long rerankModelId;

    /**
     * 是否显式清空绑定精排模型
     */
    private Boolean clearRerankModel;

    /**
     * 召回片段 TopK
     */
    @Min(value = 1, message = "topK 最小为 1")
    @Max(value = 20, message = "topK 最大为 20")
    private Integer topK;

    /**
     * 重排保留 TopN
     */
    @Min(value = 1, message = "rerankTopN 最小为 1")
    @Max(value = 20, message = "rerankTopN 最大为 20")
    private Integer rerankTopN;

    /**
     * 最低相关度阈值
     */
    @DecimalMin(value = "0.0", message = "minScore 不能小于 0")
    @DecimalMax(value = "1.0", message = "minScore 不能大于 1")
    private BigDecimal minScore;

    /**
     * 采样温度
     */
    @DecimalMin(value = "0.0", message = "temperature 不能小于 0")
    @DecimalMax(value = "2.0", message = "temperature 不能大于 2")
    private BigDecimal temperature;

    /**
     * 最大输出 Token 限制
     */
    @Min(value = 1, message = "maxOutputTokens 必须大于 0")
    private Integer maxOutputTokens;

    /**
     * 是否显式清空最大输出 Token 限制
     */
    private Boolean clearMaxOutputTokens;

    /**
     * 携带多轮历史对话轮数（0 ~ 20）
     */
    @Min(value = 0, message = "historyTurns 不能为负数")
    @Max(value = 20, message = "historyTurns 最大为 20")
    private Integer historyTurns;

    /**
     * 开场白引导文案
     */
    @Size(max = 1000, message = "开场白长度不能超过 1000 个字符")
    private String openingMessage;

    /**
     * 推荐提问快捷芯片列表
     */
    private List<String> suggestedQuestions;

    /**
     * 可见范围（ALL_TENANT / SPECIFIED_DEPT_ROLE / PRIVATE）
     */
    private String visibilityScope;

    /**
     * 授权部门主键列表
     */
    private List<Long> visibilityDeptIds;

    /**
     * 授权角色主键列表
     */
    private List<Long> visibilityRoleIds;

    /**
     * 排序号
     */
    private Integer sort;

    /**
     * 状态（0 启用，1 停用）
     */
    @Min(value = 0, message = "状态值只能为 0 或 1")
    @Max(value = 1, message = "状态值只能为 0 或 1")
    private Integer status;
}
