package io.github.atengk.solid.ext.open.platform.request;

import io.github.atengk.boot.core.model.PageQuery;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.format.annotation.DateTimeFormat;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * 出站 Webhook 投递台账与死信分页查询请求。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class OpenWebhookLogPageQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 订阅端点主键筛选
     */
    private Long webhookId;

    /**
     * 标准事件全局唯一 ID 关键字
     */
    @Size(max = 64, message = "事件 ID 长度不能超过 64 个字符")
    private String eventId;

    /**
     * 事件类型编码筛选
     */
    @Size(max = 120, message = "事件类型编码长度不能超过 120 个字符")
    private String eventType;

    /**
     * 投递状态筛选（SUCCESS / PENDING_RETRY / RETRYING / DEAD_LETTER）
     */
    @Size(max = 32, message = "投递状态编码长度不能超过 32 个字符")
    private String deliveryStatus;

    /**
     * 是否管理台测试推送筛选（0 正式，1 测试）
     */
    private Integer isTest;

    /**
     * 创建起始时间（含）
     */
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime beginTime;

    /**
     * 创建截止时间（含）
     */
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime endTime;
}
