package io.github.atengk.solid.ext.taskcenter.session;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.taskcenter.enums.ExtTaskCenterResultCode;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;

import java.time.Duration;

/**
 * 自适应上传会话存储路由门面：Redis 可用时强制走分布式原子会话并 Fail-Closed 抛 {@code 119017}，
 * 仅在未配置或显式关闭 Redis 的单机/离线测试环境降级有界内存存储。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public class DefaultTaskUploadSessionStore implements TaskUploadSessionStore {

    private static final String REDIS_ENABLED_KEY = "ateng.boot.redis.enabled";

    private final ObjectProvider<Environment> environmentProvider;
    private final TaskUploadSessionStore redisDelegate;
    private final InMemoryTaskUploadSessionStore inMemoryStore = new InMemoryTaskUploadSessionStore();

    /**
     * 构造上传会话存储路由门面。
     *
     * @param environmentProvider 环境配置提供者
     * @param redisDelegate       分布式 Redis 会话存储委托（未启用 Redis 时可为 {@code null}）
     */
    public DefaultTaskUploadSessionStore(
            ObjectProvider<Environment> environmentProvider,
            TaskUploadSessionStore redisDelegate
    ) {
        this.environmentProvider = environmentProvider;
        this.redisDelegate = redisDelegate;
    }

    @Override
    public void create(TaskUploadSession session, Duration ttl) {
        resolveDelegate().create(session, ttl);
    }

    @Override
    public TaskUploadSession get(String uploadToken) {
        return resolveDelegate().get(uploadToken);
    }

    @Override
    public void markPartUploaded(String uploadToken, int partNumber, long tenantId, long userId) {
        resolveDelegate().markPartUploaded(uploadToken, partNumber, tenantId, userId);
    }

    @Override
    public TaskUploadSession tryAcquireConsume(String uploadToken, long tenantId, long userId, String taskCode) {
        return resolveDelegate().tryAcquireConsume(uploadToken, tenantId, userId, taskCode);
    }

    @Override
    public TaskUploadSession tryAcquireAbort(String uploadToken, long tenantId, long userId) {
        return resolveDelegate().tryAcquireAbort(uploadToken, tenantId, userId);
    }

    @Override
    public void delete(String uploadToken) {
        resolveDelegate().delete(uploadToken);
    }

    private TaskUploadSessionStore resolveDelegate() {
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
                        ExtTaskCenterResultCode.TASK_UPLOAD_SESSION_STORE_UNAVAILABLE,
                        "Redis 已配置或启用但分布式上传会话存储尚未就绪"
                );
            }
            return inMemoryStore;
        }
        return redisDelegate;
    }
}
