package io.github.atengk.solid.common.spi.task;

/**
 * 异步任务 6 态纯净执行状态枚举（刻意不实现 {@code IBaseEnum}，产物生命周期由独立清理字段正交追踪）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public enum AsyncTaskStatus {

    /**
     * 已入库排队等待执行
     */
    PENDING,

    /**
     * 工作线程持有租约运行中
     */
    RUNNING,

    /**
     * 执行全部成功（终态）
     */
    SUCCESS,

    /**
     * 部分批次成功且存在失败行（终态）
     */
    PARTIAL_SUCCESS,

    /**
     * 执行失败、预检拦截或孤儿收敛（终态）
     */
    FAILED,

    /**
     * 用户或管理员取消（终态）
     */
    CANCELLED;

    /**
     * 判断当前状态是否已进入不可逆终态。
     *
     * @return 处于终态返回 {@code true}
     */
    public boolean isTerminal() {
        return this == SUCCESS || this == PARTIAL_SUCCESS || this == FAILED || this == CANCELLED;
    }
}
