package io.github.atengk.solid.ext.file.session;

import java.time.Duration;

/**
 * 上传会话高可用存储契约接口，支持原子确认抢占、分片登记与主动中止锁定。
 *
 * @author Ateng
 * @since 2026-12-04
 */
public interface FileUploadSessionStore {

    /**
     * 创建并持久化上传会话。
     *
     * @param session 上传会话载体
     * @param ttl     过期时长
     */
    void create(FileUploadSession session, Duration ttl);

    /**
     * 按令牌读取当前未过期的上传会话（不存在或已过期返回 {@code null}）。
     *
     * @param uploadToken 上传会话令牌
     * @return 上传会话或 {@code null}
     */
    FileUploadSession get(String uploadToken);

    /**
     * 在服务端代理模式下校验归属与状态后登记已成功落盘的分片序号。
     *
     * @param uploadToken 上传会话令牌
     * @param partNumber  1-based 分片序号
     * @param tenantId    当前工作租户主键
     * @param userId      当前操作人主键
     */
    void markPartUploaded(String uploadToken, int partNumber, long tenantId, long userId);

    /**
     * 原子校验租户/操作人归属并将会话由 {@code UPLOADING} 抢占为 {@code CONFIRMING}。
     *
     * @param uploadToken 上传会话令牌
     * @param tenantId    当前工作租户主键
     * @param userId      当前操作人主键
     * @return 抢占成功时的会话快照
     */
    FileUploadSession tryAcquireConfirm(String uploadToken, long tenantId, long userId);

    /**
     * 原子校验租户/操作人归属并将会话抢占为 {@code ABORTED}。
     *
     * @param uploadToken 上传会话令牌
     * @param tenantId    当前工作租户主键
     * @param userId      当前操作人主键
     * @return 抢占成功时的会话快照
     */
    FileUploadSession tryAcquireAbort(String uploadToken, long tenantId, long userId);

    /**
     * 标记上传会话已确认入库并移除。
     *
     * @param uploadToken 上传会话令牌
     */
    void markCompleted(String uploadToken);

    /**
     * 销毁上传会话。
     *
     * @param uploadToken 上传会话令牌
     */
    void delete(String uploadToken);
}
