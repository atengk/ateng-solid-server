package io.github.atengk.solid.ext.file.session;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.file.enums.ExtFileResultCode;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;

/**
 * 自适应高可用上传会话存储门面：Redis 启用时强制路由至 {@link RedisFileUploadSessionStore}（故障严格 Fail-Closed 抛 {@code 110008}），
 * 仅在显式关闭或未装配 Redis 基础设施时启用有界内存会话存储。
 *
 * @author Ateng
 * @since 2026-12-04
 */
public class DefaultFileUploadSessionStore implements FileUploadSessionStore {

    private static final String REDIS_ENABLED_KEY = "ateng.boot.redis.enabled";

    private final ObjectProvider<Environment> environmentProvider;
    private final ObjectProvider<StringRedisTemplate> stringRedisTemplateProvider;
    private final ObjectMapper objectMapper;
    private final InMemoryFileUploadSessionStore inMemoryStore = new InMemoryFileUploadSessionStore();

    /**
     * 构造上传会话存储路由门面。
     *
     * @param environmentProvider         环境配置提供者
     * @param stringRedisTemplateProvider Redis 模板提供者
     * @param objectMapper                JSON 序列化器
     */
    public DefaultFileUploadSessionStore(
            ObjectProvider<Environment> environmentProvider,
            ObjectProvider<StringRedisTemplate> stringRedisTemplateProvider,
            ObjectMapper objectMapper
    ) {
        this.environmentProvider = environmentProvider;
        this.stringRedisTemplateProvider = stringRedisTemplateProvider;
        this.objectMapper = objectMapper;
    }

    @Override
    public void create(FileUploadSession session, Duration ttl) {
        resolveDelegate().create(session, ttl);
    }

    @Override
    public FileUploadSession get(String uploadToken) {
        return resolveDelegate().get(uploadToken);
    }

    @Override
    public void markPartUploaded(String uploadToken, int partNumber, long tenantId, long userId) {
        resolveDelegate().markPartUploaded(uploadToken, partNumber, tenantId, userId);
    }

    @Override
    public FileUploadSession tryAcquireConfirm(String uploadToken, long tenantId, long userId) {
        return resolveDelegate().tryAcquireConfirm(uploadToken, tenantId, userId);
    }

    @Override
    public FileUploadSession tryAcquireAbort(String uploadToken, long tenantId, long userId) {
        return resolveDelegate().tryAcquireAbort(uploadToken, tenantId, userId);
    }

    @Override
    public void markCompleted(String uploadToken) {
        resolveDelegate().markCompleted(uploadToken);
    }

    @Override
    public void delete(String uploadToken) {
        resolveDelegate().delete(uploadToken);
    }

    private FileUploadSessionStore resolveDelegate() {
        Environment env = environmentProvider != null ? environmentProvider.getIfAvailable() : null;
        boolean redisExplicitlyDisabled = env != null
                && Boolean.FALSE.equals(env.getProperty(REDIS_ENABLED_KEY, Boolean.class, Boolean.TRUE));
        if (redisExplicitlyDisabled) {
            return inMemoryStore;
        }
        StringRedisTemplate redisTemplate = stringRedisTemplateProvider != null
                ? stringRedisTemplateProvider.getIfAvailable()
                : null;
        if (redisTemplate == null) {
            // 仅当环境未配置 Redis（如纯内存离线测试）时退回内存；若显式配置了 Redis Host 却未装配模板则 Fail-Closed
            if (env != null && (env.containsProperty("spring.data.redis.host")
                    || Boolean.TRUE.equals(env.getProperty(REDIS_ENABLED_KEY, Boolean.class, Boolean.FALSE)))) {
                throw new BusinessException(ExtFileResultCode.FILE_STORAGE_UNAVAILABLE, "Redis 已启用但会话客户端未就绪");
            }
            return inMemoryStore;
        }
        return new RedisFileUploadSessionStore(redisTemplate, objectMapper);
    }
}
