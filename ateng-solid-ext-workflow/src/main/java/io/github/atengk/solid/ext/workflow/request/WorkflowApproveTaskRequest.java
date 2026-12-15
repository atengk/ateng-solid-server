package io.github.atengk.solid.ext.workflow.request;

import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 同意通过审批待办请求参数。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
public class WorkflowApproveTaskRequest {

    /**
     * 审批意见
     */
    @Size(max = 500, message = "审批意见长度不能超过 500 个字符")
    private String comment;

    /**
     * 当前节点允许编辑的新增/更新表单数据
     */
    private Map<String, Object> formData = new LinkedHashMap<>();

    /**
     * 同意并附带抄送的同租户在职用户主键集合
     */
    private List<Long> ccUserIds = new ArrayList<>();
}
