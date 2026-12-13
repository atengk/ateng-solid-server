package io.github.atengk.solid.common.spi.message;

import io.github.atengk.solid.common.autoconfigure.MessageCommonAutoConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.io.ByteArrayOutputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@code ateng-solid-common} 编程式发信 SPI 契约与默认 {@code Noop} 降级装配单元测试。
 *
 * @author Ateng
 * @since 2026-12-13
 */
class MessageSendServiceCommonTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(MessageCommonAutoConfiguration.class));

    @Test
    @DisplayName("发信指令与结果契约应当完成空集合归一化、不可变防篡改、日志脱敏及全量序列化")
    void shouldNormalizeImmutableContractsMaskSensitiveToStringAndSerialize() throws Exception {
        List<String> receivers = new ArrayList<>();
        receivers.add("13800138000");
        receivers.add(null);
        List<Long> userIds = new ArrayList<>();
        userIds.add(1001L);
        userIds.add(null);
        Map<String, String> variables = new HashMap<>();
        variables.put("code", "654321");
        variables.put(null, "ignored");

        MessageSendCommand cmd = new MessageSendCommand(
                10L, "OPS_ALERT", "wecom-ops", receivers, userIds, variables,
                "OPS", "ORDER-1", null, null, false
        );
        receivers.add("13900139000");
        variables.put("extra", "leak");

        assertThat(cmd.receivers()).containsExactly("13800138000");
        assertThat(cmd.userIds()).containsExactly(1001L);
        assertThat(cmd.variables()).containsExactlyEntriesOf(Map.of("code", "654321"));
        assertThat(cmd.mentionMobiles()).isEmpty();
        assertThat(cmd.mentionUserIds()).isEmpty();
        assertThatThrownBy(() -> cmd.receivers().add("x")).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> cmd.variables().put("k", "v")).isInstanceOf(UnsupportedOperationException.class);

        String cmdString = cmd.toString();
        assertThat(cmdString).doesNotContain("13800138000", "654321");
        assertThat(cmdString).contains("receiverCount=1", "userIdCount=1", "variableKeys=[code]");

        MessageSendCommand nullCollectionsCmd = new MessageSendCommand(
                null, "TPL", null, null, null, null, null, null, null, null, true
        );
        assertThat(nullCollectionsCmd.receivers()).isEmpty();
        assertThat(nullCollectionsCmd.userIds()).isEmpty();
        assertThat(nullCollectionsCmd.variables()).isEmpty();

        MessageSendItemResult item = new MessageSendItemResult(1L, "138****8000", true, null, null);
        MessageSendResult result = new MessageSendResult("batch-1", MessageSendStatus.SUCCESS, 1, 1, 0, List.of(item));
        MessageSendResult nullItemsResult = new MessageSendResult("batch-2", MessageSendStatus.SKIPPED, 0, 0, 0, null);
        assertThat(nullItemsResult.items()).isEmpty();

        for (Serializable payload : List.of(
                MessageChannelType.WECOM,
                MessageSendStatus.PARTIAL_SUCCESS,
                cmd,
                item,
                result
        )) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (ObjectOutputStream oos = new ObjectOutputStream(out)) {
                oos.writeObject(payload);
            }
            assertThat(out.toByteArray()).isNotEmpty();
        }
    }

    @Test
    @DisplayName("未注册自定义实现时默认装配 NoopMessageSendService，存在实现时自动让位")
    void shouldProvideNoopServiceByDefaultAndYieldToCustomImplementation() {
        MessageSendCommand sample = new MessageSendCommand(
                0L, "DEMO", null, List.of("13800138000"), null, Map.of("name", "Ateng"),
                "TEST", "1", null, null, false
        );

        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(MessageSendService.class);
            MessageSendService service = context.getBean(MessageSendService.class);
            assertThat(service).isInstanceOf(NoopMessageSendService.class);

            MessageSendResult syncResult = service.send(sample);
            assertThat(syncResult.status()).isEqualTo(MessageSendStatus.SKIPPED);
            assertThat(syncResult.items()).isEmpty();
            assertThat(syncResult.totalCount()).isZero();

            MessageSendResult nullSync = service.send(null);
            assertThat(nullSync.status()).isEqualTo(MessageSendStatus.SKIPPED);
            assertThat(nullSync.items()).isEmpty();

            CompletableFuture<MessageSendResult> future = service.sendAsync(sample);
            assertThat(future).isCompleted();
            assertThat(future.join().status()).isEqualTo(MessageSendStatus.SKIPPED);

            assertThatCode(() -> service.sendAfterCommit(sample)).doesNotThrowAnyException();
            assertThatCode(() -> service.sendAfterCommit(null)).doesNotThrowAnyException();
        });

        contextRunner
                .withBean("customMessageSendService", MessageSendService.class, () -> new MessageSendService() {
                    @Override
                    public MessageSendResult send(MessageSendCommand command) {
                        return new MessageSendResult("custom", MessageSendStatus.SUCCESS, 0, 0, 0, List.of());
                    }

                    @Override
                    public CompletableFuture<MessageSendResult> sendAsync(MessageSendCommand command) {
                        return CompletableFuture.completedFuture(send(command));
                    }

                    @Override
                    public void sendAfterCommit(MessageSendCommand command) {
                    }
                })
                .run(context -> {
                    assertThat(context).hasSingleBean(MessageSendService.class);
                    assertThat(context.getBean(MessageSendService.class))
                            .isNotInstanceOf(NoopMessageSendService.class);
                });
    }
}
