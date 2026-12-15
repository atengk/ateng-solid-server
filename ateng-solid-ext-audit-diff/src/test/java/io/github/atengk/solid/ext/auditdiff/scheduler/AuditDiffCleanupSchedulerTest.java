package io.github.atengk.solid.ext.auditdiff.scheduler;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.solid.ext.auditdiff.entity.ExtAuditDiff;
import io.github.atengk.solid.ext.auditdiff.mapper.ExtAuditDiffMapper;
import io.github.atengk.solid.ext.auditdiff.properties.SolidExtAuditDiffProperties;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link AuditDiffCleanupScheduler} ANSI 两步分批清理、永久保留短路与分布式互斥锁单元测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class AuditDiffCleanupSchedulerTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-15T03:50:00Z"), ZoneOffset.UTC);

    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), ExtAuditDiff.class);
    }

    @Test
    @DisplayName("抢占分布式锁成功时按 ANSI 两步法分批删除过期记录并在 finally 释放锁")
    @SuppressWarnings("unchecked")
    void shouldDeleteExpiredRecordsInBatchesAndReleaseLock() {
        ExtAuditDiffMapper mapper = mock(ExtAuditDiffMapper.class);
        AuditDiffCleanupLock lock = mock(AuditDiffCleanupLock.class);
        ObjectProvider<AuditDiffCleanupLock> lockProvider = mock(ObjectProvider.class);
        when(lockProvider.getIfAvailable()).thenReturn(lock);
        when(lock.tryAcquire(eq(AuditDiffCleanupScheduler.CLEANUP_LOCK_KEY), any(), any())).thenReturn(true);

        SolidExtAuditDiffProperties props = new SolidExtAuditDiffProperties();
        props.setEnabled(true);
        props.setRetentionDays(180);

        ExtAuditDiff expired1 = new ExtAuditDiff();
        expired1.setId(8001L);
        ExtAuditDiff expired2 = new ExtAuditDiff();
        expired2.setId(8002L);
        Page<ExtAuditDiff> page = new Page<>(1, AuditDiffCleanupScheduler.BATCH_SIZE, false);
        page.setRecords(List.of(expired1, expired2));

        when(mapper.selectPage(any(Page.class), any())).thenReturn(page);
        when(mapper.deleteByIds(List.of(8001L, 8002L))).thenReturn(2);

        AuditDiffCleanupScheduler scheduler = new AuditDiffCleanupScheduler(mapper, props, lockProvider, FIXED_CLOCK);
        AuditDiffCleanupScheduler.CleanupSummary summary = scheduler.cleanExpiredRecords();

        assertThat(summary.lockAcquired()).isTrue();
        assertThat(summary.deletedRecords()).isEqualTo(2L);
        verify(mapper).deleteByIds(List.of(8001L, 8002L));
        verify(lock).release(eq(AuditDiffCleanupScheduler.CLEANUP_LOCK_KEY), any());
    }

    @Test
    @DisplayName("retention-days <= 0 永久保留或未抢占到锁时应当安全短路零操作")
    @SuppressWarnings("unchecked")
    void shouldShortCircuitWhenPermanentRetentionOrLockBusy() {
        ExtAuditDiffMapper mapper = mock(ExtAuditDiffMapper.class);
        AuditDiffCleanupLock lock = mock(AuditDiffCleanupLock.class);
        ObjectProvider<AuditDiffCleanupLock> lockProvider = mock(ObjectProvider.class);
        when(lockProvider.getIfAvailable()).thenReturn(lock);

        SolidExtAuditDiffProperties permanentProps = new SolidExtAuditDiffProperties();
        permanentProps.setEnabled(true);
        permanentProps.setRetentionDays(0);
        AuditDiffCleanupScheduler permanentScheduler = new AuditDiffCleanupScheduler(
                mapper, permanentProps, lockProvider, FIXED_CLOCK);
        AuditDiffCleanupScheduler.CleanupSummary permanentSummary = permanentScheduler.cleanExpiredRecords();
        assertThat(permanentSummary.lockAcquired()).isFalse();
        assertThat(permanentSummary.deletedRecords()).isZero();
        verifyNoInteractions(lock);
        verifyNoInteractions(mapper);

        SolidExtAuditDiffProperties enabledProps = new SolidExtAuditDiffProperties();
        enabledProps.setEnabled(true);
        enabledProps.setRetentionDays(180);
        when(lock.tryAcquire(any(), any(), any())).thenReturn(false);
        AuditDiffCleanupScheduler busyScheduler = new AuditDiffCleanupScheduler(
                mapper, enabledProps, lockProvider, FIXED_CLOCK);
        AuditDiffCleanupScheduler.CleanupSummary busySummary = busyScheduler.cleanExpiredRecords();
        assertThat(busySummary.lockAcquired()).isFalse();
        assertThat(busySummary.deletedRecords()).isZero();
        verifyNoInteractions(mapper);
    }
}
