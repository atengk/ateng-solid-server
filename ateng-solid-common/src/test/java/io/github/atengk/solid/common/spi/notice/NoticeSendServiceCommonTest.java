package io.github.atengk.solid.common.spi.notice;

import io.github.atengk.solid.common.autoconfigure.NoticeCommonAutoConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.io.ByteArrayOutputStream;
import java.io.ObjectOutputStream;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code ateng-solid-common} 站内通知发送口 SPI 契约与默认 {@code Noop} 降级装配单元测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class NoticeSendServiceCommonTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(NoticeCommonAutoConfiguration.class));

    @Test
    @DisplayName("NoticeSendCommand 应当保持默认体裁 MESSAGE / NORMAL 且支持完整 JDK 序列化")
    void shouldProvideDefaultsAndSerializeCommand() throws Exception {
        NoticeSendCommand cmd = NoticeSendCommand.builder()
                .tenantId(2001L)
                .title("【待办审批】请假申请")
                .content("您有一条新的审批待办待处理")
                .targetType("USER")
                .targetIds(List.of(1001L))
                .bizUrl("/ext/workflow/workbench?tab=todo")
                .build();

        assertThat(cmd.getNoticeType()).isEqualTo("MESSAGE");
        assertThat(cmd.getLevel()).isEqualTo("NORMAL");

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ObjectOutputStream oos = new ObjectOutputStream(out)) {
            oos.writeObject(cmd);
        }
        assertThat(out.toByteArray()).isNotEmpty();
    }

    @Test
    @DisplayName("未注册自定义实现时默认装配 NoopNoticeSendService，存在实现时自动让位")
    void shouldProvideNoopServiceByDefaultAndYieldToCustomImplementation() {
        NoticeSendCommand sample = NoticeSendCommand.builder()
                .title("审批通知")
                .content("流程已通过")
                .targetType("USER")
                .targetIds(List.of(1001L))
                .build();

        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(NoticeSendService.class);
            NoticeSendService service = context.getBean(NoticeSendService.class);
            assertThat(service).isInstanceOf(NoopNoticeSendService.class);
            assertThat(service.isAvailable()).isFalse();
            assertThat(service.sendNotice(sample)).isNull();
            assertThat(service.sendNotice(null)).isNull();
        });

        contextRunner
                .withBean("customNoticeSendService", NoticeSendService.class, () -> new NoticeSendService() {
                    @Override
                    public boolean isAvailable() {
                        return true;
                    }

                    @Override
                    public Long sendNotice(NoticeSendCommand command) {
                        return 99001L;
                    }
                })
                .run(context -> {
                    assertThat(context).hasSingleBean(NoticeSendService.class);
                    NoticeSendService service = context.getBean(NoticeSendService.class);
                    assertThat(service).isNotInstanceOf(NoopNoticeSendService.class);
                    assertThat(service.isAvailable()).isTrue();
                    assertThat(service.sendNotice(sample)).isEqualTo(99001L);
                });
    }
}
