package io.github.atengk.solid.ext.taskcenter.session;

import java.time.Duration;

/**
 * 异步任务导入源文件上传会话存储契约（支持一步原子消费防双消费与归属/任务编码绑定）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public interface TaskUploadSessionStore {

    /**
     * 创建并持久化新的上传会话（初始状态 {@link TaskUploadSessionStatus#INIT}）。
     *
     * @param session 上传会话模型
     * @param ttl     会话有效时长
     */
    void create(TaskUploadSession session, Duration ttl);

    /**
     * 查询上传会话详情；不存在或已过期时返回 {@code null}。
     *
     * @param uploadToken 上传会话令牌
     * @return 上传会话或 {@code null}
     */
    TaskUploadSession get(String uploadToken);

    /**
     * 登记某个代理上传分片已成功落盘（强制校验 {@code INIT} 状态与归属关系）。
     *
     * @param uploadToken 上传会话令牌
     * @param partNumber  1-based 分片序号
     * @param tenantId    当前工作租户主键
     * @param userId      当前登录用户主键
     */
    void markPartUploaded(String uploadToken, int partNumber, long tenantId, long userId);

    /**
     * 在提交任务入口一步原子抢占上传会话（从 {@code INIT} 跃迁至 {@code CONSUMING}），
     * 严格校验归属 {@code tenantId}、{@code userId} 与 {@code taskCode} 一致性。
     *
     * @param uploadToken 上传会话令牌
     * @param tenantId    当前工作租户主键
     * @param userId      当前登录用户主键
     * @param taskCode    提交请求声明的任务编码
     * @return 抢占成功后的上传会话快照
     */
    TaskUploadSession tryAcquireConsume(String uploadToken, long tenantId, long userId, String taskCode);

    /**
     * 幂等抢占上传会话中止权限（不存在或已中止时安全返回 {@code null}，正在消费时抛出冲突异常）。
     *
     * @param uploadToken 上传会话令牌
     * @param tenantId    当前工作租户主键
     * @param userId      当前登录用户主键
     * @return 抢占成功待清理的会话快照；会话已不存在或已中止返回 {@code null}
     */
    TaskUploadSession tryAcquireAbort(String uploadToken, long tenantId, long userId);

    /**
     * 删除上传会话记录。
     *
     * @param uploadToken 上传会话令牌
     */
    void delete(String uploadToken);
}
