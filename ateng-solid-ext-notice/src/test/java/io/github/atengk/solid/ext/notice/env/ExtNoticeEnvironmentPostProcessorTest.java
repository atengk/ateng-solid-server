package io.github.atengk.solid.ext.notice.env;

import io.github.atengk.boot.realtime.sse.AtengSseController;
import io.github.atengk.boot.realtime.template.RealtimeTemplate;
import io.github.atengk.solid.ext.notice.autoconfigure.ExtNoticeAutoConfiguration;
import io.github.atengk.solid.ext.notice.spi.SseNoticeChannelSender;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.env.MockEnvironment;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ExtNoticeEnvironmentPostProcessor} 四态布尔 OR 推导与 {@link SseNoticeChannelSender}
 * 联合装配条件单元测试。
 *
 * @author Ateng
 * @since 2026-12-12
 */
class ExtNoticeEnvironmentPostProcessorTest {

    private final ExtNoticeEnvironmentPostProcessor processor = new ExtNoticeEnvironmentPostProcessor();

    @Test
    @DisplayName("四态开关组合应当幂等推导出共享实时底座状态，且显式运维配置优先级高于 addLast 默认源")
    void shouldDeriveSharedRealtimePropertiesForAllFourStatesIdempotently() {
        // 1. 全关态
        MockEnvironment allOff = new MockEnvironment()
                .withProperty("ateng.solid.ext.notice.enabled", "false")
                .withProperty("ateng.solid.ext.notice.realtime-enabled", "false")
                .withProperty("ateng.solid.ext.screen.enabled", "false")
                .withProperty("ateng.solid.ext.screen.realtime-enabled", "false");
        processor.postProcessEnvironment(allOff, new SpringApplication(Object.class));
        assertDerivedStates(allOff, false, false, false);

        // 2. 单开 SSE（notice 开启 + screen 关闭）
        MockEnvironment sseOnly = new MockEnvironment()
                .withProperty("ateng.solid.ext.notice.enabled", "true")
                .withProperty("ateng.solid.ext.notice.realtime-enabled", "true")
                .withProperty("ateng.solid.ext.screen.enabled", "false")
                .withProperty("ateng.solid.ext.screen.realtime-enabled", "true");
        processor.postProcessEnvironment(sseOnly, new SpringApplication(Object.class));
        assertDerivedStates(sseOnly, true, true, false);

        // 3. 单开 WS（notice 实时关 + screen 开启）
        MockEnvironment wsOnly = new MockEnvironment()
                .withProperty("ateng.solid.ext.notice.enabled", "true")
                .withProperty("ateng.solid.ext.notice.realtime-enabled", "false")
                .withProperty("ateng.solid.ext.screen.enabled", "true")
                .withProperty("ateng.solid.ext.screen.realtime-enabled", "true");
        processor.postProcessEnvironment(wsOnly, new SpringApplication(Object.class));
        assertDerivedStates(wsOnly, true, false, true);

        // 4. 双开共存（幂等重算 + 显式运维覆写优先）
        MockEnvironment bothAndOverride = new MockEnvironment();
        bothAndOverride.getPropertySources().addFirst(new MapPropertySource("explicitOverride", Map.of(
                "ateng.solid.ext.notice.enabled", "true",
                "ateng.solid.ext.notice.realtime-enabled", "true",
                "ateng.solid.ext.screen.enabled", "true",
                "ateng.solid.ext.screen.realtime-enabled", "true",
                "ateng.boot.realtime.sse.enabled", "false"
        )));
        processor.postProcessEnvironment(bothAndOverride, new SpringApplication(Object.class));
        processor.postProcessEnvironment(bothAndOverride, new SpringApplication(Object.class));
        assertThat(bothAndOverride.getPropertySources().contains(
                ExtNoticeEnvironmentPostProcessor.DEFAULTS_PROPERTY_SOURCE_NAME)).isTrue();
        assertThat(bothAndOverride.getProperty("ateng.boot.realtime.enabled", Boolean.class)).isTrue();
        assertThat(bothAndOverride.getProperty("ateng.boot.realtime.websocket.enabled", Boolean.class)).isTrue();
        // 显式覆写优先于 addLast 默认属性源
        assertThat(bothAndOverride.getProperty("ateng.boot.realtime.sse.enabled", Boolean.class)).isFalse();
    }

