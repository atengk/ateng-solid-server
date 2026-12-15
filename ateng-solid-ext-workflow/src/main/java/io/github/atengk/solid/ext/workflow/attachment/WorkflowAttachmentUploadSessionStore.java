package io.github.atengk.solid.ext.workflow.attachment;

import java.time.Duration;

/**
 * 审批附件上传会话状态存储抽象（Redis 高可用原子 Lua 或离线单机内存兜底）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public interface WorkflowAttachmentUploadSessionStore {

    /**
     * 创建新的上传会话。
     *
     * @param session 上传会话模型
     * @param ttl     过期时长
     */
    void create(WorkflowAttachmentUploadSession session, Duration ttl);

    /**
     * 按令牌查询上传会话（已过期或不存在返回 {@code null}）。
     *
     * @param uploadToken 上传会话令牌
     * @return 上传会话或 {@code null}
     */
    WorkflowAttachmentUploadSession get(String uploadToken);

    /**
     * 登记指定分片已完成上传。
     *
     * @param uploadToken 上传会话令牌
     * @param partNumber  1-based 分片序号
     * @param tenantId    工作租户主键
     * @param uploaderId  上传人用户主键
     */
    void markPartUploaded(String uploadToken, int partNumber, long tenantId, long uploaderId);

    /**
     * 原子抢占上传会话进入 {@code upload-complete} 完成核验阶段（防并发重放与跨租户/跨人篡改）。
     *
     * @param uploadToken 上传会话令牌
     * @param tenantId    工作租户主键
     * @param uploaderId  上传人用户主键
     * @return 抢占成功后的上传会话快照
     */
    WorkflowAttachmentUploadSession tryAcquireComplete(String uploadToken, long tenantId, long uploaderId);

    /**
     * 删除上传会话。
     *
     * @param uploadToken 上传会话令牌
     */
    void delete(String uploadToken);
}
