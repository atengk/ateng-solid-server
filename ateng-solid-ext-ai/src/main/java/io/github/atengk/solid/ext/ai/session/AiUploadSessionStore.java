package io.github.atengk.solid.ext.ai.session;

import java.time.Duration;

/**
 * 知识库文档三模上传会话原子状态机存储接口。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public interface AiUploadSessionStore {

    /**
     * 持久化新建上传会话并绑定过期时间。
     *
     * @param session 上传会话对象
     * @param ttl     过期窗口
     */
    void create(AiUploadSession session, Duration ttl);

    /**
     * 读取上传会话（不存在或过期返回 {@code null}）。
     *
     * @param uploadToken 会话令牌
     * @return 会话对象或 {@code null}
     */
    AiUploadSession get(String uploadToken);

    /**
     * 核验租户、知识库与操作人归属并登记已完成分片序号（仅 {@code INIT} 态允许）。
     *
     * @param uploadToken 会话令牌
     * @param partNumber  1-based 分片序号
     * @param tenantId    工作租户主键
     * @param kbId        知识库主键
     * @param userId      操作人用户主键
     */
    void markPartUploaded(String uploadToken, int partNumber, long tenantId, long kbId, long userId);

    /**
     * 核验所有权并原子抢占会话进入 {@code CONSUMING} 态（防并发重放二次提交）。
     *
     * @param uploadToken 会话令牌
     * @param tenantId    工作租户主键
     * @param kbId        知识库主键
     * @param userId      操作人用户主键
     * @return 抢占成功的会话快照
     */
    AiUploadSession tryAcquireConsume(String uploadToken, long tenantId, long kbId, long userId);

    /**
     * 删除上传会话。
     *
     * @param uploadToken 会话令牌
     */
    void delete(String uploadToken);
}
