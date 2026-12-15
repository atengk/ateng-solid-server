package io.github.atengk.solid.common.spi.task;

/**
 * 异步任务业务大类枚举（刻意不实现 {@code IBaseEnum}，防止停用或裁剪后污染纯内核静态枚举字典）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public enum AsyncTaskType {

    /**
     * 异步导入任务
     */
    IMPORT,

    /**
     * 异步导出任务
     */
    EXPORT,

    /**
     * 通用批处理任务
     */
    BATCH
}
