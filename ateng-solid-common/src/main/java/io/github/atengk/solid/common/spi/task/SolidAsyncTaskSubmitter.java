package io.github.atengk.solid.common.spi.task;

/**
 * 跨模块编程式异步任务提交门面 SPI（扩展关闭或被物理裁剪时自动装配 {@link NoopSolidAsyncTaskSubmitter} 兜底）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public interface SolidAsyncTaskSubmitter {

    /**
     * 指示当前运行时异步任务中心是否已启用可用。
     *
     * @return 可用返回 {@code true}，未启用或已裁剪返回 {@code false}
     */
    default boolean isAvailable() {
        return false;
    }

    /**
     * 提交一条异步任务并返回生成的任务台账主键。
     *
     * @param command 异步任务提交指令
     * @return 新建任务主键
     */
    Long submit(AsyncTaskSubmitCommand command);
}
