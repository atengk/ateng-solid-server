package io.github.atengk.solid.common.spi.task;

/**
 * 异步任务写入提交模式枚举（刻意不实现 {@code IBaseEnum}，防止停用或裁剪后污染纯内核静态枚举字典）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public enum AsyncTaskCommitMode {

    /**
     * 按批次独立短事务提交合法行，允许部分成功并流式输出纠错文件
     */
    PARTIAL_COMMIT,

    /**
     * 整批校验全部通过后再统一落库
     */
    VALIDATE_ALL_FIRST,

    /**
     * 只读类任务（如大数据查询导出）
     */
    READ_ONLY
}
