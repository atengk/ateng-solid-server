package io.github.atengk.solid.ext.ai.vo;

import lombok.Builder;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 当前登录用户个人与工作租户即时配额消耗及剩余额度概览视图。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
public class AiQuotaMySummaryVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属工作租户主键
     */
    private Long tenantId;

    /**
     * 当前用户主键
     */
    private Long userId;

    /**
     * 目标查询模型主键（为空时仅展示全局汇总桶）
     */
    private Long modelId;

    /**
     * 当前用户今日已请求次数
     */
    private long userDailyRequestsUsed;

    /**
     * 当前用户今日请求次数硬上限（{@code null} 不限，{@code 0} 禁止）
     */
    private Long userDailyRequestsLimit;

    /**
     * 当前用户今日已消耗 Token 数
     */
    private long userDailyTokensUsed;

    /**
     * 当前用户今日 Token 硬上限
     */
    private Long userDailyTokensLimit;

    /**
     * 当前用户本月已请求次数
     */
    private long userMonthlyRequestsUsed;

    /**
     * 当前用户本月请求次数硬上限
     */
    private Long userMonthlyRequestsLimit;

    /**
     * 当前用户本月已消耗 Token 数
     */
    private long userMonthlyTokensUsed;

    /**
     * 当前用户本月 Token 硬上限
     */
    private Long userMonthlyTokensLimit;

    /**
     * 租户今日全局已请求次数
     */
    private long tenantDailyRequestsUsed;

    /**
     * 租户今日全局请求次数上限
     */
    private Long tenantDailyRequestsLimit;

    /**
     * 租户今日全局已消耗 Token 数
     */
    private long tenantDailyTokensUsed;

    /**
     * 租户今日全局 Token 上限
     */
    private Long tenantDailyTokensLimit;

    /**
     * 租户本月全局已请求次数
     */
    private long tenantMonthlyRequestsUsed;

    /**
     * 租户本月全局请求次数上限
     */
    private Long tenantMonthlyRequestsLimit;

    /**
     * 租户本月全局已消耗 Token 数
     */
    private long tenantMonthlyTokensUsed;

    /**
     * 租户本月全局 Token 上限
     */
    private Long tenantMonthlyTokensLimit;
}
