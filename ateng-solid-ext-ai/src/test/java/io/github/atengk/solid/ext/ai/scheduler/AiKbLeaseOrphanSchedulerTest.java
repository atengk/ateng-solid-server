package io.github.atengk.solid.ext.ai.scheduler;

import io.github.atengk.solid.ext.ai.entity.ExtAiKbDoc;
import io.github.atengk.solid.ext.ai.mapper.ExtAiKbDocMapper;
import io.github.atengk.solid.ext.ai.properties.SolidExtAiProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link AiKbLeaseOrphanScheduler} 5 分钟摄取租约超时孤儿文档转 {@code FAILED} 且禁自动重跑单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class AiKbLeaseOrphanSchedulerTest {

    @Test
    @DisplayName("超时未决 INDEXING 文档应直接转为 FAILED 等待人工重试且绝不自动循环重跑")
    void shouldMarkExpiredIndexingDocsAsFailedWithoutRetrying() {
        ExtAiKbDocMapper docMapper = mock(ExtAiKbDocMapper.class);
        SolidExtAiProperties props = new SolidExtAiProperties();

        ExtAiKbDoc expired1 = new ExtAiKbDoc();
        expired1.setId(5001L);
        expired1.setTenantId(100L);
        expired1.setLeaseExpireAt(LocalDateTime.now().minusMinutes(6));

        ExtAiKbDoc expired2 = new ExtAiKbDoc();
        expired2.setId(5002L);
        expired2.setTenantId(200L);
        expired2.setLeaseExpireAt(LocalDateTime.now().minusMinutes(10));

        when(docMapper.selectExpiredIndexingDocs(any(LocalDateTime.class), eq(200)))
                .thenReturn(List.of(expired1, expired2));
        when(docMapper.markLeaseExpiredAsFailed(
                eq(5001L), eq(100L), any(LocalDateTime.class), eq(AiKbLeaseOrphanScheduler.LEASE_EXPIRED_ERROR_MESSAGE)
        )).thenReturn(1);
        when(docMapper.markLeaseExpiredAsFailed(
                eq(5002L), eq(200L), any(LocalDateTime.class), eq(AiKbLeaseOrphanScheduler.LEASE_EXPIRED_ERROR_MESSAGE)
        )).thenReturn(1);

        AiKbLeaseOrphanScheduler scheduler = new AiKbLeaseOrphanScheduler(docMapper, props);
        int transitioned = scheduler.scanExpiredLeases();

        assertThat(transitioned).isEqualTo(2);
        verify(docMapper, times(1)).selectExpiredIndexingDocs(any(LocalDateTime.class), anyInt());
        verify(docMapper, times(1)).markLeaseExpiredAsFailed(
                eq(5001L), eq(100L), any(LocalDateTime.class), eq(AiKbLeaseOrphanScheduler.LEASE_EXPIRED_ERROR_MESSAGE)
        );
        verify(docMapper, times(1)).markLeaseExpiredAsFailed(
                eq(5002L), eq(200L), any(LocalDateTime.class), eq(AiKbLeaseOrphanScheduler.LEASE_EXPIRED_ERROR_MESSAGE)
        );
        verifyNoMoreInteractions(docMapper);
    }
}
