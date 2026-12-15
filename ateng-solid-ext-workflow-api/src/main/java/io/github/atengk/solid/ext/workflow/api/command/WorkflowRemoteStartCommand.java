package io.github.atengk.solid.ext.workflow.api.command;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 面向外部业务模块发起审批流程实例的跨模块远程命令契约（支持按 {@code bizType} + {@code bizKey} 绑定业务单据）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowRemoteStartCommand implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 目标工作租户主键（必填）
     */
    private Long tenantId;

    /**
     * 流程发起人用户主键（必填，须在目标租户内正常启用）
     */
    private Long starterUserId;

    /**
     * 流程定义唯一编码（必填）
     */
    private String processKey;

    /**
     * 指定发起的发布版本号（为空时使用最新已发布版本）
     */
    private Integer versionNo;

    /**
     * 关联业务单据类型标识（如 REIMBURSE / CONTRACT，可空）
     */
    private String bizType;

    /**
     * 关联业务单据唯一主键（如单号或 ID 字符串，可空）
     */
    private String bizKey;

    /**
     * 实例展示标题（为空时自动按流程名称回填）
     */
    private String title;

    /**
     * 初始表单提交数据（受 START 节点字段权限保护）
     */
    @Builder.Default
    private Map<String, Object> formData = new LinkedHashMap<>();

    /**
     * 服务端注入的初始流程控制变量（与表单数据隔离）
     */
    @Builder.Default
    private Map<String, Object> variables = new LinkedHashMap<>();

    /**
     * 发起人自选审批人映射（nodeId -> 有序用户标识字符串列表）
     */
    @Builder.Default
    private Map<String, List<String>> starterSelectedAssignees = new LinkedHashMap<>();

    /**
     * 发起时附带的人工抄送接收人用户主键列表
     */
    @Builder.Default
    private List<Long> ccUserIds = new ArrayList<>();

    /**
     * 发起审批意见备注
     */
    private String comment;

    /**
     * 是否强制开启同业务键在途防重（为空时遵循流程定义策略）
     */
    private Boolean preventDuplicateActiveBusinessKey;
}
