package io.github.atengk.solid.ext.document.session;

/**
 * 大 PDF 治理上传会话生命周期状态枚举（不实现 {@code IBaseEnum}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum DocUploadSessionStatus {

    /**
     * 已初始化等待分片或单文件传输
     */
    INIT,

    /**
     * 已在首张单页底图拉取时完成一次分片合并与 8KB/50 页安全收敛（等待正式治理提交）
     */
    READY,

    /**
     * 已被治理或去密请求原子抢占消费中（防并发双花）
     */
    CONSUMING
}
