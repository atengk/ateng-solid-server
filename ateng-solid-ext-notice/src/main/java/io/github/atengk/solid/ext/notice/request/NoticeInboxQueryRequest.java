package io.github.atengk.solid.ext.notice.request;

import io.github.atengk.boot.core.model.PageQuery;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 终端用户个人收件箱分页查询请求。
 *
 * @author Ateng
 * @since 2026-12-05
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class NoticeInboxQueryRequest extends PageQuery {

    /**
     * 通知标题关键字（模糊匹配）
     */
    @Size(max = 200, message = "标题关键字长度不能超过 200 个字符")
    private String title;

    /**
     * 通知体裁（ANNOUNCEMENT / MESSAGE）
     */
    @Size(max = 32, message = "通知体裁长度不能超过 32 个字符")
    private String noticeType;

    /**
     * 重要程度（NORMAL / IMPORTANT / URGENT）
     */
    @Size(max = 32, message = "重要程度长度不能超过 32 个字符")
    private String level;

    /**
     * 可选已读筛选（0未读 1已读）
     */
    private Integer isRead;
}
