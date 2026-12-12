package io.github.atengk.solid.ext.screen.support;

import io.github.atengk.boot.core.util.DigestUtil;
import io.github.atengk.boot.core.util.JsonUtil;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 受控投屏分享状态存储（{@code shareAccessToken} 有界双级键索引与口令防爆破连续失败计数）。
 * <p>
 * 存在分布式 {@link KvBackend} 时依托 Redis 实现跨副本即时驱逐与共享计数；
 * 未接入 Redis 时平滑回落有界内存映射。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-12
 */
public class ScreenShareStateStore {

    private static final String ACCESS_PREFIX = "solid:ext:screen:share:access:";
    private static final String SHARE_TOKENS_PREFIX = "solid:ext:screen:share:tokens:";
    private static final String FAIL_COUNT_PREFIX = "solid:ext:screen:share:fail:";
    private static final String LOCK_PREFIX = "solid:ext:screen:share:lock:";
    private static final String ACCESS_TOKEN_PREFIX = "sat_";
    private static final int MAX_LOCAL_ENTRIES = 10_000;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final KvBackend backend;
    private final Clock clock;

    /**
     * 基于内存后端构造状态存储（单测与无 Redis 环境兜底）。
     *
     * @param clock 时钟实例
     */
    public ScreenShareStateStore(Clock clock) {
        this(new InMemoryKvBackend(clock), clock);
    }

    /**
     * 使用可选后端构造状态存储（由自动装配根据 Redis 存在性选择后端）。
     *
     * @param backend 键值存储后端
     * @param clock   时钟实例
     */
    public ScreenShareStateStore(KvBackend backend, Clock clock) {
        this.clock = clock != null ? clock : Clock.systemDefaultZone();
        this.backend = backend != null ? backend : new InMemoryKvBackend(this.clock);
    }

    /**
     * 生成高熵 {@code sat_} 只读访问令牌并同步登记 {@code shareId -> tokenHashes} 反向索引。
     *
     * @param shareId          分享主键
     * @param screenId         大屏主键
     * @param tenantId         锁定所属租户主键
     * @param publishedVersion 当前已发布版本号
     * @param ttl              有效期
     * @return 原始 {@code sat_} 只读访问令牌
     */
    public String issueAccessToken(
            Long shareId,
            Long screenId,
            Long tenantId,
            Integer publishedVersion,
            Duration ttl
    ) {
        long ttlSeconds = Math.max(1L, ttl != null ? ttl.getSeconds() : 7200L);
        byte[] randomBytes = new byte[32];
        SECURE_RANDOM.nextBytes(randomBytes);
        String rawToken = ACCESS_TOKEN_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
        String tokenHash = DigestUtil.sha256Hex(rawToken);
        long expiresAt = clock.instant().toEpochMilli() + ttlSeconds * 1000L;

        ScreenShareAccessGrant grant = new ScreenShareAccessGrant(
                shareId,
                screenId,
                tenantId,
                publishedVersion,
                expiresAt
        );
        Duration effectiveTtl = Duration.ofSeconds(ttlSeconds);
        backend.setValue(ACCESS_PREFIX + tokenHash, JsonUtil.toJsonString(grant), effectiveTtl);
        backend.addSetMember(SHARE_TOKENS_PREFIX + shareId, tokenHash, effectiveTtl.plusMinutes(5));
        return rawToken;
    }

    /**
     * 解析并校验 {@code X-Screen-Share-Token} 访问凭证。
     *
     * @param rawAccessToken 原始只读访问凭证
     * @return 有效授权载荷；缺失、无效或过期时返回 {@code null}
     */
    public ScreenShareAccessGrant findAccessGrant(String rawAccessToken) {
        String trimmed = ScreenContextSupport.trimToNull(rawAccessToken);
        if (trimmed == null || !trimmed.startsWith(ACCESS_TOKEN_PREFIX)) {
            return null;
        }
        String tokenHash = DigestUtil.sha256Hex(trimmed);
        String json = backend.getValue(ACCESS_PREFIX + tokenHash);
        if (!StringUtils.hasText(json)) {
            return null;
        }
        try {
            ScreenShareAccessGrant grant = JsonUtil.parseObject(json, ScreenShareAccessGrant.class);
            if (grant == null || grant.expiresAtEpochMs() <= clock.instant().toEpochMilli()) {
                return null;
            }
            return grant;
        } catch (Exception ex) {
            return null;
        }
    }

