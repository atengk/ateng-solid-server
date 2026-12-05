package io.github.atengk.solid.ext.notice.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * SSE 实时通道 {@code event = "notice"} 轻量推送信封（仅承载摘要元信息，严禁包含正文内容）。
 *
 * @author Ateng
 * @since 2026-12-05
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NoticeSseEnvelopeVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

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
     * 实际发布时间
     */
    private LocalDateTime publishTime;

    /**
     * 可选站内跳转相对路径
     */
    private String bizUrl;
}
