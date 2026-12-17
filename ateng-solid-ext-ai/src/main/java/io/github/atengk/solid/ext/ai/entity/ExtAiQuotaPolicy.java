package io.github.atengk.solid.ext.ai.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;

/**
 * AI 双层硬配额无软删物理策略实体（映射 {@code ext_ai_quota_policy}，支持物理删除彻底清除特例规则）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_ai_quota_policy")
public class ExtAiQuotaPolicy extends BaseEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 策略作用域（TENANT_DEFAULT / USER_OVERRIDE）
     */
    private String scopeType;

    /**
     * 目标用户主键（TENANT_DEFAULT 时恒为 0）
     */
    private Long targetUserId;

    /**
     * 目标模型主键（0 表示全局汇总策略，大于 0 表示特定模型策略）
     */
    private Long modelId;

    /**
     * 每日请求次数上限（{@code null} 不限，{@code 0} 明确禁止）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long dailyRequestLimit;

    /**
     * 每日 Token 总量上限（{@code null} 不限，{@code 0} 明确禁止）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long dailyTokenLimit;

    /**
     * 每月请求次数上限（{@code null} 不限，{@code 0} 明确禁止）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long monthlyRequestLimit;

    /**
     * 每月 Token 总量上限（{@code null} 不限，{@code 0} 明确禁止）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long monthlyTokenLimit;

    /**
     * 租户默认策略下单个用户的每日默认请求次数上限（{@code null} 不限，{@code 0} 明确禁止）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long userDefaultDailyRequestLimit;

    /**
     * 租户默认策略下单个用户的每日默认 Token 上限（{@code null} 不限，{@code 0} 明确禁止）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long userDefaultDailyTokenLimit;

    /**
     * 租户默认策略下单个用户的每月默认请求次数上限（{@code null} 不限，{@code 0} 明确禁止）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long userDefaultMonthlyRequestLimit;

    /**
     * 租户默认策略下单个用户的每月默认 Token 上限（{@code null} 不限，{@code 0} 明确禁止）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long userDefaultMonthlyTokenLimit;

    /**
     * 状态（0 启用，1 停用）
     */
    private Integer status;

    /**
     * 备注说明
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String remark;
}