    /**
     * 依据反向索引批量驱逐指定分享名下全部历史只读访问凭证。
     *
     * @param shareIds 分享主键集合
     */
    public void evictByShareIds(Collection<Long> shareIds) {
        if (CollectionUtils.isEmpty(shareIds)) {
            return;
        }
        for (Long shareId : shareIds) {
            if (shareId == null) {
                continue;
            }
            String reverseKey = SHARE_TOKENS_PREFIX + shareId;
            Set<String> tokenHashes = backend.getSetMembers(reverseKey);
            if (!CollectionUtils.isEmpty(tokenHashes)) {
                for (String tokenHash : tokenHashes) {
                    backend.deleteKey(ACCESS_PREFIX + tokenHash);
                }
            }
            backend.deleteKey(reverseKey);
        }
    }

    /**
     * 判断指定 {@code shareId + clientIp} 当前是否处于口令防爆破锁定状态。
     *
     * @param shareId  分享主键
     * @param clientIp 客户端来源 IP
     * @return 已锁定返回 {@code true}
     */
    public boolean isPasscodeLocked(Long shareId, String clientIp) {
        String scope = buildRateLimitScope(shareId, clientIp);
        return StringUtils.hasText(backend.getValue(LOCK_PREFIX + scope));
    }

    /**
     * 记录一次查看口令验证失败并在达到连续上限时写入临时锁。
     *
     * @param shareId     分享主键
     * @param clientIp    客户端来源 IP
     * @param maxAttempts 允许连续失败上限
     * @param lockMinutes 锁定时长（分钟）
     * @return 若本次触发或已处于锁定状态返回 {@code true}
     */
    public boolean recordPasscodeFailure(Long shareId, String clientIp, int maxAttempts, int lockMinutes) {
        int safeMax = Math.max(1, maxAttempts);
        Duration lockDuration = Duration.ofMinutes(Math.max(1, lockMinutes));
        String scope = buildRateLimitScope(shareId, clientIp);
        long count = backend.incrementWithTtl(FAIL_COUNT_PREFIX + scope, lockDuration);
        if (count >= safeMax) {
            backend.setValue(LOCK_PREFIX + scope, "1", lockDuration);
            backend.deleteKey(FAIL_COUNT_PREFIX + scope);
            return true;
        }
        return false;
    }

    /**
     * 口令校验成功后清除同来源 IP 的连续失败计数。
     *
     * @param shareId  分享主键
     * @param clientIp 客户端来源 IP
     */
    public void clearPasscodeFailures(Long shareId, String clientIp) {
        String scope = buildRateLimitScope(shareId, clientIp);
        backend.deleteKey(FAIL_COUNT_PREFIX + scope);
        backend.deleteKey(LOCK_PREFIX + scope);
    }

    private static String buildRateLimitScope(Long shareId, String clientIp) {
        String safeIp = StringUtils.hasText(clientIp) ? clientIp.trim() : "unknown";
        String ipHash = DigestUtil.sha256Hex(safeIp.getBytes(StandardCharsets.UTF_8)).substring(0, 16);
        return shareId + ":" + ipHash;
    }

    /**
     * 状态存取后端抽象，隔离 Redis 与单机内存实现。
     *
     * @author Ateng
     * @since 2026-12-12
     */
    public interface KvBackend {

        String getValue(String key);

        void setValue(String key, String value, Duration ttl);

        void deleteKey(String key);

        void addSetMember(String setKey, String member, Duration ttl);

