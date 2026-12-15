package io.github.atengk.solid.ext.workflow.api.spi;

import io.github.atengk.boot.workflow.spi.WorkflowServiceTaskHandler;

/**
 * 面向 {@code ateng-solid} 业务扩展与宿主模块导出的受管 {@code SERVICE_TASK} 处理器增强 SPI。
 * <p>
 * 在继承底座 {@link WorkflowServiceTaskHandler} 执行契约的基础上，增量提供面向流程设计器展示的
 * 中文名称与说明元数据（未实现本接口的原生 {@link WorkflowServiceTaskHandler} 实现仍自动兼容纳入白名单）。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
public interface SolidWorkflowServiceTaskHandler extends WorkflowServiceTaskHandler {

    /**
     * 获取供流程设计器下拉选择展示的中文显示名称（默认回退 {@link #getHandlerKey()}）。
     *
     * @return 处理器中文展示名称
     */
    default String getDisplayName() {
        return getHandlerKey();
    }

    /**
     * 获取处理器输入属性、写入变量与副作用的简明说明（默认为空字符串）。
     *
     * @return 处理器功能说明
     */
    default String getDescription() {
        return "";
    }
}
