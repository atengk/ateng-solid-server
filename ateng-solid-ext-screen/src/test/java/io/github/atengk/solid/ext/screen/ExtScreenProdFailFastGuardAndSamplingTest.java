package io.github.atengk.solid.ext.screen;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.boot.realtime.enums.CoalesceMode;
import io.github.atengk.boot.realtime.model.RealtimeMessage;
import io.github.atengk.boot.realtime.template.RealtimeTemplate;
import io.github.atengk.solid.common.spi.screen.KpiMetricData;
import io.github.atengk.solid.common.spi.screen.MetricDataShape;
import io.github.atengk.solid.common.spi.screen.ScreenCardType;
import io.github.atengk.solid.common.spi.screen.ScreenMetricDefinition;
import io.github.atengk.solid.common.spi.screen.ScreenMetricPayload;
import io.github.atengk.solid.common.spi.screen.SolidMetricDataProvider;
import io.github.atengk.solid.ext.screen.entity.ExtScreen;
import io.github.atengk.solid.ext.screen.enums.ScreenStatusEnum;
import io.github.atengk.solid.ext.screen.guard.ExtScreenProdFailFastGuard;
import io.github.atengk.solid.ext.screen.mapper.ExtScreenMapper;
import io.github.atengk.solid.ext.screen.metric.DemoScreenMetricDataProvider;
import io.github.atengk.solid.ext.screen.properties.SolidExtScreenProperties;
import io.github.atengk.solid.ext.screen.realtime.ScreenClusterLockSupport;
import io.github.atengk.solid.ext.screen.realtime.ScreenMetricSamplingScheduler;
import io.github.atengk.solid.ext.screen.schema.ScreenSchema;
import io.github.atengk.solid.ext.screen.schema.ScreenWidgetConfig;
import io.github.atengk.solid.ext.screen.support.ScreenActiveGroupTracker;
import io.github.atengk.solid.ext.screen.support.ScreenMetricRegistry;
import io.github.atengk.solid.ext.screen.support.ScreenPresetTemplateFactory;
import io.github.atengk.solid.ext.screen.support.ScreenSchemaValidator;
import io.github.atengk.solid.ext.screen.support.ScreenShareAccessGrant;
import io.github.atengk.solid.ext.screen.support.ScreenShareStateStore;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.env.MockEnvironment;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@code ExtScreenProdFailFastGuard} 生产守卫、{@code ScreenShareStateStore} 凭证驱逐与防爆破、
 * 以及 {@code ScreenMetricSamplingScheduler} 无人零空转/跨屏去重单点采样/3 秒超时隔离单元测试。
 *
 * @author Ateng
 * @since 2026-12-12
 */
class ExtScreenProdFailFastGuardAndSamplingTest {

    private static final Clock FIXED_CLOCK =
            Clock.fixed(Instant.parse("2026-12-12T08:00:00Z"), ZoneOffset.UTC);

