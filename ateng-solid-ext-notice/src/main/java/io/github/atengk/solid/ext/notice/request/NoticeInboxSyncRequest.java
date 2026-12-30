package io.github.atengk.solid.ext.notice.request;

import lombok.Data;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDateTime;

/**
 * 终端用户个人收件箱增量游标同步请求参数。
 * <p>
 * 按 {@code (publish_time, id)} 升序元组游标增量拉取最新通知及真实已读/隐藏状态；
 * 若未传 {@code sincePublishTime} 却单独传入 {@code afterNoticeId} 将被服务端拒绝（{@code 111010}）。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
public class NoticeInboxSyncRequest {

    /**
     * 上次同步截止发布时间游标（格式 {@code yyyy-MM-dd HH:mm:ss}，首次全量校准可为空）
     */
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime sincePublishTime;

    /**
     * 同发布时间秒内的增量通知主键游标（仅与 {@code sincePublishTime} 联合使用，必须为正整数）
     */
    private Long afterNoticeId;

    /**
     * 单批同步条数上限（默认 50，最大 100）
     */
    private Integer limit;
}
