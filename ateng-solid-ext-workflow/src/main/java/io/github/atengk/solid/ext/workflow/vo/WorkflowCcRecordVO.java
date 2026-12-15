package io.github.atengk.solid.ext.workflow.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import io.github.atengk.boot.workflow.enums.CcReadStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 工作流抄送收件箱记录视图对象。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowCcRecordVO {

    /**
     * 抄送记录主键
     */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;

    /**
     * 所属工作租户主键
     */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long tenantId;

    /**
     * 关联流程实例主键
     */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long instanceId;

    /**
     * 关联流程编码
     */
    private String processKey;

    /**
     * 关联流程实例标题
     */
    private String title;

    /**
     * 关联任务主键（节点人工抄送或自动抄送场景）
     */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long taskId;

    /**
     * 触发抄送的节点标识
     */
    private String nodeId;

    /**
     * 触发抄送的节点名称
     */
    private String nodeName;

    /**
     * 接收人用户标识
     */
    private String receiverId;

    /**
     * 接收人显示名称
     */
    private String receiverName;

    /**
     * 抄送发起人用户标识
     */
    private String senderId;

    /**
     * 抄送发起人显示名称
     */
    private String senderName;

    /**
     * 抄送附言
     */
    private String comment;

    /**
     * 阅读状态（UNREAD / READ）
     */
    private CcReadStatus readStatus;

    /**
     * 已读时间
     */
    private LocalDateTime readTime;

    /**
     * 抄送创建时间
     */
    private LocalDateTime createTime;
}
