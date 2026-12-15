package io.github.atengk.solid.ext.workflow.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 已注册 {@code SERVICE_TASK} 白名单处理器元数据视图对象。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowServiceHandlerVO {

    /**
     * 处理器唯一编码（对应流程图节点 {@code handlerKey}）
     */
    private String handlerKey;

    /**
     * 中文展示名称
     */
    private String displayName;

    /**
     * 输入属性、输出变量及职责说明
     */
    private String description;
}
