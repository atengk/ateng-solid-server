package io.github.atengk.solid.ext.file.session;

/**
 * 上传会话状态机枚举。
 *
 * @author Ateng
 * @since 2026-12-04
 */
public enum FileUploadSessionStatus {

    /**
     * 初始化完成，等待直传或代理分片上传
     */
    UPLOADING,

    /**
     * 已由 confirm 接口原子抢占进入合并与安全校验阶段
     */
    CONFIRMING,

    /**
     * 已确认入库并清理会话
     */
    COMPLETED,

    /**
     * 已主动中止或因安全闸失败销毁
     */
    ABORTED
}
