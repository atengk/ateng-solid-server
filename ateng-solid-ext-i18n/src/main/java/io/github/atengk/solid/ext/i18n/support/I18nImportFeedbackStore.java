package io.github.atengk.solid.ext.i18n.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.util.IdUtil;
import io.github.atengk.solid.ext.i18n.enums.ExtI18nResultCode;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;

/**
 * {@code ext-i18n} Excel 导入错误标红批注工作簿暂存器（优先共享 Redis TTL=15m，无 Redis 自动降级本地有界 LRU），
 * 强制执行操作人与工作租户归属先验校验，绝不依赖 {@code jakarta.servlet}。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class I18nImportFeedbackStore {

    private static final Logger log = LoggerFactory.getLogger(I18nImportFeedbackStore.class);

    /**
     * 批注文件最大允许暂存体积（8MB）
     */
    public static final int MAX_FEEDBACK_BYTES = 8 * 1024 * 1024;

    /**
     * 无 Redis 场景下本地有界暂存最大条目上限
     */
    public static final int MAX_LOCAL_ENTRIES = 50;

    private static final Duration DEFAULT_TTL = Duration.ofMinutes(15);
    private static final String META_KEY_SUFFIX = "excel:feedback:meta:";
    private static final String BIN_KEY_SUFFIX = "excel:feedback:bin:";
    private static final Pattern SAFE_TOKEN_PATTERN = Pattern.compile("^[a-zA-Z0-9_-]{16,64}$");

    private final ObjectProvider<StringRedisTemplate> redisTemplateProvider;
    private final ObjectMapper objectMapper;
    private final String keyPrefix;

    private final ConcurrentHashMap<String, LocalFeedbackEntry> localStore = new ConcurrentHashMap<>();
    private final LinkedHashSet<String> localOrder = new LinkedHashSet<>();
    private final ReentrantLock localLock = new ReentrantLock();

    /**
     * 构建多语言导入批注暂存器。
     *
     * @param redisTemplateProvider Redis 字符串模板提供器
     * @param objectMapper          JSON 序列化器
     * @param environment           环境配置（用于推导命名空间前缀）
     */
    public I18nImportFeedbackStore(
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            ObjectMapper objectMapper,
            Environment environment
    ) {
        this.redisTemplateProvider = redisTemplateProvider;
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
        String configuredPrefix = environment != null
                ? environment.getProperty("ateng.boot.i18n.cache.redis-key-prefix")
                : null;
        if (!StringUtils.hasText(configuredPrefix)) {
            configuredPrefix = "solid:i18n:";
        }
        String trimmed = configuredPrefix.trim();
        this.keyPrefix = trimmed.endsWith(":") ? trimmed : trimmed + ":";
    }

    /**
     * 暂存标红批注工作簿并返回 32 位访问令牌。
     *
     * @param tenantId       生效工作租户主键
     * @param operatorUserId 操作人用户主键
     * @param filename       建议下载文件名
     * @param content        工作簿字节数组
     * @return 32 位安全令牌
     */
    public String save(Long tenantId, Long operatorUserId, String filename, byte[] content) {
        if (tenantId == null || operatorUserId == null) {
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "缺失批注暂存归属身份信息");
        }
        if (content == null || content.length == 0) {
            throw new BusinessException(ExtI18nResultCode.INVALID_IMPORT_PAYLOAD, "错误批注文件生成结果为空");
        }
        if (content.length > MAX_FEEDBACK_BYTES) {
            throw new BusinessException(ExtI18nResultCode.IMPORT_LIMIT_EXCEEDED, "错误批注文件体积超出 8MB 暂存上限");
        }

        String token = IdUtil.fastSimpleUUID();
        String normalizedFilename = StringUtils.hasText(filename) ? filename.trim() : "多语言词条导入错误批注.xlsx";
        FeedbackMeta meta = new FeedbackMeta(tenantId, operatorUserId, normalizedFilename);

        StringRedisTemplate redis = redisTemplateProvider != null ? redisTemplateProvider.getIfAvailable() : null;
        if (redis != null) {
            try {
                String encodedBin = Base64.getEncoder().encodeToString(content);
                String metaJson = objectMapper.writeValueAsString(meta);
                redis.opsForValue().set(buildBinKey(token), encodedBin, DEFAULT_TTL);
                redis.opsForValue().set(buildMetaKey(token), metaJson, DEFAULT_TTL);
                return token;
            } catch (Exception ex) {
                log.warn("写入多语言导入批注 Redis 失败，降级本地有界存储: token={}", token, ex);
            }
        }

        saveLocal(token, meta, content, Instant.now().plus(DEFAULT_TTL));
        return token;
    }

    /**
     * 按令牌加载错误批注工作簿（先验归属权限，越权抛 {@code 403}，缺失或过期抛 {@code 404}）。
     *
     * @param token             批注访问令牌
     * @param effectiveTenantId 当前生效工作租户主键
     * @param currentUserId     当前登录用户主键
     * @return 批注下载载体
     */
    public FeedbackFile load(String token, Long effectiveTenantId, Long currentUserId) {
        if (!StringUtils.hasText(token) || !SAFE_TOKEN_PATTERN.matcher(token.trim()).matches()) {
            throw new BusinessException(CommonResultCode.NOT_FOUND, "批注文件已过期或不存在，请重新执行导入");
        }
        String normalizedToken = token.trim();

        StringRedisTemplate redis = redisTemplateProvider != null ? redisTemplateProvider.getIfAvailable() : null;
        if (redis != null) {
            FeedbackMeta redisMeta = readMetaFromRedis(redis, normalizedToken);
            if (redisMeta != null) {
                assertOwnership(redisMeta, effectiveTenantId, currentUserId);
                byte[] bytes = readBinFromRedis(redis, normalizedToken);
                if (bytes == null || bytes.length == 0) {
                    throw new BusinessException(CommonResultCode.NOT_FOUND, "批注文件已过期或不存在，请重新执行导入");
                }
                return new FeedbackFile(redisMeta.getFilename(), bytes);
            }
        }

        LocalFeedbackEntry local = loadLocalEntry(normalizedToken);
        if (local == null || local.meta() == null || local.content() == null || local.content().length == 0) {
            throw new BusinessException(CommonResultCode.NOT_FOUND, "批注文件已过期或不存在，请重新执行导入");
        }
        assertOwnership(local.meta(), effectiveTenantId, currentUserId);
        return new FeedbackFile(local.meta().getFilename(), local.content().clone());
    }

    /**
     * 返回当前本地暂存有效条目数量（测试与诊断用）。
     *
     * @return 本地未过期条目数
     */
    public int localSize() {
        localLock.lock();
        try {
            evictExpiredLocked(Instant.now());
            return localStore.size();
        } finally {
            localLock.unlock();
        }
    }

    private String buildMetaKey(String token) {
        return keyPrefix + META_KEY_SUFFIX + token;
    }

    private String buildBinKey(String token) {
        return keyPrefix + BIN_KEY_SUFFIX + token;
    }

    private FeedbackMeta readMetaFromRedis(StringRedisTemplate redis, String token) {
        try {
            String raw = redis.opsForValue().get(buildMetaKey(token));
            if (!StringUtils.hasText(raw)) {
                return null;
            }
            return objectMapper.readValue(raw, FeedbackMeta.class);
        } catch (Exception ex) {
            log.warn("读取 Redis 多语言批注元数据失败: token={}", token, ex);
            return null;
        }
    }

    private byte[] readBinFromRedis(StringRedisTemplate redis, String token) {
        try {
            String encoded = redis.opsForValue().get(buildBinKey(token));
            if (!StringUtils.hasText(encoded)) {
                return null;
            }
            return Base64.getDecoder().decode(encoded);
        } catch (Exception ex) {
            log.warn("读取 Redis 多语言批注内容失败: token={}", token, ex);
            return null;
        }
    }

    private static void assertOwnership(FeedbackMeta meta, Long effectiveTenantId, Long currentUserId) {
        if (!Objects.equals(meta.getTenantId(), effectiveTenantId)
                || !Objects.equals(meta.getOperatorUserId(), currentUserId)) {
            throw new BusinessException(CommonResultCode.FORBIDDEN, "无权下载他人或其他租户的导入批注文件");
        }
    }

    private void saveLocal(String token, FeedbackMeta meta, byte[] content, Instant expiresAt) {
        Instant now = Instant.now();
        byte[] copy = content.clone();
        localLock.lock();
        try {
            evictExpiredLocked(now);
            while (localStore.size() >= MAX_LOCAL_ENTRIES && evictOldestLocked()) {
                // 按写入顺序淘汰最老条目
            }
            localStore.put(token, new LocalFeedbackEntry(meta, copy, expiresAt));
            localOrder.remove(token);
            localOrder.add(token);
        } finally {
            localLock.unlock();
        }
    }

    private LocalFeedbackEntry loadLocalEntry(String token) {
        Instant now = Instant.now();
        localLock.lock();
        try {
            LocalFeedbackEntry entry = localStore.get(token);
            if (entry == null) {
                return null;
            }
            if (entry.isExpired(now)) {
                localStore.remove(token);
                localOrder.remove(token);
                return null;
            }
            localOrder.remove(token);
            localOrder.add(token);
            return entry;
        } finally {
            localLock.unlock();
        }
    }

    private void evictExpiredLocked(Instant now) {
        Iterator<Map.Entry<String, LocalFeedbackEntry>> it = localStore.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, LocalFeedbackEntry> entry = it.next();
            if (entry.getValue().isExpired(now)) {
                it.remove();
                localOrder.remove(entry.getKey());
            }
        }
    }

    private boolean evictOldestLocked() {
        Iterator<String> it = localOrder.iterator();
        if (!it.hasNext()) {
            return false;
        }
        String oldest = it.next();
        it.remove();
        localStore.remove(oldest);
        return true;
    }

    /**
     * 已校验归属的批注文件下载载荷。
     *
     * @param filename 下载文件名
     * @param content  Excel 二进制字节数组
     */
    public record FeedbackFile(String filename, byte[] content) {
    }

    private record LocalFeedbackEntry(FeedbackMeta meta, byte[] content, Instant expiresAt) {
        private boolean isExpired(Instant now) {
            return !expiresAt.isAfter(now);
        }
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    static class FeedbackMeta {
        private Long tenantId;
        private Long operatorUserId;
        private String filename;
    }
}
