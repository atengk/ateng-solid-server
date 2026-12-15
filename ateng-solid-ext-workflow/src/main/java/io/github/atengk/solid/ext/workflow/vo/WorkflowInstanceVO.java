package io.github.atengk.solid.ext.workflow.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import io.github.atengk.boot.workflow.enums.ProcessInstanceStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 流程实例摘要与列表视图对象（全部雪花主键以字符串输出，严禁使用 {@code NumericLongSerializer}）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowInstanceVO {

    /**
     * 流程实例主键
     */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;

    /**
     * 所属工作租户主键
     */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long tenantId;

    /**
     * 主流程定义主键
     */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long processDefId;

    /**
     * 流程编码
     */
    private String processKey;

    /**
     * 流程名称
     */
    private String processName;

    /**
     * 实例绑定的不可变版本号
     */
    private Integer versionNo;

    /**
     * 业务关联组合键（如 {@code ORDER:SO001}）
     */
    private String businessKey;

    /**
     * 解析后的外部业务类型
     */
    private String bizType;

    /**
     * 解析后的外部业务单据主键
     */
    private String bizKey;

    /**
     * 流程实例标题
     */
    private String title;

    /**
     * 发起人用户标识
     */
    private String starterId;

    /**
     * 发起人显示名称（离线或已删用户降级为 {@code #<userId>}）
     */
    private String starterName;

    /**
     * 实例状态（RUNNING / RETURNED / APPROVED / REJECTED / WITHDRAWN / TERMINATED）
     */
    private ProcessInstanceStatus status;

    /**
     * 实例状态中文标签
     */
    private String statusLabel;

    /**
     * 当前视角可见表单数据（个人视角已按字段权限剥离 {@code HIDDEN} 字段）
     */
    @Builder.Default
    private Map<String, Object> formData = new LinkedHashMap<>();

    /**
     * 流程运行变量
     */
    @Builder.Default
    private Map<String, Object> variables = new LinkedHashMap<>();

    /**
     * 发起时间
     */
    private LocalDateTime startTime;

    /**
     * 结束时间
     */
    private LocalDateTime endTime;
}