        void removeSetMember(String setKey, String member);

        Set<String> getSetMembers(String setKey);

        long incrementWithTtl(String key, Duration ttl);
    }

    private static final class InMemoryKvBackend implements KvBackend {

        private final Clock clock;
        private final ConcurrentHashMap<String, ExpiringEntry> values = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<String, ExpiringSetEntry> sets = new ConcurrentHashMap<>();

        private InMemoryKvBackend(Clock clock) {
            this.clock = clock != null ? clock : Clock.systemDefaultZone();
        }

        @Override
        public String getValue(String key) {
            ExpiringEntry entry = values.get(key);
            if (entry == null) {
                return null;
            }
            if (entry.expiresAt() <= clock.instant().toEpochMilli()) {
                values.remove(key, entry);
                return null;
            }
            return entry.value();
        }

        @Override
        public void setValue(String key, String value, Duration ttl) {
            evictIfOversized();
            long expiresAt = clock.instant().toEpochMilli() + Math.max(1L, ttl.toMillis());
            values.put(key, new ExpiringEntry(value, expiresAt));
        }

        @Override
        public void deleteKey(String key) {
            values.remove(key);
            sets.remove(key);
        }

        @Override
        public void addSetMember(String setKey, String member, Duration ttl) {
            evictIfOversized();
            long expiresAt = clock.instant().toEpochMilli() + Math.max(1L, ttl.toMillis());
            sets.compute(setKey, (k, existing) -> {
                long now = clock.instant().toEpochMilli();
                Set<String> set = (existing != null && existing.expiresAt() > now)
                        ? existing.members()
                        : ConcurrentHashMap.newKeySet();
                set.add(member);
                long maxExpiry = existing != null && existing.expiresAt() > expiresAt
                        ? existing.expiresAt()
                        : expiresAt;
                return new ExpiringSetEntry(set, maxExpiry);
            });
        }

        @Override
        public void removeSetMember(String setKey, String member) {
            ExpiringSetEntry entry = sets.get(setKey);
            if (entry != null) {
                entry.members().remove(member);
            }
        }

        @Override
        public Set<String> getSetMembers(String setKey) {
            ExpiringSetEntry entry = sets.get(setKey);
            if (entry == null) {
                return Collections.emptySet();
            }
            if (entry.expiresAt() <= clock.instant().toEpochMilli()) {
                sets.remove(setKey, entry);
                return Collections.emptySet();
            }
            return new LinkedHashSet<>(entry.members());
        }

        @Override
        public synchronized long incrementWithTtl(String key, Duration ttl) {
            evictIfOversized();
            long now = clock.instant().toEpochMilli();
            ExpiringEntry current = values.get(key);
            long nextVal = 1L;
            long expiresAt = now + Math.max(1L, ttl.toMillis());
            if (current != null && current.expiresAt() > now) {
                try {
                    nextVal = Long.parseLong(current.value()) + 1L;
                    expiresAt = current.expiresAt();
                } catch (NumberFormatException ignored) {
                    nextVal = 1L;
                }
            }
            values.put(key, new ExpiringEntry(String.valueOf(nextVal), expiresAt));
            return nextVal;
        }

        private void evictIfOversized() {
            if (values.size() < MAX_LOCAL_ENTRIES && sets.size() < MAX_LOCAL_ENTRIES) {
                return;
            }
            long now = clock.instant().toEpochMilli();
            values.entrySet().removeIf(e -> e.getValue().expiresAt() <= now);
            sets.entrySet().removeIf(e -> e.getValue().expiresAt() <= now);
            if (values.size() >= MAX_LOCAL_ENTRIES) {
                values.clear();
            }
            if (sets.size() >= MAX_LOCAL_ENTRIES) {
                sets.clear();
            }
        }

        private record ExpiringEntry(String value, long expiresAt) {
        }

        private record ExpiringSetEntry(Set<String> members, long expiresAt) {
        }
    }
}
