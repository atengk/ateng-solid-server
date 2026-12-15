package io.github.atengk.solid.ext.workflow.request;

import io.github.atengk.boot.core.model.PageQuery;
import io.github.atengk.boot.workflow.enums.CcReadStatus;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 抄送收件箱分页查询请求参数。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class WorkflowCcPageQuery extends PageQuery {

    /**
     * 按关联流程实例主键过滤
     */
    private Long instanceId;

    /**
     * 阅读状态过滤（UNREAD / READ）
     */
    private CcReadStatus readStatus;
}
