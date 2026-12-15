package io.github.atengk.solid.ext.workflow.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 流程定义干跑校验单条诊断明细视图对象。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowValidationIssueVO {

    /**
     * 规范化业务错误码数值
     */
    private Integer code;

    /**
     * 错误码枚举名称或诊断标识
     */
    private String errorKey;

    /**
     * 定位路径（节点 ID、连线 ID 或表单字段路径）
     */
    private String path;

    /**
     * 中文可阅读错误说明
     */
    private String message;
}
