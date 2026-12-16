package io.github.atengk.solid.ext.taskcenter.autoconfigure;

import io.github.atengk.solid.ext.taskcenter.engine.LocalTaskCancelBus;
import io.github.atengk.solid.ext.taskcenter.engine.LocalTaskDistributedLock;
import io.github.atengk.solid.ext.taskcenter.engine.LocalTaskProgressStore;
import io.github.atengk.solid.ext.taskcenter.engine.RedisTaskCancelBus;
import io.github.atengk.solid.ext.taskcenter.engine.RedisTaskDistributedLock;
import io.github.atengk.solid.ext.taskcenter.engine.RedisTaskProgressStore;
import io.github.atengk.solid.ext.taskcenter.engine.TaskCancelBus;
import io.github.atengk.solid.ext.taskcenter.engine.TaskDistributedLock;
import io.github.atengk.solid.ext.taskcenter.engine.TaskProgressStore;
import io.github.atengk.solid.ext.taskcenter.session.DefaultTaskUploadSessionStore;
import io.github.atengk.solid.ext.taskcenter.session.TaskUploadSessionStore;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验证在模拟主启动类 {@code @ComponentScan} 先于 {@code RedisAutoConfiguration} 注册扩展配置时，
 * {@link ExtTaskCenterAutoConfiguration} 的 Redis/本地基础设施路由仍能正确绑定分布式或本地实现。
 *
 * @author Ateng
 * @since 2026-12-16
 */
class ExtTaskCenterRedisWiringTest {

    @Test
    @DisplayName("先注册任务中心配置再注册 StringRedisTemplate 时，应装配全部 Redis 实现并成功路由上传会话")
    @SuppressWarnings("unchecked")
    void shouldWireRedisImplementationsEvenWhenTaskCenterRegisteredBeforeRedis() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        HashOperations<String, Object, Object> hashOps = mock(HashOperations.class);
        when(redisTemplate.opsForHash()).thenReturn(hashOps);
        when(hashOps.multiGet(
                "solid:ext:task-center:upload-session:ProbeToken",
                List.of("payload", "status", "parts")
        )).thenReturn(Arrays.asList(null, null, null));

        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext()) {
            ctx.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", Map.of(
                    "ateng.solid.ext.task-center.enabled", "true",
                    "ateng.boot.redis.enabled", "true",
                    "spring.data.redis.host", "127.0.0.1"
            )));
            // 故意先注册扩展内部配置类，后注册 RedisTemplate，复现 @ComponentScan 早于 AutoConfiguration 的顺序
            ctx.register(ExtTaskCenterAutoConfiguration.EnabledTaskCenterConfiguration.RedisAwareInfrastructureConfiguration.class);
            ctx.registerBean("stringRedisTemplate", StringRedisTemplate.class, () -> redisTemplate);
            ctx.refresh();

            assertThat(ctx.getBean(TaskDistributedLock.class)).isInstanceOf(RedisTaskDistributedLock.class);
            assertThat(ctx.getBean(TaskProgressStore.class)).isInstanceOf(RedisTaskProgressStore.class);
            assertThat(ctx.getBean(TaskCancelBus.class)).isInstanceOf(RedisTaskCancelBus.class);

            TaskUploadSessionStore sessionStore = ctx.getBean(TaskUploadSessionStore.class);
            assertThat(sessionStore).isInstanceOf(DefaultTaskUploadSessionStore.class);
            assertThat(sessionStore.get("ProbeToken")).isNull();
            verify(hashOps).multiGet(
                    "solid:ext:task-center:upload-session:ProbeToken",
                    List.of("payload", "status", "parts")
            );
        }
    }

    @Test
    @DisplayName("显式设置 ateng.boot.redis.enabled=false 时应全量回落本地/内存实现而不触发 StringRedisTemplate")
    void shouldFallbackToLocalImplementationsWhenRedisDisabled() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);

        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext()) {
            ctx.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", Map.of(
                    "ateng.solid.ext.task-center.enabled", "true",
                    "ateng.boot.redis.enabled", "false",
                    "spring.data.redis.host", "127.0.0.1"
            )));
            ctx.register(ExtTaskCenterAutoConfiguration.EnabledTaskCenterConfiguration.RedisAwareInfrastructureConfiguration.class);
            ctx.registerBean("stringRedisTemplate", StringRedisTemplate.class, () -> redisTemplate);
            ctx.refresh();

            assertThat(ctx.getBean(TaskDistributedLock.class)).isInstanceOf(LocalTaskDistributedLock.class);
            assertThat(ctx.getBean(TaskProgressStore.class)).isInstanceOf(LocalTaskProgressStore.class);
            assertThat(ctx.getBean(TaskCancelBus.class)).isInstanceOf(LocalTaskCancelBus.class);

            TaskUploadSessionStore sessionStore = ctx.getBean(TaskUploadSessionStore.class);
            assertThat(sessionStore).isInstanceOf(DefaultTaskUploadSessionStore.class);
            assertThat(sessionStore.get("ProbeToken")).isNull();
            verify(redisTemplate, never()).opsForHash();
            verify(redisTemplate, never()).opsForValue();
        }
    }
}
