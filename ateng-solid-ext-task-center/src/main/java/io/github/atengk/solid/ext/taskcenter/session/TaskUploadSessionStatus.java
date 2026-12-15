package io.github.atengk.solid.ext.taskcenter.session;

/**
 * 异步任务导入源文件上传会话状态枚举。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public enum TaskUploadSessionStatus {

    /**
     * 初始化就绪，正在等待上传与提交消费
     */
    INIT,

    /**
     * 已被任务提交一步原子抢占消费中，禁止并发二次消费或继续传片
     */
    CONSUMING,

    /**
     * 已被用户主动中止清理
     */
    ABORTED
}
