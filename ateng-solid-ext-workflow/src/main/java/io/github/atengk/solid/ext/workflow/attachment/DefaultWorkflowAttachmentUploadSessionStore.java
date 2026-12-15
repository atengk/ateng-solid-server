package io.github.atengk.solid.ext.workflow.attachment;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.workflow.api.result.ExtWorkflowResultCode;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;

import java.time.Duration;

/**
 * 审批附件自适应上传会话路由门面：Redis 可用时强制走分布式原子会话，
 * 仅在未配置或显式关闭 Redis 的单机/离线测试环境降级本地有界内存存储。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public class DefaultWorkflowAttachmentUploadSessionStore implements WorkflowAttachmentUploadSessionStore {

    private static final String REDIS_ENABLED_KEY = "ateng.boot.redis.enabled";

    private final ObjectProvider<Environment> environmentProvider;
    private final WorkflowAttachmentUploadSessionStore redisDelegate;
    private final InMemoryWorkflowAttachmentUploadSessionStore inMemoryStore =
            new InMemoryWorkflowAttachmentUploadSessionStore();

    /**
     * 构造附件上传会话存储路由门面。
     *
     * @param environmentProvider 环境配置提供器
     * @param redisDelegate       分布式 Redis 会话委托（未装配时可为 {@code null}）
     */
    public DefaultWorkflowAttachmentUploadSessionStore(
            ObjectProvider<Environment> environmentProvider,
            WorkflowAttachmentUploadSessionStore redisDelegate
    ) {
        this.environmentProvider = environmentProvider;
        this.redisDelegate = redisDelegate;
    }

    @Override
    public void create(WorkflowAttachmentUploadSession session, Duration ttl) {
        resolveDelegate().create(session, ttl);
    }

    @Override
    public WorkflowAttachmentUploadSession get(String uploadToken) {
        return resolveDelegate().get(uploadToken);
    }

    @Override
    public void markPartUploaded(String uploadToken, int partNumber, long tenantId, long uploaderId) {
        resolveDelegate().markPartUploaded(uploadToken, partNumber, tenantId, uploaderId);
    }

    @Override
    public WorkflowAttachmentUploadSession tryAcquireComplete(String uploadToken, long tenantId, long uploaderId) {
        return resolveDelegate().tryAcquireComplete(uploadToken, tenantId, uploaderId);
    }

    @Override
    public void delete(String uploadToken) {
        resolveDelegate().delete(uploadToken);
    }

    private WorkflowAttachmentUploadSessionStore resolveDelegate() {
        Environment env = environmentProvider != null ? environmentProvider.getIfAvailable() : null;
        boolean redisExplicitlyDisabled = env != null
                && Boolean.FALSE.equals(env.getProperty(REDIS_ENABLED_KEY, Boolean.class, Boolean.TRUE));
        if (redisExplicitlyDisabled) {
            return inMemoryStore;
        }
        if (redisDelegate == null) {
            if (env != null && (env.containsProperty("spring.data.redis.host")
                    || Boolean.TRUE.equals(env.getProperty(REDIS_ENABLED_KEY, Boolean.class, Boolean.FALSE)))) {
                throw new BusinessException(
                        ExtWorkflowResultCode.UPLOAD_SESSION_UNAVAILABLE,
                        "Redis 已配置或启用但审批附件分布式上传会话存储尚未就绪"
                );
            }
            return inMemoryStore;
        }
        return redisDelegate;
    }
}
