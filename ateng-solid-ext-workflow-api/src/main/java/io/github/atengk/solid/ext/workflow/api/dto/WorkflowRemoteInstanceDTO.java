package io.github.atengk.solid.ext.workflow.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 面向外部业务模块导出的流程实例只读视图契约（所有雪花主键均使用普通 {@code Long} 声明，避免携带底座序列化注解）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowRemoteInstanceDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 流程实例主键
     */
    private Long id;

    /**
     * 所属工作租户主键
     */
    private Long tenantId;

    /**
     * 流程定义主表主键
     */
    private Long processDefId;

    /**
     * 流程定义唯一编码
     */
    private String processKey;

    /**
     * 关联发布版本号
     */
    private Integer versionNo;

    /**
     * 解析还原的业务单据类型标识（可空）
     */
    private String bizType;

    /**
     * 解析还原的业务单据唯一键（可空）
     */
    private String bizKey;

    /**
     * 底层存储的原始组合业务键（可空）
     */
    private String businessKey;

    /**
     * 流程实例展示标题
     */
    private String title;

    /**
     * 发起人用户主键
     */
    private Long starterUserId;

    /**
     * 实例当前状态编码（如 RUNNING / RETURNED / APPROVED / REJECTED / WITHDRAWN / TERMINATED）
     */
    private String status;

    /**
     * 实例表单数据映射
     */
    @Builder.Default
    private Map<String, Object> formData = new LinkedHashMap<>();

    /**
     * 实例控制变量映射
     */
    @Builder.Default
    private Map<String, Object> variables = new LinkedHashMap<>();

    /**
     * 实例发起时间
     */
    private LocalDateTime startTime;

    /**
     * 实例结束时间
     */
    private LocalDateTime endTime;
}
