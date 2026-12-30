package io.github.atengk.solid.ext.notice.vo;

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
 * 终端用户个人收件箱增量游标同步响应视图。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NoticeInboxSyncVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 按 {@code (publishTime ASC, id ASC)} 升序排列的增量通知条目（含真实 {@code isRead}/{@code isHidden} 状态，空时返回空列表）
     */
    @Builder.Default
    private List<NoticeInboxVO> items = Collections.emptyList();

    /**
     * 下一次续拉应当传递的发布时间游标（无新数据时回显入参游标）
     */
    private LocalDateTime nextSincePublishTime;

    /**
     * 下一次续拉应当传递的通知主键游标（无新数据时回显入参游标）
     */
    private Long nextAfterNoticeId;

    /**
     * 是否还有更多未拉完的增量条目
     */
    private boolean hasMore;
}
