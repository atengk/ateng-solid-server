package io.github.atengk.solid.ext.open.platform.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 管理台同步发起 Webhook 测试推送（{@code is_test = 1}）即时诊断结果视图。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OpenWebhookTestResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 落库的测试投递台账主键
     */
    private Long logId;

    /**
     * 本次测试生成的标准事件 ID
     */
    private String eventId;

    /**
     * 远端是否返回 HTTP 2xx 接收成功
     */
    private Boolean success;

    /**
     * 投递最终状态（SUCCESS / DEAD_LETTER）
     */
    private String deliveryStatus;

    /**
     * 远端 HTTP 响应状态码
     */
    private Integer httpStatus;

    /**
     * 失败分类编码
     */
    private String failureCategory;

    /**
     * DNS Pinning 实际命中的远端 IP
     */
    private String resolvedIp;

    /**
     * 投递耗时毫秒数
     */
    private Long durationMs;

    /**
     * 截断响应体片段（不超过 4KB）
     */
    private String responseSnippet;

    /**
     * 截断失败诊断摘要
     */
    private String errorMessage;

    /**
     * 测试触发时间
     */
    private LocalDateTime occurredTime;
}
