package io.github.atengk.solid.ext.taskcenter.engine;

/**
 * 异步任务命中取消信号后抛出的受控中断异常（非业务系统异常，由核心引擎收敛为 {@code CANCELLED} 终态）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public class TaskCancelledException extends RuntimeException {

    /**
     * 构造默认任务取消异常。
     */
    public TaskCancelledException() {
        super("异步任务已被取消");
    }

    /**
     * 构造带描述信息的任务取消异常。
     *
     * @param message 取消描述
     */
    public TaskCancelledException(String message) {
        super(message);
    }
}
