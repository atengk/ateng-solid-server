package io.github.atengk.solid.ext.job.local;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.github.atengk.boot.job.local.enums.TriggerType;
import io.github.atengk.boot.job.local.lifecycle.LocalJobLifecycleManager;
import io.github.atengk.boot.job.local.model.JobExecutionRecord;
import io.github.atengk.solid.ext.job.local.entity.ExtJob;
import io.github.atengk.solid.ext.job.local.entity.ExtJobLog;
import io.github.atengk.solid.ext.job.local.mapper.ExtJobLogMapper;
import io.github.atengk.solid.ext.job.local.mapper.ExtJobMapper;
import io.github.atengk.solid.ext.job.local.properties.SolidExtJobLocalProperties;
import io.github.atengk.solid.ext.job.local.storage.DbJobLogStorageProvider;
import io.github.atengk.solid.ext.job.local.storage.ExtJobLogCleanupService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link DbJobLogStorageProvider} 有界溢出丢弃、文本截断、单调快照归并与生命周期相位单元测试。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@ExtendWith(MockitoExtension.class)
class DbJobLogStorageProviderTest {

    @Mock
    private ExtJobLogMapper extJobLogMapper;

    @Mock
    private ExtJobMapper extJobMapper;

    private SolidExtJobLocalProperties properties;
    private DbJobLogStorageProvider storageProvider;

    @BeforeEach
    void setUp() {
        MybatisConfiguration config = new MybatisConfiguration();
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(config, ""), ExtJob.class);
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(config, ""), ExtJobLog.class);

        properties = new SolidExtJobLocalProperties();
        properties.setLogQueueCapacity(128);
        properties.setLogFlushBatchSize(200);
        properties.setLogMaxTextBytes(1024);
        ExtJobLogCleanupService cleanupService = new ExtJobLogCleanupService(extJobLogMapper, properties);
        storageProvider = new DbJobLogStorageProvider(extJobLogMapper, extJobMapper, cleanupService, properties);
    }

    @Test
    @DisplayName("日志缓冲队列满时应非阻塞丢弃新日志并准确累计 droppedCount")
    void shouldDropOverflowLogsWithoutBlocking() {
        for (int i = 0; i < 200; i++) {
            storageProvider.saveLog(JobExecutionRecord.builder()
                    .jobName("burstJob")
                    .traceId("trace-" + i)
                    .triggerType(TriggerType.CRON)
                    .fireTime(Instant.now())
                    .status("SUCCESS")
                    .build());
        }

        assertThat(storageProvider.getQueueCapacity()).isEqualTo(128);
        assertThat(storageProvider.getQueueSize()).isEqualTo(128);
        assertThat(storageProvider.getDroppedCount()).isEqualTo(72L);
    }

    @Test
    @DisplayName("刷盘应有界截断超长文本并按最大 fireTime 归并单调更新任务快照")
    void shouldTruncateBoundedTextsAndMergeLatestSnapshotMonotonically() {
        when(extJobLogMapper.insertBatchSomeColumn(any())).thenReturn(2);

        String longSummary = "R".repeat(1500);
        String longStack = "S".repeat(2500);
        Instant earlier = Instant.parse("2026-12-08T01:00:00Z");
        Instant later = Instant.parse("2026-12-08T02:00:00Z");

        storageProvider.saveLog(JobExecutionRecord.builder()
                .jobName("demoJob")
                .traceId("trace-newer")
                .nodeId("node-" + "N".repeat(200))
                .tenantId("9710")
                .triggerType(TriggerType.MANUAL)
                .fireTime(later)
                .finishTime(later.plusMillis(20))
                .durationMs(20L)
                .status("FAILED")
                .resultMsg(longSummary)
                .errorMessage(longSummary)
                .errorStack(longStack)
                .logs(List.of("line-1", "L".repeat(2000)))
                .build());

        storageProvider.saveLog(JobExecutionRecord.builder()
                .jobName("demoJob")
                .traceId("trace-older")
                .nodeId("   ")
                .tenantId("   ")
                .triggerType(TriggerType.CRON)
                .fireTime(earlier)
                .finishTime(earlier.plusMillis(10))
                .durationMs(10L)
                .status("SUCCESS")
                .resultMsg("earlier ok")
                .build());

        int flushed = storageProvider.flushPending();
        assertThat(flushed).isEqualTo(2);
        assertThat(storageProvider.getQueueSize()).isZero();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<ExtJobLog>> batchCaptor = ArgumentCaptor.forClass(Collection.class);
        verify(extJobLogMapper).insertBatchSomeColumn(batchCaptor.capture());
        List<ExtJobLog> inserted = List.copyOf(batchCaptor.getValue());
        assertThat(inserted).hasSize(2);
        ExtJobLog truncatedRow = inserted.get(0);
        assertThat(truncatedRow.getNodeId().length()).isLessThanOrEqualTo(128);
        assertThat(truncatedRow.getExecutionTenantId()).isEqualTo("9710");
        assertThat(truncatedRow.getResultMsg().length()).isLessThanOrEqualTo(1000);
        assertThat(truncatedRow.getErrorMessage().length()).isLessThanOrEqualTo(1000);
        assertThat(truncatedRow.getErrorStack().length()).isLessThanOrEqualTo(1024);
        assertThat(truncatedRow.getLogsText().length()).isLessThanOrEqualTo(1024);
        assertThat(inserted.get(1).getNodeId()).isNull();
        assertThat(inserted.get(1).getExecutionTenantId()).isNull();

        verify(extJobMapper).updateLastExecutionSnapshot(
                eq("demoJob"),
                any(LocalDateTime.class),
                any(LocalDateTime.class),
                eq(20L),
                eq("FAILED"),
                eq("trace-newer"),
                any(String.class)
        );
    }

    @Test
    @DisplayName("日志异步刷盘生命周期相位应严格早于动态加载器与底座调度管理器")
    void shouldOrderSmartLifecyclePhaseBeforeBootstrapAndEngine() {
        assertThat(storageProvider.getPhase()).isEqualTo(LocalJobLifecycleManager.LIFECYCLE_PHASE - 20);
    }
}
