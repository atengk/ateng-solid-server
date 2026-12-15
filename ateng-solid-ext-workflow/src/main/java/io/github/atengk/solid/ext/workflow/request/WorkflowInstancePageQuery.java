package io.github.atengk.solid.ext.workflow.request;

import io.github.atengk.boot.core.model.PageQuery;
import io.github.atengk.boot.workflow.enums.ProcessInstanceStatus;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 流程实例分页查询请求参数（个人「我发起的」自动锁定当前用户；监控视角全租户检索）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class WorkflowInstancePageQuery extends PageQuery {

    /**
     * 流程编码过滤
     */
    @Size(max = 64, message = "流程编码长度不能超过 64 个字符")
    private String processKey;

    /**
     * 业务组合键过滤
     */
    @Size(max = 128, message = "业务键长度不能超过 128 个字符")
    private String businessKey;

    /**
     * 实例状态过滤
     */
    private ProcessInstanceStatus status;

    /**
     * 标题模糊关键字
     */
    @Size(max = 128, message = "标题关键字长度不能超过 128 个字符")
    private String titleKeyword;

    /**
     * 发起人筛选（仅全租户实例监控接口生效，个人接口强制覆盖为当前用户）
     */
    private Long starterId;
}
