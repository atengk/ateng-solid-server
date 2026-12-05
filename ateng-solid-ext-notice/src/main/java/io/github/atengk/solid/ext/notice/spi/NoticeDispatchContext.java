package io.github.atengk.solid.ext.notice.spi;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

/**
 * 通知发布事务提交后的通道派发上下文信封（供 {@link NoticeChannelSender} 实现类异步/实时推送使用）。
 *
 * @author Ateng
 * @since 2026-12-05
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NoticeDispatchContext implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 通知主键
     */
    private Long noticeId;

    /**
     * 通知标题
     */
    private String title;

    /**
     * 通知体裁（ANNOUNCEMENT / MESSAGE）
     */
    private String noticeType;

    /**
     * 重要程度（NORMAL / IMPORTANT / URGENT）
     */
    private String level;

    /**
     * 投递范围（ALL / DEPT / ROLE / USER）
     */
    private String targetType;

    /**
     * 可选站内相对跳转路径
     */
    private String bizUrl;

    /**
     * 实际发布时间
     */
    private LocalDateTime publishTime;

    /**
     * 定向有效接收人主键集合（全员 {@code ALL} 时为空集合，由通道按租户广播）
     */
    @Builder.Default
    private List<Long> recipientUserIds = Collections.emptyList();
}
