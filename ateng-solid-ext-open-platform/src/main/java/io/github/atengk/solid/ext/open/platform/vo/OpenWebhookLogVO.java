package io.github.atengk.solid.ext.open.platform.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 出站 Webhook 投递台账与死信重试详情视图。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OpenWebhookLogVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 投递台账主键
     */
    private Long id;

    /**
     * 归属租户主键
     */
    private Long tenantId;

    /**
     * 订阅端点主键
     */
    private Long webhookId;

    /**
     * 标准事件全局唯一 ID
     */
    private String eventId;

    /**
     * 事件类型编码
     */
    private String eventType;

    /**
     * 脱敏目标回调 URL
     */
    private String targetUrlMasked;

    /**
     * 原始出站 JSON 信封载荷
     */
    private String payloadJson;

    /**
     * 投递状态（SUCCESS / PENDING_RETRY / RETRYING / DEAD_LETTER）
     */
    private String deliveryStatus;

    /**
     * 失败分类编码
     */
    private String failureCategory;

    /**
     * 远端 HTTP 响应状态码
     */
    private Integer httpStatus;

    /**
     * DNS Pinning 实际命中的远端 IP
     */
    private String resolvedIp;

    /**
     * 截断响应体片段（<= 4KB）
     */
    private String responseSnippet;

    /**
     * 截断失败摘要
     */
    private String errorMessage;

    /**
     * 本次投递耗时（毫秒）
     */
    private Long durationMs;

    /**
     * 已完成重试次数
     */
    private Integer retryCount;

    /**
     * 最大允许重试次数
     */
    private Integer maxRetries;

    /**
     * 下一次计划退避重试时间
     */
    private LocalDateTime nextRetryTime;

    /**
     * CAS 抢占 {@code RETRYING} 独占租约过期时间
     */
    private LocalDateTime lockUntil;

    /**
     * 是否管理台测试推送（0 正式，1 测试）
     */
    private Integer isTest;

    /**
     * 手动重放关联的原日志主键
     */
    private Long replayFromLogId;

    /**
     * 链路追踪 ID
     */
    private String traceId;

    /**
     * 首次投递或重放创建时间
     */
    private LocalDateTime createTime;

    /**
     * 最近状态更新时间
     */
    private LocalDateTime updateTime;
}