    @Test
    @DisplayName("SseNoticeChannelSender 必须同时满足 notice 与 boot.realtime.sse 开启且存在 AtengSseController 才装配")
    void shouldMountSseNoticeChannelSenderOnlyWhenRealtimeAndSseEnabledWithController() {
        ApplicationContextRunner baseRunner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ExtNoticeAutoConfiguration.class))
                .withBean(RealtimeTemplate.class, () -> Mockito.mock(RealtimeTemplate.class));

        // 仅启动 SseChannelConfiguration 静态配置验证条件组合
        ApplicationContextRunner sseConfigRunner = new ApplicationContextRunner()
                .withUserConfiguration(SseChannelConfigHolder.class)
                .withBean(RealtimeTemplate.class, () -> Mockito.mock(RealtimeTemplate.class));

        // 情形 1：单开 WS（realtime=true, sse=false, 无 AtengSseController），即使 notice 配置曾残余 true 也不应装配 SSE 发送器
        sseConfigRunner
                .withPropertyValues(
                        "ateng.solid.ext.notice.enabled=true",
                        "ateng.solid.ext.notice.realtime-enabled=true",
                        "ateng.boot.realtime.enabled=true",
                        "ateng.boot.realtime.sse.enabled=false"
                )
                .run(ctx -> assertThat(ctx).doesNotHaveBean(SseNoticeChannelSender.class));

        // 情形 2：缺少 AtengSseController 时不得装配 SSE 发送器
        sseConfigRunner
                .withPropertyValues(
                        "ateng.solid.ext.notice.enabled=true",
                        "ateng.solid.ext.notice.realtime-enabled=true",
                        "ateng.boot.realtime.enabled=true",
                        "ateng.boot.realtime.sse.enabled=true"
                )
                .run(ctx -> assertThat(ctx).doesNotHaveBean(SseNoticeChannelSender.class));

        // 情形 3：全部条件满足且存在 AtengSseController 时正常装配
        sseConfigRunner
                .withBean(AtengSseController.class, () -> Mockito.mock(AtengSseController.class))
                .withPropertyValues(
                        "ateng.solid.ext.notice.enabled=true",
                        "ateng.solid.ext.notice.realtime-enabled=true",
                        "ateng.boot.realtime.enabled=true",
                        "ateng.boot.realtime.sse.enabled=true"
                )
                .run(ctx -> assertThat(ctx).hasSingleBean(SseNoticeChannelSender.class));

        assertThat(baseRunner).isNotNull();
    }

    private static void assertDerivedStates(
            MockEnvironment env,
            boolean expectedRealtime,
            boolean expectedSse,
            boolean expectedWs
    ) {
        assertThat(env.getProperty("ateng.boot.realtime.enabled", Boolean.class)).isEqualTo(expectedRealtime);
        assertThat(env.getProperty("ateng.boot.realtime.sse.enabled", Boolean.class)).isEqualTo(expectedSse);
        assertThat(env.getProperty("ateng.boot.realtime.websocket.enabled", Boolean.class)).isEqualTo(expectedWs);
    }

    @org.springframework.context.annotation.Configuration(proxyBeanMethods = false)
    @org.springframework.context.annotation.Import(ExtNoticeAutoConfiguration.class)
    static class SseChannelConfigHolder {

        @org.springframework.context.annotation.Bean
        io.github.atengk.solid.ext.notice.mapper.ExtNoticeMapper extNoticeMapper() {
            return Mockito.mock(io.github.atengk.solid.ext.notice.mapper.ExtNoticeMapper.class);
        }

        @org.springframework.context.annotation.Bean
        io.github.atengk.solid.ext.notice.mapper.ExtNoticeReceiptMapper extNoticeReceiptMapper() {
            return Mockito.mock(io.github.atengk.solid.ext.notice.mapper.ExtNoticeReceiptMapper.class);
        }

        @org.springframework.context.annotation.Bean
        io.github.atengk.solid.system.api.service.RemoteRecipientService remoteRecipientService() {
            return Mockito.mock(io.github.atengk.solid.system.api.service.RemoteRecipientService.class);
        }

        @org.springframework.context.annotation.Bean
        io.github.atengk.solid.system.api.service.RemoteUserService remoteUserService() {
            return Mockito.mock(io.github.atengk.solid.system.api.service.RemoteUserService.class);
        }

        @org.springframework.context.annotation.Bean
        io.github.atengk.solid.system.api.service.RemoteExtensionService remoteExtensionService() {
            return Mockito.mock(io.github.atengk.solid.system.api.service.RemoteExtensionService.class);
        }
    }
}
