package io.github.atengk.solid.ext.ai.vo;

import lombok.Builder;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * AI 双层硬配额策略视图。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
public class AiQuotaPolicyVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 策略主键
     */
    private Long id;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 策略作用域（TENANT_DEFAULT / USER_OVERRIDE）
     */
    private String scopeType;

    /**
     * 目标用户主键
     */
    private Long targetUserId;

    /**
     * 目标模型主键（0 表示全局）
     */
    private Long modelId;

    /**
     * 目标模型名称快照
     */
    private String modelName;

    /**
     * 每日请求次数上限（{@code null} 不限，{@code 0} 禁止）
     */
    private Long dailyRequestLimit;

    /**
     * 每日 Token 上限
     */
    private Long dailyTokenLimit;

    /**
     * 每月请求次数上限
     */
    private Long monthlyRequestLimit;

    /**
     * 每月 Token 上限
     */
    private Long monthlyTokenLimit;

    /**
     * 租户默认策略下默认单用户每日请求上限
     */
    private Long userDefaultDailyRequestLimit;

    /**
     * 租户默认策略下默认单用户每日 Token 上限
     */
    private Long userDefaultDailyTokenLimit;

    /**
     * 租户默认策略下默认单用户每月请求上限
     */
    private Long userDefaultMonthlyRequestLimit;

    /**
     * 租户默认策略下默认单用户每月 Token 上限
     */
    private Long userDefaultMonthlyTokenLimit;

    /**
     * 状态（0 启用，1 停用）
     */
    private Integer status;

    /**
     * 备注说明
     */
    private String remark;

    /**
     * 更新时间
     */
    private LocalDateTime updateTime;
}