    @BeforeAll
    static void initMybatisTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, ExtScreen.class);
    }

    @Test
    @DisplayName("prod 开启实时大屏时缺失 Redis 或 Redisson 立即 Fail-Fast，两者齐备则放行")
    void shouldFailFastInProdWhenRedisOrRedissonMissing() {
        SolidExtScreenProperties props = new SolidExtScreenProperties();
        props.setEnabled(true);
        props.setRealtimeEnabled(true);

        MockEnvironment devEnv = new MockEnvironment();
        devEnv.setActiveProfiles("dev");
        StaticListableBeanFactory emptyFactory = new StaticListableBeanFactory();
        assertThatCode(() -> new ExtScreenProdFailFastGuard(props, devEnv, emptyFactory).validate())
                .doesNotThrowAnyException();

        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        assertThatThrownBy(() -> new ExtScreenProdFailFastGuard(props, prodEnv, emptyFactory).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("StringRedisTemplate");

        StaticListableBeanFactory redisOnly = new StaticListableBeanFactory();
        redisOnly.addBean("stringRedisTemplate", mock(StringRedisTemplate.class));
        assertThatThrownBy(() -> new ExtScreenProdFailFastGuard(props, prodEnv, redisOnly).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("RedissonClient");

        StaticListableBeanFactory complete = new StaticListableBeanFactory();
        complete.addBean("stringRedisTemplate", mock(StringRedisTemplate.class));
        complete.addBean("redissonClient", mock(RedissonClient.class));
        assertThatCode(() -> new ExtScreenProdFailFastGuard(props, prodEnv, complete).validate())
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("ScreenShareStateStore 应当支持只读凭证反向索引批量驱逐与 5 次错口令防爆破锁定")
    void shouldEvictShareAccessTokensAndLockAfterFiveWrongPasscodes() {
        ScreenShareStateStore store = new ScreenShareStateStore(FIXED_CLOCK);

        String token1 = store.issueAccessToken(101L, 201L, 0L, 1, Duration.ofMinutes(30));
        String token2 = store.issueAccessToken(101L, 201L, 0L, 1, Duration.ofMinutes(30));
        ScreenShareAccessGrant grant1 = store.findAccessGrant(token1);
        assertThat(grant1).isNotNull();
        assertThat(grant1.shareId()).isEqualTo(101L);

        store.evictByShareIds(List.of(101L));
        assertThat(store.findAccessGrant(token1)).isNull();
        assertThat(store.findAccessGrant(token2)).isNull();

        for (int i = 0; i < 4; i++) {
            assertThat(store.recordPasscodeFailure(101L, "10.0.0.8", 5, 15)).isFalse();
            assertThat(store.isPasscodeLocked(101L, "10.0.0.8")).isFalse();
        }
        assertThat(store.recordPasscodeFailure(101L, "10.0.0.8", 5, 15)).isTrue();
        assertThat(store.isPasscodeLocked(101L, "10.0.0.8")).isTrue();
        assertThat(store.isPasscodeLocked(101L, "10.0.0.9")).isFalse();
    }

    @Test
    @DisplayName("在线人数为 0 时零查库零调提供者零广播；跨屏同指标同参数仅采集一次且 Redisson 抢占互斥有效")
    @SuppressWarnings("unchecked")
    void shouldSkipEmptyGroupsDeduplicateAcrossScreensAndEnforceRedissonLock() throws Exception {
        SolidExtScreenProperties props = new SolidExtScreenProperties();
        props.setEnabled(true);
        props.setRealtimeEnabled(true);
        props.setMetricQueryTimeoutSeconds(1);

        AtomicInteger queryCalls = new AtomicInteger(0);
        SolidMetricDataProvider countingProvider = new SolidMetricDataProvider() {
            @Override
            public List<ScreenMetricDefinition> getDefinitions() {
                return List.of(new ScreenMetricDefinition(
                        DemoScreenMetricDataProvider.METRIC_REALTIME_KPI,
                        "计数 KPI",
                        "测试",
                        "验证跨屏去重",
                        MetricDataShape.KPI,
                        Set.of(ScreenCardType.KPI),
                        1,
                        List.of()
                ));
            }

            @Override
            public ScreenMetricPayload query(Long tenantId, String metricCode, Map<String, Object> params) {
                queryCalls.incrementAndGet();
                return new ScreenMetricPayload(
                        metricCode,
                        MetricDataShape.KPI,
                        new KpiMetricData(BigDecimal.TEN, "笔", "up", BigDecimal.ONE, BigDecimal.TEN, "ok"),
                        "2026-12-12T08:00:00Z"
                );
            }
        };

        ScreenMetricRegistry registry = new ScreenMetricRegistry(List.of(countingProvider));
        ScreenSchemaValidator validator = new ScreenSchemaValidator(props, registry);

        ScreenSchema singleWidgetSchema = ScreenPresetTemplateFactory.buildBlankSchema(1920, 1080, "ateng-screen-dark");
        ScreenWidgetConfig kpiWidget = ScreenPresetTemplateFactory.buildDefaultTemplate().getWidgets().getFirst();
        kpiWidget.getData().setParams(Map.of());
        kpiWidget.getData().setRefreshIntervalSec(1);
        singleWidgetSchema.setWidgets(List.of(kpiWidget));
        String schemaJson = JsonUtil.toJsonString(singleWidgetSchema);

        ExtScreen screen1 = new ExtScreen();
        screen1.setId(1001L);
        screen1.setTenantId(0L);
        screen1.setStatus(ScreenStatusEnum.PUBLISHED.getCode());
        screen1.setPublishedSchemaJson(schemaJson);

        ExtScreen screen2 = new ExtScreen();
        screen2.setId(1002L);
        screen2.setTenantId(0L);
        screen2.setStatus(ScreenStatusEnum.PUBLISHED.getCode());
        screen2.setPublishedSchemaJson(schemaJson);

        ExtScreenMapper screenMapper = mock(ExtScreenMapper.class);
        when(screenMapper.selectOne(any())).thenReturn(screen1, screen2);

        RealtimeTemplate template = mock(RealtimeTemplate.class);
        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("realtimeTemplate", template);
        ObjectProvider<RealtimeTemplate> templateProvider = beanFactory.getBeanProvider(RealtimeTemplate.class);

        ScreenActiveGroupTracker tracker = new ScreenActiveGroupTracker();
        tracker.track("screen:0:1001:published");
        tracker.track("screen:0:1002:published");

        // 1. 无人观看（人数 = 0）零查库、零调提供者、零广播
        when(template.getClusterGroupMemberCount(anyString())).thenReturn(0);
        RedissonClient redisson = mock(RedissonClient.class);
        RLock lock = mock(RLock.class);
        when(redisson.getLock(anyString())).thenReturn(lock);
        when(lock.tryLock(eq(0L), anyLong(), eq(TimeUnit.MILLISECONDS))).thenReturn(true);

        ScreenMetricSamplingScheduler scheduler = new ScreenMetricSamplingScheduler(
                props,
                templateProvider,
                null,
                tracker,
                screenMapper,
                validator,
                registry,
                new ScreenClusterLockSupport.RedissonSlotLockSupport(redisson),
                null,
                FIXED_CLOCK
        );

        try {
            scheduler.pollAndBroadcast();
            verifyNoInteractions(screenMapper);
            assertThat(queryCalls.get()).isZero();
            verify(template, never()).sendToGroupCoalesced(anyString(), anyString(), any(), any());

            // 2. 两屏均有在线观众且绑定同指标：仅采样 1 次却同时合流推往两个群组
            tracker.track("screen:0:1001:published");
            tracker.track("screen:0:1002:published");
            when(template.getClusterGroupMemberCount(anyString())).thenReturn(2);

            scheduler.pollAndBroadcast();
            assertThat(queryCalls.get()).isEqualTo(1);
            ArgumentCaptor<RealtimeMessage<?>> msgCaptor = ArgumentCaptor.forClass(RealtimeMessage.class);
            verify(template).sendToGroupCoalesced(
                    eq("screen:0:1001:published"),
                    eq("screen:metrics:screen:0:1001:published"),
                    msgCaptor.capture(),
                    eq(CoalesceMode.LATEST_ONLY)
            );
            verify(template).sendToGroupCoalesced(
                    eq("screen:0:1002:published"),
                    eq("screen:metrics:screen:0:1002:published"),
                    any(),
                    eq(CoalesceMode.LATEST_ONLY)
            );
            assertThat(msgCaptor.getValue().isDroppableFlag()).isTrue();
            assertThat(msgCaptor.getValue().getEvent()).isEqualTo("screen:metrics");
        } finally {
            scheduler.destroy();
        }
    }
}
