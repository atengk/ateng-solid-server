package io.github.atengk.solid.ext.open.platform.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseIdEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * 开放平台出站 Webhook 投递台账与死信重试持久层实体，映射 {@code ext_open_webhook_log} 表并受行级多租户隔离保护。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_open_webhook_log")
public class ExtOpenWebhookLog extends BaseIdEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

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
     * 脱敏后的目标回调 URL
     */
    private String targetUrlMasked;

    /**
     * 原始出站 JSON 信封载荷（供重试与不可变重放）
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
     * DNS Pinning 实际命中 IP
     */
    private String resolvedIp;

    /**
     * 截断响应体片段（不超过 4KB）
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
     * CAS 抢占 {@code RETRYING} 状态租约过期时间
     */
    private LocalDateTime lockUntil;

    /**
     * 是否管理台测试推送（0 正式，1 测试）
     */
    private Integer isTest;

    /**
     * 手动重放关联的原死信或失败日志主键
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
