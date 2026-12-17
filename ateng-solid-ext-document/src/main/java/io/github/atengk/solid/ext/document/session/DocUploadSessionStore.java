package io.github.atengk.solid.ext.document.session;

import java.time.Duration;

/**
 * 大 PDF 上传会话原子状态机存储接口。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public interface DocUploadSessionStore {

    /**
     * 持久化新初始化上传会话并绑定 TTL。
     *
     * @param session 上传会话载体
     * @param ttl     过期窗口
     */
    void create(DocUploadSession session, Duration ttl);

    /**
     * 读取上传会话（不存在或过期返回 {@code null}）。
     *
     * @param uploadToken 会话令牌
     * @return 上传会话或 {@code null}
     */
    DocUploadSession get(String uploadToken);

    /**
     * 核验租户与操作人归属并登记已完成分片序号（仅 {@code INIT} 态允许）。
     *
     * @param uploadToken 会话令牌
     * @param partNumber  1-based 分片序号
     * @param tenantId    工作租户主键
     * @param userId      操作人用户主键
     */
    void markPartUploaded(String uploadToken, int partNumber, long tenantId, long userId);

    /**
     * 在首张页图定位时将已合并并通过安全校验的会话幂等标记为 {@code READY}。
     *
     * @param uploadToken      会话令牌
     * @param tenantId         工作租户主键
     * @param userId           操作人用户主键
     * @param verifiedFileSize 真实字节数
     * @param verifiedSha256   SHA-256 摘要
     * @param verifiedPageCount 总页数
     * @return 更新后的会话快照
     */
    DocUploadSession markReady(
            String uploadToken,
            long tenantId,
            long userId,
            long verifiedFileSize,
            String verifiedSha256,
            int verifiedPageCount
    );

    /**
     * 原子抢占会话执行最终治理或去密消费（仅允许从 {@code INIT} 或 {@code READY} 跃迁至 {@code CONSUMING}）。
     *
     * @param uploadToken 会话令牌
     * @param tenantId    工作租户主键
     * @param userId      操作人用户主键
     * @return 抢占成功的会话快照
     */
    DocUploadSession tryAcquireConsume(String uploadToken, long tenantId, long userId);

    /**
     * 删除上传会话。
     *
     * @param uploadToken 会话令牌
     */
    void delete(String uploadToken);
}
