package io.github.atengk.solid.ext.auth.social.auth.store;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.auth.social.api.result.ExtAuthSocialResultCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link RedisSocialTicketStore} 原子 Lua 消费与 Fail-Closed {@code 113010}、
 * 以及 {@link InMemorySocialTicketStore} 过期和有界淘汰单元测试。
 *
 * @author Ateng
 * @since 2026-12-08
 */
class SocialTicketStoreTest {

    @Test
    @DisplayName("RedisSocialTicketStore 应当原子读取销毁双票据，并在 Redis 故障时严格 Fail-Closed 抛出 113010")
    @SuppressWarnings("unchecked")
    void shouldConsumeTicketsAtomicallyAndFailClosedOnRedisOutage() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);

        AtomicReference<String> storedLoginJson = new AtomicReference<>();
        doAnswer(inv -> {
            storedLoginJson.set(inv.getArgument(1));
            return null;
        }).when(valueOps).set(anyString(), anyString(), any(Duration.class));

        RedisSocialTicketStore store = new RedisSocialTicketStore(redisTemplate, new ObjectMapper());
        SocialLoginTicketPayload loginPayload = SocialLoginTicketPayload.builder()
                .tenantId(2001L)
                .tenantCode("tenant_a")
                .userId(9001L)
                .providerKey("github")
                .providerType("GITHUB")
                .externalScope("")
                .externalUserId("gh-1001")
                .externalUsername("alice")
                .build();

        String loginTicket = store.issueLoginTicket(loginPayload, Duration.ofSeconds(60));
        assertThat(loginTicket).hasSizeGreaterThanOrEqualTo(32);

        // 模拟单次 Lua GETDEL：首次命中，二次返回 null
        when(redisTemplate.execute(any(RedisScript.class), anyList())).thenAnswer(inv -> {
            String current = storedLoginJson.getAndSet(null);
            return current;
        });

        SocialLoginTicketPayload firstConsume = store.consumeLoginTicket(loginTicket);
        assertThat(firstConsume).isNotNull();
        assertThat(firstConsume.getTenantId()).isEqualTo(2001L);
        assertThat(firstConsume.getUserId()).isEqualTo(9001L);
        assertThat(store.consumeLoginTicket(loginTicket)).isNull();

        // 写异常 / 读异常均直接触发 113010 Fail-Closed
        doThrow(new DataAccessResourceFailureException("Redis down"))
                .when(valueOps).set(anyString(), anyString(), any(Duration.class));
        assertThatThrownBy(() -> store.issueBindTicket(
                SocialBindTicketPayload.builder().tenantId(0L).providerKey("github").externalUserId("1").build(),
                Duration.ofSeconds(600)
        ))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtAuthSocialResultCode.SOCIAL_STORE_UNAVAILABLE.getCode());

        when(redisTemplate.execute(any(RedisScript.class), anyList()))
                .thenThrow(new DataAccessResourceFailureException("Redis down"));
        assertThatThrownBy(() -> store.consumeBindTicket("any-ticket"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtAuthSocialResultCode.SOCIAL_STORE_UNAVAILABLE.getCode());
    }

    @Test
    @DisplayName("InMemorySocialTicketStore 应当保障原子单次消费、按时钟过期失效与上限淘汰")
    void shouldSupportAtomicConsumeExpiryAndEvictionInMemory() {
        AtomicLong clockMillis = new AtomicLong(1_700_000_000_000L);
        Clock mutableClock = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return Instant.ofEpochMilli(clockMillis.get());
            }
        };

        InMemorySocialTicketStore store = new InMemorySocialTicketStore(mutableClock, 2);

        String t1 = store.issueLoginTicket(
                SocialLoginTicketPayload.builder().tenantId(0L).userId(1L).providerKey("github").externalUserId("u1").build(),
                Duration.ofSeconds(30)
        );
        clockMillis.addAndGet(100);
        String t2 = store.issueLoginTicket(
                SocialLoginTicketPayload.builder().tenantId(0L).userId(2L).providerKey("github").externalUserId("u2").build(),
                Duration.ofSeconds(30)
        );
        clockMillis.addAndGet(100);
        // 超出 maxEntries=2 时应淘汰最老的 t1
        String t3 = store.issueLoginTicket(
                SocialLoginTicketPayload.builder().tenantId(0L).userId(3L).providerKey("github").externalUserId("u3").build(),
                Duration.ofSeconds(30)
        );

        assertThat(store.consumeLoginTicket(t1)).isNull();
        assertThat(store.consumeLoginTicket(t2).getUserId()).isEqualTo(2L);
        assertThat(store.consumeLoginTicket(t2)).isNull();

        // t3 过期后立即返回 null
        clockMillis.addAndGet(31_000L);
        assertThat(store.consumeLoginTicket(t3)).isNull();
    }
}
