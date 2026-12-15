package io.github.atengk.solid.ext.workflow.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 待办任务转办请求参数。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
public class WorkflowTransferTaskRequest {

    /**
     * 转办接收人用户主键（须为当前工作租户在职有效同事）
     */
    @NotNull(message = "转办目标用户主键不能为空")
    private Long targetUserId;

    /**
     * 转办说明
     */
    @Size(max = 500, message = "转办说明长度不能超过 500 个字符")
    private String comment;

    /**
     * 转办时附带抄送的同租户在职用户主键集合
     */
    private List<Long> ccUserIds = new ArrayList<>();
}
