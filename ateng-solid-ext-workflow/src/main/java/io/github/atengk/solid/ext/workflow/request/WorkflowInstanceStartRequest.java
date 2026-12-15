package io.github.atengk.solid.ext.workflow.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 发起审批流程实例请求参数。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
public class WorkflowInstanceStartRequest {

    /**
     * 流程唯一编码
     */
    @NotBlank(message = "流程编码不能为空")
    @Size(max = 64, message = "流程编码长度不能超过 64 个字符")
    private String processKey;

    /**
     * 可选指定版本（为空则采用当前最新发布版本）
     */
    private Integer versionNo;

    /**
     * 外部业务域类型（可选，与 {@code bizKey} 组合为标准 {@code businessKey}）
     */
    @Size(max = 64, message = "业务类型长度不能超过 64 个字符")
    private String bizType;

    /**
     * 外部业务单据主键（可选）
     */
    @Size(max = 128, message = "业务单据主键长度不能超过 128 个字符")
    private String bizKey;

    /**
     * 直接传入的业务组合键（当未拆分 {@code bizType}/{@code bizKey} 时使用）
     */
    @Size(max = 128, message = "业务组合键长度不能超过 128 个字符")
    private String businessKey;

    /**
     * 流程实例标题（为空时自动生成默认标题）
     */
    @Size(max = 256, message = "实例标题长度不能超过 256 个字符")
    private String title;

    /**
     * 发起表单填报数据（含 {@code file-upload} 字段绑定附件清单）
     */
    private Map<String, Object> formData = new LinkedHashMap<>();

    /**
     * 可选流程初始变量
     */
    private Map<String, Object> variables = new LinkedHashMap<>();

    /**
     * 发起人自选审批人映射（{@code nodeId -> userIdStrings}）
     */
    private Map<String, List<String>> starterSelectedAssignees = new LinkedHashMap<>();

    /**
     * 发起时顺便抄送的同租户在职用户主键集合
     */
    private List<Long> ccUserIds = new ArrayList<>();

    /**
     * 发起附言或申请备注
     */
    @Size(max = 500, message = "备注说明长度不能超过 500 个字符")
    private String comment;

    /**
     * 是否开启同业务键活跃防重检查
     */
    private Boolean preventDuplicateActiveBusinessKey;
}
