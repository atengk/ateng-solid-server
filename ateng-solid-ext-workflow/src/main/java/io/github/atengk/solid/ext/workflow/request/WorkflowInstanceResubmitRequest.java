package io.github.atengk.solid.ext.workflow.request;

import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 发起人修改重提已退回流程实例请求参数。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
public class WorkflowInstanceResubmitRequest {

    /**
     * 修订后的表单数据（含新增 {@code DRAFT} 审批附件绑定）
     */
    private Map<String, Object> formData = new LinkedHashMap<>();

    /**
     * 修订后的附加变量
     */
    private Map<String, Object> variables = new LinkedHashMap<>();

    /**
     * 重新指定的发起人自选审批人映射
     */
    private Map<String, List<String>> starterSelectedAssignees = new LinkedHashMap<>();

    /**
     * 重提时附加抄送的同租户在职用户主键列表
     */
    private List<Long> ccUserIds = new ArrayList<>();

    /**
     * 重提说明
     */
    @Size(max = 500, message = "重提说明长度不能超过 500 个字符")
    private String comment;
}
