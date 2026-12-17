package io.github.atengk.solid.ext.ai.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 双层硬配额策略幂等创建/更新请求（{@code scopeType + targetUserId + modelId} 唯一确定规则，{@code null} 不限，{@code 0} 禁止）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class AiQuotaPolicyUpsertRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 策略作用域（TENANT_DEFAULT / USER_OVERRIDE）
     */
    @NotBlank(message = "策略作用域不能为空")
    private String scopeType;

    /**
     * 目标用户主键（TENANT_DEFAULT 时固定传 0；USER_OVERRIDE 时必须大于 0）
     */
    private Long targetUserId;

    /**
     * 目标模型主键（0 表示全局汇总策略，大于 0 表示特定模型策略）
     */
    @NotNull(message = "目标模型标识不能为空（全局规则请传 0）")
    @Min(value = 0, message = "模型主键不能为负数")
    private Long modelId;

    /**
     * 每日请求次数上限（{@code null} 不限，{@code 0} 禁止）
     */
    @Min(value = 0, message = "每日请求次数上限不能为负数")
    private Long dailyRequestLimit;

    /**
     * 每日 Token 上限（{@code null} 不限，{@code 0} 禁止）
     */
    @Min(value = 0, message = "每日 Token 上限不能为负数")
    private Long dailyTokenLimit;

    /**
     * 每月请求次数上限（{@code null} 不限，{@code 0} 禁止）
     */
    @Min(value = 0, message = "每月请求次数上限不能为负数")
    private Long monthlyRequestLimit;

    /**
     * 每月 Token 上限（{@code null} 不限，{@code 0} 禁止）
     */
    @Min(value = 0, message = "每月 Token 上限不能为负数")
    private Long monthlyTokenLimit;

    /**
     * 租户默认策略下默认单用户每日请求上限（{@code null} 不限，{@code 0} 禁止）
     */
    @Min(value = 0, message = "默认单用户每日请求上限不能为负数")
    private Long userDefaultDailyRequestLimit;

    /**
     * 租户默认策略下默认单用户每日 Token 上限（{@code null} 不限，{@code 0} 禁止）
     */
    @Min(value = 0, message = "默认单用户每日 Token 上限不能为负数")
    private Long userDefaultDailyTokenLimit;

    /**
     * 租户默认策略下默认单用户每月请求上限（{@code null} 不限，{@code 0} 禁止）
     */
    @Min(value = 0, message = "默认单用户每月请求上限不能为负数")
    private Long userDefaultMonthlyRequestLimit;

    /**
     * 租户默认策略下默认单用户每月 Token 上限（{@code null} 不限，{@code 0} 禁止）
     */
    @Min(value = 0, message = "默认单用户每月 Token 上限不能为负数")
    private Long userDefaultMonthlyTokenLimit;

    /**
     * 状态（0 启用，1 停用；为空默认启用 0）
     */
    @Min(value = 0, message = "状态值只能为 0 或 1")
    @Max(value = 1, message = "状态值只能为 0 或 1")
    private Integer status;

    /**
     * 说明备注
     */
    private String remark;
}
