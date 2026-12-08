package io.github.atengk.solid.ext.auth.social.auth.store;

import io.github.atengk.boot.social.support.SocialRandomUtil;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.Duration;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 非生产环境无 Redis 时的有界单机内存社交票据降级存储（原子删除消费 + 容量上限保护）。
 *
 * @author Ateng
 * @since 2026-12-08
 */
public class InMemorySocialTicketStore implements SocialTicketStore {

    private static final int DEFAULT_MAX_ENTRIES = 10000;
    private static final Duration DEFAULT_LOGIN_TTL = Duration.ofSeconds(60);
    private static final Duration DEFAULT_BIND_TTL = Duration.ofSeconds(600);

    private final Clock clock;
    private final int maxEntries;
    private final Map<String, TicketEntry<SocialLoginTicketPayload>> loginTickets = new ConcurrentHashMap<>();
    private final Map<String, TicketEntry<SocialBindTicketPayload>> bindTickets = new ConcurrentHashMap<>();

    /**
     * 使用默认 UTC 时钟与默认上限构造内存票据存储。
     */
    public InMemorySocialTicketStore() {
        this(Clock.systemUTC(), DEFAULT_MAX_ENTRIES);
    }

    /**
     * 构造受控时钟与上限的内存票据存储。
     *
     * @param clock      时间源
     * @param maxEntries 单类票据最大缓存在途条目数（须大于等于 1）
     */
    public InMemorySocialTicketStore(Clock clock, int maxEntries) {
        if (maxEntries < 1) {
            throw new IllegalArgumentException("maxEntries 必须大于等于 1");
        }
        this.clock = clock != null ? clock : Clock.systemUTC();
        this.maxEntries = maxEntries;
    }

    @Override
    public String issueLoginTicket(SocialLoginTicketPayload payload, Duration ttl) {
        if (payload == null) {
            throw new IllegalArgumentException("socialLoginTicket 载荷不能为空");
        }
        Duration effectiveTtl = ttl != null ? ttl : DEFAULT_LOGIN_TTL;
        return storeEntry(loginTickets, payload, effectiveTtl);
    }

    @Override
    public SocialLoginTicketPayload consumeLoginTicket(String ticket) {
        return consumeEntry(loginTickets, ticket);
    }

    @Override
    public String issueBindTicket(SocialBindTicketPayload payload, Duration ttl) {
        if (payload == null) {
            throw new IllegalArgumentException("socialBindTicket 载荷不能为空");
        }
        Duration effectiveTtl = ttl != null ? ttl : DEFAULT_BIND_TTL;
        return storeEntry(bindTickets, payload, effectiveTtl);
    }

    @Override
    public SocialBindTicketPayload consumeBindTicket(String ticket) {
        return consumeEntry(bindTickets, ticket);
    }

    private <T> String storeEntry(Map<String, TicketEntry<T>> store, T payload, Duration ttl) {
        long now = clock.millis();
        purgeExpired(store, now);
        enforceCapacity(store);

        long ttlMillis = Math.max(1000L, ttl.toMillis());
        String token = SocialRandomUtil.generateSecureToken();
        store.put(token, new TicketEntry<>(payload, now + ttlMillis, now));
        return token;
    }

    private <T> T consumeEntry(Map<String, TicketEntry<T>> store, String ticket) {
        if (!StringUtils.hasText(ticket)) {
            return null;
        }
        TicketEntry<T> removed = store.remove(ticket.trim());
        if (removed == null || clock.millis() > removed.expiresAtMillis()) {
            return null;
        }
        return removed.payload();
    }

    private static <T> void purgeExpired(Map<String, TicketEntry<T>> store, long now) {
        Iterator<Map.Entry<String, TicketEntry<T>>> iterator = store.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<String, TicketEntry<T>> entry = iterator.next();
            if (now > entry.getValue().expiresAtMillis()) {
                iterator.remove();
            }
        }
    }

    private <T> void enforceCapacity(Map<String, TicketEntry<T>> store) {
        while (store.size() >= maxEntries) {
            String oldestKey = null;
            long oldestCreatedAt = Long.MAX_VALUE;
            for (Map.Entry<String, TicketEntry<T>> entry : store.entrySet()) {
                if (entry.getValue().createdAtMillis() < oldestCreatedAt) {
                    oldestCreatedAt = entry.getValue().createdAtMillis();
                    oldestKey = entry.getKey();
                }
            }
            if (oldestKey == null) {
                break;
            }
            store.remove(oldestKey);
        }
    }

    private record TicketEntry<T>(T payload, long expiresAtMillis, long createdAtMillis) {
    }
}
