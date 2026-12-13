package io.github.atengk.solid.ext.message.scheduler;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.solid.ext.message.entity.ExtMessageLog;
import io.github.atengk.solid.ext.message.mapper.ExtMessageLogMapper;
import io.github.atengk.solid.ext.message.properties.SolidExtMessageProperties;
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
 * {@link MessageLogCleanupScheduler} 低峰两步分批物理清理与分布式互斥锁单元测试。
 *
 * @author Ateng
 * @since 2026-12-13
 */
class MessageLogCleanupSchedulerTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-13T03:45:00Z"), ZoneOffset.UTC);

    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), ExtMessageLog.class);
    }

    @Test
    @DisplayName("抢占锁成功时按 ANSI 两步法分批删除过期台账并在 finally 原子释放锁")
    @SuppressWarnings("unchecked")
    void shouldCleanExpiredLogsInBatchesWhenLockAcquired() {
        ExtMessageLogMapper logMapper = mock(ExtMessageLogMapper.class);
        MessageLogCleanupLock cleanupLock = mock(MessageLogCleanupLock.class);
        ObjectProvider<MessageLogCleanupLock> lockProvider = mock(ObjectProvider.class);
        when(lockProvider.getIfAvailable()).thenReturn(cleanupLock);
        when(cleanupLock.tryAcquire(eq(MessageLogCleanupScheduler.CLEANUP_LOCK_KEY), any(), any()))
                .thenReturn(true);

        SolidExtMessageProperties props = new SolidExtMessageProperties();
        props.setEnabled(true);
        props.setLogRetentionDays(30);

        ExtMessageLog expired1 = new ExtMessageLog();
        expired1.setId(9001L);
        ExtMessageLog expired2 = new ExtMessageLog();
        expired2.setId(9002L);
        Page<ExtMessageLog> page = new Page<>(1, 1000, false);
        page.setRecords(List.of(expired1, expired2));

        when(logMapper.selectPage(any(Page.class), any())).thenReturn(page);
        when(logMapper.deleteByIds(List.of(9001L, 9002L))).thenReturn(2);

        MessageLogCleanupScheduler scheduler = new MessageLogCleanupScheduler(
                logMapper, props, lockProvider, FIXED_CLOCK);
        MessageLogCleanupScheduler.CleanupSummary summary = scheduler.cleanExpiredLogs();

        assertThat(summary.lockAcquired()).isTrue();
        assertThat(summary.deletedLogs()).isEqualTo(2L);
        verify(logMapper).deleteByIds(List.of(9001L, 9002L));
        verify(cleanupLock).release(eq(MessageLogCleanupScheduler.CLEANUP_LOCK_KEY), any());
    }

    @Test
    @DisplayName("分布式互斥锁已被其他节点持有时跳过本轮清理")
    @SuppressWarnings("unchecked")
    void shouldSkipCleanupWhenDistributedLockBusy() {
        ExtMessageLogMapper logMapper = mock(ExtMessageLogMapper.class);
        MessageLogCleanupLock cleanupLock = mock(MessageLogCleanupLock.class);
        ObjectProvider<MessageLogCleanupLock> lockProvider = mock(ObjectProvider.class);
        when(lockProvider.getIfAvailable()).thenReturn(cleanupLock);
        when(cleanupLock.tryAcquire(any(), any(), any())).thenReturn(false);

        SolidExtMessageProperties props = new SolidExtMessageProperties();
        props.setEnabled(true);

        MessageLogCleanupScheduler scheduler = new MessageLogCleanupScheduler(
                logMapper, props, lockProvider, FIXED_CLOCK);
        MessageLogCleanupScheduler.CleanupSummary summary = scheduler.cleanExpiredLogs();

        assertThat(summary.lockAcquired()).isFalse();
        assertThat(summary.deletedLogs()).isZero();
        verifyNoInteractions(logMapper);
    }
}
