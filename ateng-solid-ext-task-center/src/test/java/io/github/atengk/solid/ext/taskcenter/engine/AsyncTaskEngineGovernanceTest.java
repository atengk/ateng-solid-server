package io.github.atengk.solid.ext.taskcenter.engine;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.storage.driver.LocalDriver;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.boot.storage.template.StorageTemplate;
import io.github.atengk.solid.common.event.DomainEventPublisher;
import io.github.atengk.solid.common.event.UserDeletedEvent;
import io.github.atengk.solid.common.spi.task.AsyncTaskCommitMode;
import io.github.atengk.solid.common.spi.task.AsyncTaskFinishedEvent;
import io.github.atengk.solid.common.spi.task.AsyncTaskStatus;
import io.github.atengk.solid.common.spi.task.AsyncTaskType;
import io.github.atengk.solid.common.spi.task.SolidAsyncTaskContext;
import io.github.atengk.solid.common.spi.task.SolidAsyncTaskHandler;
import io.github.atengk.solid.ext.taskcenter.entity.ExtAsyncTask;
import io.github.atengk.solid.ext.taskcenter.enums.ExtTaskCenterResultCode;
import io.github.atengk.solid.ext.taskcenter.listener.TaskUserDeletedListener;
import io.github.atengk.solid.ext.taskcenter.mapper.ExtAsyncTaskMapper;
import io.github.atengk.solid.ext.taskcenter.properties.SolidExtTaskCenterProperties;
import io.github.atengk.solid.ext.taskcenter.scheduler.TaskCleanupScheduler;
import io.github.atengk.solid.ext.taskcenter.scheduler.TaskOrphanRecoveryScheduler;
import io.github.atengk.solid.ext.taskcenter.service.DefaultSolidAsyncTaskSubmitter;
import io.github.atengk.solid.ext.taskcenter.service.MyTaskService;
import io.github.atengk.solid.ext.taskcenter.service.TaskUploadService;
import io.github.atengk.solid.ext.taskcenter.service.TaskViewAssembler;
import io.github.atengk.solid.ext.taskcenter.support.TaskContextSupport;
import io.github.atengk.solid.ext.taskcenter.support.TaskOperatorContext;
import io.github.atengk.solid.ext.taskcenter.vo.TaskCreateVO;
import io.github.atengk.solid.system.api.dto.ActorExecutionCheckDTO;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 异步任务引擎调度、跨实例取消中断、双孤儿自愈、只读重跑限制、用户删停联动与
 * 03:45 三级 TTL（含 B67 前缀清扫）治理行为单元测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class AsyncTaskEngineGovernanceTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @TempDir
    Path tempDir;

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        if (TableInfoHelper.getTableInfo(ExtAsyncTask.class) == null) {
            TableInfoHelper.initTableInfo(
                    new MapperBuilderAssistant(new MybatisConfiguration(), ""), ExtAsyncTask.class
            );
        }
    }

    @Test
    @DisplayName("取消协同器广播信号应当立刻置位取消标记、中断运行 Future 并按类型约束导出/导入封存产物")
    void shouldBroadcastCancelInterruptFutureAndGuardArtifactByTaskType() throws Exception {
        LocalTaskCancelBus cancelBus = new LocalTaskCancelBus();
        TaskCancelCoordinator coordinator = new TaskCancelCoordinator(cancelBus);
        LocalTaskProgressStore progressStore = new LocalTaskProgressStore();
        ExtAsyncTaskMapper mapper = mock(ExtAsyncTaskMapper.class);
        when(mapper.update(isNull(), any())).thenReturn(1);

        LocalDriver driver = new LocalDriver(tempDir.toString());
        StorageTemplate storage = new StorageTemplate(driver);
        MutableClock clock = new MutableClock(Instant.parse("2026-12-15T01:00:00Z"));
        SolidExtTaskCenterProperties props = new SolidExtTaskCenterProperties();

        ExtAsyncTask exportTask = new ExtAsyncTask();
        exportTask.setId(9001L);
        exportTask.setTenantId(1L);
        exportTask.setTaskCode("mock_export");
        exportTask.setTaskType(AsyncTaskType.EXPORT.name());
        exportTask.setCommitMode(AsyncTaskCommitMode.READ_ONLY.name());

        ManagedAsyncTaskContext exportCtx = new ManagedAsyncTaskContext(
                exportTask,
                handlerOf("mock_export", AsyncTaskType.EXPORT, AsyncTaskCommitMode.READ_ONLY, true),
                "{}",
                false,
                mapper,
                props,
                progressStore,
                coordinator,
                fixedProvider(storage),
                OBJECT_MAPPER,
                clock
        );
        CompletableFuture<Void> runningFuture = new CompletableFuture<>();
        coordinator.registerRunning(9001L, runningFuture, exportCtx.getLocalCancelFlag());

        // 节流写库验证：< 5% 且 < 2s 不刷 DB，推进时钟 >= 2s 后触发刷库
        exportCtx.reportTotal(100L);
        exportCtx.reportProgress(1L, 1L, 0L, "1%");
        exportCtx.reportProgress(2L, 2L, 0L, "2%");
        clock.advance(Duration.ofSeconds(3));
        exportCtx.reportProgress(3L, 3L, 0L, "3%");
        assertThat(progressStore.get(9001L).processedCount()).isEqualTo(3L);
        verify(mapper, times(3)).update(isNull(), any());

        coordinator.broadcastCancel(9001L);
        assertThat(runningFuture.isCancelled()).isTrue();
        assertThat(exportCtx.isCancelled()).isTrue();
        assertThatThrownBy(() -> exportCtx.writeArtifact("out.xlsx", null, out -> out.write(1)))
                .isInstanceOf(TaskCancelledException.class);

        // IMPORT + PARTIAL_COMMIT 任务在取消后仍可封存《纠错清单.xlsx》
        ExtAsyncTask importTask = new ExtAsyncTask();
        importTask.setId(9002L);
        importTask.setTenantId(1L);
        importTask.setTaskCode("mock_import");
        importTask.setTaskType(AsyncTaskType.IMPORT.name());
        importTask.setCommitMode(AsyncTaskCommitMode.PARTIAL_COMMIT.name());
        ManagedAsyncTaskContext importCtx = new ManagedAsyncTaskContext(
                importTask,
                handlerOf("mock_import", AsyncTaskType.IMPORT, AsyncTaskCommitMode.PARTIAL_COMMIT, false),
                "{}",
                false,
                mapper,
                props,
                progressStore,
                coordinator,
                fixedProvider(storage),
                OBJECT_MAPPER,
                clock
        );
        importCtx.getLocalCancelFlag().set(true);
        importCtx.writeArtifact("fail.xlsx", null, out -> out.write("err".getBytes(StandardCharsets.UTF_8)));
        assertThat(importCtx.getArtifactObjectKey()).startsWith("task-center/artifact/1/").endsWith("9002.xlsx");
        assertThat(storage.exists(importCtx.getArtifactObjectKey())).isTrue();
    }

    @Test
    @DisplayName("两类孤儿（超租约 RUNNING 与超排队阈值 PENDING）应当同时被收敛 FAILED 并发布终态事件")
    void shouldRecoverBothRunningLeaseOrphanAndStalePendingOrphan() {
        ExtAsyncTaskMapper mapper = mock(ExtAsyncTaskMapper.class);
        SolidExtTaskCenterProperties props = new SolidExtTaskCenterProperties();
        props.setEnabled(true);

        MutableClock clock = new MutableClock(Instant.parse("2026-12-15T04:00:00Z"));
        LocalDateTime now = LocalDateTime.now(clock.withZone(TaskContextSupport.SHANGHAI_ZONE));

        ExtAsyncTask runningOrphan = new ExtAsyncTask();
        runningOrphan.setId(101L);
        runningOrphan.setTenantId(10L);
        runningOrphan.setOperatorUserId(1L);
        runningOrphan.setTaskCode("mock_export");
        runningOrphan.setTaskName("导出一");
        runningOrphan.setTaskType(AsyncTaskType.EXPORT.name());
        runningOrphan.setStatus(AsyncTaskStatus.RUNNING.name());
        runningOrphan.setLeaseExpireTime(now.minusMinutes(1));

        ExtAsyncTask pendingOrphan = new ExtAsyncTask();
        pendingOrphan.setId(102L);
        pendingOrphan.setTenantId(10L);
        pendingOrphan.setOperatorUserId(2L);
        pendingOrphan.setTaskCode("mock_import");
        pendingOrphan.setTaskName("导入二");
        pendingOrphan.setTaskType(AsyncTaskType.IMPORT.name());
        pendingOrphan.setStatus(AsyncTaskStatus.PENDING.name());
        pendingOrphan.setCreateTime(now.minusMinutes(20));

        Page<ExtAsyncTask> p1 = new Page<ExtAsyncTask>(1, 200, false).setRecords(List.of(runningOrphan));
        Page<ExtAsyncTask> p2 = new Page<ExtAsyncTask>(1, 200, false).setRecords(List.of(pendingOrphan));
        when(mapper.selectPage(any(Page.class), any())).thenReturn(p1, p2);
        when(mapper.update(isNull(), any())).thenReturn(1);

        List<AsyncTaskFinishedEvent> publishedEvents = new ArrayList<>();
        DomainEventPublisher eventPublisher = collectingPublisher(publishedEvents);
        LocalTaskProgressStore progressStore = new LocalTaskProgressStore();
        AsyncTaskExecutionEngine engine = createTestEngine(mapper, props, progressStore, eventPublisher, null, clock);

        TaskOrphanRecoveryScheduler scheduler = new TaskOrphanRecoveryScheduler(
                mapper, props, new LocalTaskDistributedLock(), progressStore, engine, clock
        );
        TaskOrphanRecoveryScheduler.OrphanRecoverySummary summary = scheduler.recoverOrphans();
        assertThat(summary.lockAcquired()).isTrue();
        assertThat(summary.recoveredRunning()).isEqualTo(1L);
        assertThat(summary.recoveredPending()).isEqualTo(1L);
        assertThat(publishedEvents).hasSize(2);
        assertThat(publishedEvents).extracting(AsyncTaskFinishedEvent::getFinalStatus)
                .containsOnly(AsyncTaskStatus.FAILED);
    }

    @Test
    @DisplayName("不可变重跑仅允许终态可重跑任务并回填 rerunFromTaskId，写库导入禁止重跑抛 119008")
    void shouldAllowImmutableRerunOnlyForRerunnableHandlersAndForbidImportRerun() {
        ExtAsyncTaskMapper mapper = mock(ExtAsyncTaskMapper.class);
        SolidAsyncTaskHandler exportHandler = handlerOf("sys_user_export", AsyncTaskType.EXPORT, AsyncTaskCommitMode.READ_ONLY, true);
        SolidAsyncTaskHandler importHandler = handlerOf("sys_user_import", AsyncTaskType.IMPORT, AsyncTaskCommitMode.PARTIAL_COMMIT, false);
        TaskHandlerRegistry registry = new TaskHandlerRegistry(List.of(exportHandler, importHandler));
        SolidExtTaskCenterProperties props = new SolidExtTaskCenterProperties();
        props.setEnabled(true);
        MutableClock clock = new MutableClock(Instant.parse("2026-12-15T05:00:00Z"));

        ExtAsyncTask doneExport = new ExtAsyncTask();
        doneExport.setId(501L);
        doneExport.setTenantId(10L);
        doneExport.setOperatorUserId(9L);
        doneExport.setTaskCode("sys_user_export");
        doneExport.setTaskName("导出台账");
        doneExport.setTaskType(AsyncTaskType.EXPORT.name());
        doneExport.setStatus(AsyncTaskStatus.SUCCESS.name());
        doneExport.setParamsJson("{\"status\":\"0\"}");

        ExtAsyncTask doneImport = new ExtAsyncTask();
        doneImport.setId(502L);
        doneImport.setTenantId(10L);
        doneImport.setOperatorUserId(9L);
        doneImport.setTaskCode("sys_user_import");
        doneImport.setTaskName("导入台账");
        doneImport.setTaskType(AsyncTaskType.IMPORT.name());
        doneImport.setStatus(AsyncTaskStatus.PARTIAL_SUCCESS.name());

        when(mapper.selectOne(any())).thenReturn(doneExport, doneImport);

        DefaultSolidAsyncTaskSubmitter submitter = mock(DefaultSolidAsyncTaskSubmitter.class);
        when(submitter.submitInternal(any(), anyLong())).thenReturn(601L);

        RemotePermissionService permissionService = mock(RemotePermissionService.class);
        when(permissionService.checkActorExecution(anyLong(), anyLong(), anyLong(), anyString()))
                .thenReturn(new ActorExecutionCheckDTO(true, true, false));

        MyTaskService myTaskService = new MyTaskService(
                mapper,
                registry,
                props,
                mock(TaskUploadService.class),
                submitter,
                new LocalTaskProgressStore(),
                new TaskCancelCoordinator(new LocalTaskCancelBus()),
                mock(AsyncTaskExecutionEngine.class),
                new TaskViewAssembler(registry, OBJECT_MAPPER, clock),
                fixedProvider(permissionService),
                fixedProvider(null),
                OBJECT_MAPPER,
                clock
        );
        TaskOperatorContext operator = new TaskOperatorContext(10L, 10L, 9L, "bob", false);

        TaskCreateVO rerunVo = myTaskService.rerunMyTask(operator, 501L);
        assertThat(rerunVo.getTaskId()).isEqualTo(601L);
        verify(submitter).submitInternal(any(), org.mockito.ArgumentMatchers.eq(501L));

        assertThatThrownBy(() -> myTaskService.rerunMyTask(operator, 502L))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtTaskCenterResultCode.TASK_RERUN_FORBIDDEN.getCode());
    }

    @Test
    @DisplayName("UserDeletedEvent 应当自动 CAS 取消被删用户未决任务；03:45 清理联动 B67 清除存储残留")
    void shouldCancelPendingTasksOnUserDeletedAndRunThreeTierCleanupWithB67PrefixSweep() throws Exception {
        ExtAsyncTaskMapper mapper = mock(ExtAsyncTaskMapper.class);
        SolidExtTaskCenterProperties props = new SolidExtTaskCenterProperties();
        props.setEnabled(true);
        MutableClock clock = new MutableClock(Instant.parse("2026-12-15T19:45:00Z"));
        LocalDateTime now = LocalDateTime.now(clock.withZone(TaskContextSupport.SHANGHAI_ZONE));

        LocalDriver driver = new LocalDriver(tempDir.toString());
        StorageTemplate storage = new StorageTemplate(driver);
        storage.upload("task-center/input/1/20261201/stale-src.xlsx",
                new ByteArrayInputStream("src".getBytes(StandardCharsets.UTF_8)),
                "application/octet-stream", 3L);
        storage.upload("task-center/artifact/1/20261201/701.xlsx",
                new ByteArrayInputStream("art".getBytes(StandardCharsets.UTF_8)),
                "application/octet-stream", 3L);
        String orphanKey = "task-center/input/1/20261210/abandoned.xlsx";
        storage.upload(orphanKey,
                new ByteArrayInputStream("orphan".getBytes(StandardCharsets.UTF_8)),
                "application/octet-stream", 6L);
        // 拨早孤儿对象修改时间，命中 cleanExpiredObjects(24h)
        Files.setLastModifiedTime(tempDir.resolve(orphanKey),
                FileTime.from(Instant.now().minus(Duration.ofHours(48))));

        ExtAsyncTask activeUserTask = new ExtAsyncTask();
        activeUserTask.setId(801L);
        activeUserTask.setTenantId(1L);
        activeUserTask.setOperatorUserId(99L);
        activeUserTask.setTaskCode("mock_export");
        activeUserTask.setTaskName("待消任务");
        activeUserTask.setTaskType(AsyncTaskType.EXPORT.name());
        activeUserTask.setStatus(AsyncTaskStatus.PENDING.name());
        when(mapper.selectList(any())).thenReturn(List.of(activeUserTask));
        when(mapper.update(isNull(), any())).thenReturn(1);

        List<AsyncTaskFinishedEvent> finishedEvents = new ArrayList<>();
        AsyncTaskExecutionEngine engine = createTestEngine(
                mapper, props, new LocalTaskProgressStore(),
                collectingPublisher(finishedEvents),
                storage, clock
        );
        TaskCancelCoordinator cancelCoordinator = new TaskCancelCoordinator(new LocalTaskCancelBus());
        TaskUserDeletedListener deletedListener = new TaskUserDeletedListener(
                mapper, cancelCoordinator, new LocalTaskProgressStore(), engine, clock
        );
        deletedListener.onUserDeleted(UserDeletedEvent.builder()
                .eventId("evt-del-1")
                .occurredAt(now)
                .tenantId(1L)
                .traceId("trace-del-1")
                .userIds(List.of(99L))
                .build());
        assertThat(finishedEvents).singleElement().satisfies(ev ->
                assertThat(ev.getFinalStatus()).isEqualTo(AsyncTaskStatus.CANCELLED)
        );

        // 验证 03:45 三级清理 + B67 前缀清扫
        ExtAsyncTask uncleanedSrcRow = new ExtAsyncTask();
        uncleanedSrcRow.setId(700L);
        uncleanedSrcRow.setSourceObjectKey("task-center/input/1/20261201/stale-src.xlsx");

        ExtAsyncTask expiredArtRow = new ExtAsyncTask();
        expiredArtRow.setId(701L);
        expiredArtRow.setArtifactObjectKey("task-center/artifact/1/20261201/701.xlsx");

        ExtAsyncTask archiveRow = new ExtAsyncTask();
        archiveRow.setId(702L);
        archiveRow.setCreateTime(now.minusDays(40));

        when(mapper.selectPage(any(Page.class), any())).thenReturn(
                new Page<ExtAsyncTask>(1, 1000, false).setRecords(List.of(uncleanedSrcRow)),
                new Page<ExtAsyncTask>(1, 1000, false).setRecords(List.of(expiredArtRow)),
                new Page<ExtAsyncTask>(1, 1000, false).setRecords(List.of(archiveRow))
        );
        when(mapper.deleteByIds(any())).thenReturn(1);

        TaskCleanupScheduler cleanupScheduler = new TaskCleanupScheduler(
                mapper, props, new LocalTaskDistributedLock(), fixedProvider(storage), clock
        );
        TaskCleanupScheduler.CleanupSummary cleanupSummary = cleanupScheduler.runCleanup();
        assertThat(cleanupSummary.lockAcquired()).isTrue();
        assertThat(cleanupSummary.cleanedSources()).isEqualTo(1L);
        assertThat(cleanupSummary.cleanedArtifacts()).isEqualTo(1L);
        assertThat(cleanupSummary.deletedTasks()).isEqualTo(1L);
        assertThat(cleanupSummary.sweptInputOrphans()).isGreaterThanOrEqualTo(1L);
        assertThat(storage.exists("task-center/input/1/20261201/stale-src.xlsx")).isFalse();
        assertThat(storage.exists("task-center/artifact/1/20261201/701.xlsx")).isFalse();
        assertThat(storage.exists(orphanKey)).isFalse();
        ArgumentCaptor<List> deletedCaptor = ArgumentCaptor.forClass(List.class);
        verify(mapper, atLeastOnce()).deleteByIds(deletedCaptor.capture());
        assertThat(deletedCaptor.getValue()).containsExactly(702L);
    }

    private static DomainEventPublisher collectingPublisher(List<AsyncTaskFinishedEvent> target) {
        return new DomainEventPublisher() {
            @Override
            public void publish(io.github.atengk.solid.common.event.DomainEvent event) {
                if (event instanceof AsyncTaskFinishedEvent finished) {
                    target.add(finished);
                }
            }

            @Override
            public void publishAfterCommit(io.github.atengk.solid.common.event.DomainEvent event) {
                publish(event);
            }
        };
    }

    private AsyncTaskExecutionEngine createTestEngine(
            ExtAsyncTaskMapper mapper,
            SolidExtTaskCenterProperties props,
            TaskProgressStore progressStore,
            DomainEventPublisher publisher,
            StorageOperations storage,
            Clock clock
    ) {
        return new AsyncTaskExecutionEngine(
                mapper,
                new TaskHandlerRegistry(List.of()),
                props,
                fixedProvider(null),
                fixedProvider(null),
                fixedProvider(null),
                fixedProvider(storage),
                fixedProvider(publisher),
                progressStore,
                new TaskCancelCoordinator(new LocalTaskCancelBus()),
                OBJECT_MAPPER,
                clock
        );
    }

    private static SolidAsyncTaskHandler handlerOf(
            String taskCode,
            AsyncTaskType type,
            AsyncTaskCommitMode commitMode,
            boolean rerunnable
    ) {
        return new SolidAsyncTaskHandler() {
            @Override
            public String getTaskCode() {
                return taskCode;
            }

            @Override
            public String getDisplayName() {
                return taskCode;
            }

            @Override
            public AsyncTaskType getTaskType() {
                return type;
            }

            @Override
            public AsyncTaskCommitMode getCommitMode() {
                return commitMode;
            }

            @Override
            public boolean isRerunnable() {
                return rerunnable;
            }

            @Override
            public String getRequiredPermission() {
                return "system:user:export";
            }

            @Override
            public void execute(SolidAsyncTaskContext context) {
                // no-op
            }
        };
    }

    private static <T> ObjectProvider<T> fixedProvider(T value) {
        return new ObjectProvider<>() {
            @Override
            public T getObject() {
                return value;
            }

            @Override
            public T getObject(Object... args) {
                return value;
            }

            @Override
            public T getIfAvailable() {
                return value;
            }

            @Override
            public T getIfUnique() {
                return value;
            }

            @Override
            public Iterator<T> iterator() {
                return value == null ? Stream.<T>empty().iterator() : Stream.of(value).iterator();
            }
        };
    }

    private static final class MutableClock extends Clock {

        private Instant current;

        private MutableClock(Instant initial) {
            this.current = initial;
        }

        void advance(Duration duration) {
            this.current = this.current.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return TaskContextSupport.SHANGHAI_ZONE;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }
}
