package io.github.atengk.solid.common.spi.task;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.enums.IBaseEnum;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.autoconfigure.TaskCommonAutoConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@code ateng-solid-common} 异步任务 SPI 契约、枚举隔离与默认 {@code Noop} 自动装配单元测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class AsyncTaskCommonSpiTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(TaskCommonAutoConfiguration.class));

    @Test
    @DisplayName("任务中心 3 个纯枚举应当不实现 IBaseEnum 且终态判定准确")
    void shouldKeepTaskEnumsPureWithoutIBaseEnumAndIdentifyTerminalStates() {
        assertThat(IBaseEnum.class.isAssignableFrom(AsyncTaskType.class)).isFalse();
        assertThat(IBaseEnum.class.isAssignableFrom(AsyncTaskCommitMode.class)).isFalse();
        assertThat(IBaseEnum.class.isAssignableFrom(AsyncTaskStatus.class)).isFalse();

        assertThat(AsyncTaskStatus.PENDING.isTerminal()).isFalse();
        assertThat(AsyncTaskStatus.RUNNING.isTerminal()).isFalse();
        assertThat(AsyncTaskStatus.SUCCESS.isTerminal()).isTrue();
        assertThat(AsyncTaskStatus.PARTIAL_SUCCESS.isTerminal()).isTrue();
        assertThat(AsyncTaskStatus.FAILED.isTerminal()).isTrue();
        assertThat(AsyncTaskStatus.CANCELLED.isTerminal()).isTrue();
    }

    @Test
    @DisplayName("任务 SPI 载体、指令、事件应当支持不可变归一化、日志掩码与二进制序列化往返")
    void shouldNormalizeContractsMaskCommandParamsAndRoundTripSerialize() throws Exception {
        List<AsyncTaskPreviewError> mutableErrors = new ArrayList<>();
        mutableErrors.add(new AsyncTaskPreviewError(2, "phone", "手机号格式不合法", "138****0000"));
        mutableErrors.add(null);
        Map<String, Object> mutableExtra = new HashMap<>();
        mutableExtra.put("artifactTruncated", false);
        mutableExtra.put(null, "ignored");

        AsyncTaskResultSummary summary = new AsyncTaskResultSummary(
                100L, 100L, 99L, 1L, false, mutableErrors, mutableExtra
        );
        mutableErrors.clear();
        mutableExtra.put("leak", "x");

        assertThat(summary.previewErrors()).hasSize(1);
        assertThat(summary.extra()).containsExactlyEntriesOf(Map.of("artifactTruncated", false));
        assertThatThrownBy(() -> summary.previewErrors().add(null)).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> summary.extra().put("k", "v")).isInstanceOf(UnsupportedOperationException.class);

        AsyncTaskResultSummary nullSummary = new AsyncTaskResultSummary(0, 0, 0, 0, false, null, null);
        assertThat(nullSummary.previewErrors()).isEmpty();
        assertThat(nullSummary.extra()).isEmpty();

        AsyncTaskSubmitCommand cmd = new AsyncTaskSubmitCommand(
                1001L, 2001L, "alice", 1001L, false,
                "sys_user_export", "用户数据异步导出", "{\"phone\":\"13800138000\"}",
                null, null, 0L
        );
        assertThat(cmd.toString()).doesNotContain("13800138000");
        assertThat(cmd.toString()).contains("hasParams=true", "taskCode=sys_user_export");

        AsyncTaskFinishedEvent event = AsyncTaskFinishedEvent.builder()
                .tenantId(1001L)
                .operatorOwnerTenantId(0L)
                .traceId("trace-task-1")
                .taskId(9001L)
                .operatorUserId(2001L)
                .taskCode("sys_user_export")
                .taskName("用户数据异步导出")
                .taskType(AsyncTaskType.EXPORT)
                .finalStatus(AsyncTaskStatus.SUCCESS)
                .totalCount(100L)
                .successCount(100L)
                .failCount(0L)
                .hasArtifact(true)
                .finishedAt(LocalDateTime.of(2026, 12, 15, 8, 30, 0))
                .build();
        assertThat(event.resolveEffectiveOwnerTenantId()).isEqualTo(0L);

        AsyncTaskFinishedEvent legacyEvent = AsyncTaskFinishedEvent.builder()
                .tenantId(1001L)
                .taskId(9002L)
                .build();
        assertThat(legacyEvent.getOperatorOwnerTenantId()).isNull();
        assertThat(legacyEvent.resolveEffectiveOwnerTenantId()).isEqualTo(1001L);

        for (Serializable payload : List.of(
                AsyncTaskType.IMPORT,
                AsyncTaskCommitMode.PARTIAL_COMMIT,
                AsyncTaskStatus.PARTIAL_SUCCESS,
                summary,
                cmd,
                event
        )) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (ObjectOutputStream oos = new ObjectOutputStream(out)) {
                oos.writeObject(payload);
            }
            try (ObjectInputStream ois = new ObjectInputStream(new ByteArrayInputStream(out.toByteArray()))) {
                assertThat(ois.readObject()).isEqualTo(payload);
            }
        }
    }

    @Test
    @DisplayName("SolidAsyncTaskHandler 默认方法应当区分导入源文件必传与只读导出可重跑")
    void shouldApplySensibleHandlerDefaults() {
        SolidAsyncTaskHandler exportHandler = new StubTaskHandler(AsyncTaskType.EXPORT, AsyncTaskCommitMode.READ_ONLY);
        assertThat(exportHandler.isRerunnable()).isTrue();
        assertThat(exportHandler.isSourceFileRequired()).isFalse();
        assertThat(exportHandler.getAllowedSourceExtensions()).containsExactly("xlsx");
        assertThat(exportHandler.getMaxSourceFileBytes()).isEqualTo(SolidAsyncTaskHandler.DEFAULT_MAX_SOURCE_FILE_BYTES);
        assertThat(exportHandler.getMaxRows()).isEqualTo(SolidAsyncTaskHandler.DEFAULT_MAX_ROWS);
        assertThat(exportHandler.normalizeAndValidateParams(" ")).isEqualTo("{}");
        assertThat(exportHandler.formatDisplayParams(0L, "{}")).isEqualTo("{}");

        SolidAsyncTaskHandler importHandler = new StubTaskHandler(AsyncTaskType.IMPORT, AsyncTaskCommitMode.PARTIAL_COMMIT);
        assertThat(importHandler.isRerunnable()).isFalse();
        assertThat(importHandler.isSourceFileRequired()).isTrue();
    }

    @Test
    @DisplayName("未注册真实实现时默认装配 NoopSolidAsyncTaskSubmitter 且调用 submit 抛出 503，自定义实现自动接管")
    void shouldRegisterNoopSubmitterByDefaultAndYieldToCustomImplementation() {
        AsyncTaskSubmitCommand command = new AsyncTaskSubmitCommand(
                0L, 1L, "superadmin", 0L, true, "sys_user_export", null, "{}", null, null, 0L
        );

        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(SolidAsyncTaskSubmitter.class);
            SolidAsyncTaskSubmitter submitter = context.getBean(SolidAsyncTaskSubmitter.class);
            assertThat(submitter).isInstanceOf(NoopSolidAsyncTaskSubmitter.class);
            assertThat(submitter.isAvailable()).isFalse();
            assertThatThrownBy(() -> submitter.submit(command))
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                            .isEqualTo(CommonResultCode.SERVICE_UNAVAILABLE.getCode()));
        });

        contextRunner
                .withBean("customTaskSubmitter", SolidAsyncTaskSubmitter.class, () -> new SolidAsyncTaskSubmitter() {
                    @Override
                    public boolean isAvailable() {
                        return true;
                    }

                    @Override
                    public Long submit(AsyncTaskSubmitCommand cmd) {
                        return 123456L;
                    }
                })
                .run(context -> {
                    assertThat(context).hasSingleBean(SolidAsyncTaskSubmitter.class);
                    SolidAsyncTaskSubmitter submitter = context.getBean(SolidAsyncTaskSubmitter.class);
                    assertThat(submitter.isAvailable()).isTrue();
                    assertThat(submitter.submit(command)).isEqualTo(123456L);
                });
    }

    private record StubTaskHandler(AsyncTaskType taskType, AsyncTaskCommitMode commitMode)
            implements SolidAsyncTaskHandler {

        @Override
        public String getTaskCode() {
            return "stub_task";
        }

        @Override
        public String getDisplayName() {
            return "测试桩任务";
        }

        @Override
        public AsyncTaskType getTaskType() {
            return taskType;
        }

        @Override
        public AsyncTaskCommitMode getCommitMode() {
            return commitMode;
        }

        @Override
        public String getRequiredPermission() {
            return "system:user:list";
        }

        @Override
        public void execute(SolidAsyncTaskContext context) {
        }
    }
}
