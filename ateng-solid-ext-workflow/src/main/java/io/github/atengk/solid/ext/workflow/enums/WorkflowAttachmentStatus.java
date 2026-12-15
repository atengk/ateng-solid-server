package io.github.atengk.solid.ext.workflow.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 审批工作流附件台账状态枚举。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Getter
@AllArgsConstructor
public enum WorkflowAttachmentStatus {

    /**
     * 已通过魔数核验上传落盘，但尚未绑定到任何审批实例与表单字段（超期未绑将被低峰清理）
     */
    DRAFT("DRAFT"),

    /**
     * 已通过事务内 CAS 原子绑定至具体流程实例与所属表单字段，严禁再次改绑或跨实例嫁接
     */
    BOUND("BOUND");

    /**
     * 数据库存储编码
     */
    private final String code;
}
