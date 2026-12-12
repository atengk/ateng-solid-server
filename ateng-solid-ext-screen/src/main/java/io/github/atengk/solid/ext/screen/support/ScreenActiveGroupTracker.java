package io.github.atengk.solid.ext.screen.support;

import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 大屏活跃订阅群组索引跟踪器（兼顾本地无锁登记与可选分布式集合聚合）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
public class ScreenActiveGroupTracker {

    private static final String ACTIVE_GROUPS_KEY = "solid:ext:screen:active-groups";
    private static final Duration ACTIVE_INDEX_TTL = Duration.ofHours(24);
    private static final String SCREEN_GROUP_PREFIX = "screen:";

    private final Set<String> localGroups = ConcurrentHashMap.newKeySet();
    private final ScreenShareStateStore.KvBackend distributedBackend;

    /**
     * 构造纯本地内存跟踪器。
     */
    public ScreenActiveGroupTracker() {
        this(null);
    }

    /**
     * 构造支持可选分布式集合后端的活跃群组跟踪器。
     *
     * @param distributedBackend 可选共享键值后端（如 Redis 后端）
     */
    public ScreenActiveGroupTracker(ScreenShareStateStore.KvBackend distributedBackend) {
        this.distributedBackend = distributedBackend;
    }

    /**
     * 登记疑似或新加入观众的屏幕订阅群组。
     *
     * @param groupId 群组标识
     */
    public void track(String groupId) {
        if (!isValidScreenGroup(groupId)) {
            return;
        }
        String normalized = groupId.trim();
        localGroups.add(normalized);
        if (distributedBackend != null) {
            distributedBackend.addSetMember(ACTIVE_GROUPS_KEY, normalized, ACTIVE_INDEX_TTL);
        }
    }

    /**
     * 移出已无在线观众或已解散的屏幕群组。
     *
     * @param groupId 群组标识
     */
    public void untrack(String groupId) {
        if (!StringUtils.hasText(groupId)) {
            return;
        }
        String normalized = groupId.trim();
        localGroups.remove(normalized);
        if (distributedBackend != null) {
            distributedBackend.removeSetMember(ACTIVE_GROUPS_KEY, normalized);
        }
    }

    /**
     * 返回当前节点及可选集群缓存中的候选屏幕群组标识集合。
     *
     * @return 不可变候选群组集合（永不为 {@code null}）
     */
    public Set<String> listCandidateGroups() {
        Set<String> result = new LinkedHashSet<>(localGroups);
        if (distributedBackend != null) {
            Set<String> clusterGroups = distributedBackend.getSetMembers(ACTIVE_GROUPS_KEY);
            if (!CollectionUtils.isEmpty(clusterGroups)) {
                for (String group : clusterGroups) {
                    if (isValidScreenGroup(group)) {
                        result.add(group.trim());
                    }
                }
            }
        }
        return result.isEmpty() ? Collections.emptySet() : Collections.unmodifiableSet(result);
    }

    private static boolean isValidScreenGroup(String groupId) {
        return StringUtils.hasText(groupId) && groupId.trim().startsWith(SCREEN_GROUP_PREFIX);
    }
}
