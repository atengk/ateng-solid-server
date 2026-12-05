package io.github.atengk.solid.ext.notice.request;

import io.github.atengk.boot.core.model.PageQuery;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 管理端阅读回执明细分页查询请求。
 *
 * @author Ateng
 * @since 2026-12-05
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class NoticeReceiptQueryRequest extends PageQuery {

    /**
     * 可选已读状态筛选（0未读 1已读）
     */
    private Integer isRead;
}
