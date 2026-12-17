package io.github.atengk.solid.ext.document.scheduler;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.storage.model.PrefixCleanupResult;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.ext.document.entity.ExtDocRecord;
import io.github.atengk.solid.ext.document.mapper.ExtDocRecordMapper;
import io.github.atengk.solid.ext.document.properties.SolidExtDocumentProperties;
import io.github.atengk.solid.ext.document.support.DocumentObjectKeySupport;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link DocumentCleanupScheduler} 三阶段正交清理与前缀白名单边界单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class DocumentCleanupSchedulerTest {

    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""),
                ExtDocRecord.class
        );
    }

    @Test
    @DisplayName("定时清理严格仅清扫临时与标准前缀，严禁触碰永久归档、模板和印章前缀")
    void shouldSweepOnlyAllowedPrefixesAndSkipWhenDisabled() {
        ExtDocRecordMapper recordMapper = mock(ExtDocRecordMapper.class);
        StorageOperations storage = mock(StorageOperations.class);
        DocCleanupLock lock = mock(DocCleanupLock.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<StorageOperations> storageProvider = mock(ObjectProvider.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<DocCleanupLock> lockProvider = mock(ObjectProvider.class);

        SolidExtDocumentProperties props = new SolidExtDocumentProperties();
        props.setEnabled(false);
        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-17T03:55:00Z"), ZoneId.of("Asia/Shanghai"));

        DocumentCleanupScheduler disabledScheduler = new DocumentCleanupScheduler(
                recordMapper, props, storageProvider, lockProvider, fixedClock
        );
        DocumentCleanupScheduler.CleanupSummary skipped = disabledScheduler.runCleanup();
        assertThat(skipped.lockAcquired()).isFalse();
        verify(storage, never()).cleanExpiredObjects(anyString(), any(Duration.class));

        props.setEnabled(true);
        props.setTrialRetentionHours(24);
        props.setStandardRetentionDays(7);
        props.setTmpInputOrphanTtl(Duration.ofHours(24));

        when(storageProvider.getIfAvailable()).thenReturn(storage);
        when(lockProvider.getIfAvailable()).thenReturn(lock);
        when(lock.tryAcquire(anyString(), anyString(), any(Duration.class))).thenReturn(true);

        ExtDocRecord expired = new ExtDocRecord();
        expired.setId(101L);
        expired.setArtifactObjectKey("doc/artifact/trial/200/20261215/abc.pdf");
        Page<ExtDocRecord> expiredPage = new Page<>(1, 1000, false);
        expiredPage.setRecords(List.of(expired));

        Page<ExtDocRecord> emptyPage = new Page<>(1, 1000, false);
        emptyPage.setRecords(List.of());

        when(recordMapper.selectPage(any(), any())).thenReturn(expiredPage, emptyPage);
        when(recordMapper.update(isNull(), any())).thenReturn(1);
        when(storage.delete(expired.getArtifactObjectKey())).thenReturn(true);

        PrefixCleanupResult sweptResult = new PrefixCleanupResult();
        sweptResult.setDeletedCount(2L);
        when(storage.cleanExpiredObjects(anyString(), any(Duration.class))).thenReturn(sweptResult);

        DocumentCleanupScheduler scheduler = new DocumentCleanupScheduler(
                recordMapper, props, storageProvider, lockProvider, fixedClock
        );
        DocumentCleanupScheduler.CleanupSummary summary = scheduler.runCleanup();

        assertThat(summary.lockAcquired()).isTrue();
        assertThat(summary.cleanedArtifacts()).isEqualTo(1L);
        assertThat(summary.sweptTmpInputOrphans()).isEqualTo(2L);
        assertThat(summary.sweptTrialOrphans()).isEqualTo(2L);
        assertThat(summary.sweptStandardOrphans()).isEqualTo(2L);

        ArgumentCaptor<String> prefixCaptor = ArgumentCaptor.forClass(String.class);
        verify(storage, times(3)).cleanExpiredObjects(prefixCaptor.capture(), any(Duration.class));
        assertThat(prefixCaptor.getAllValues()).containsExactly(
                DocumentObjectKeySupport.PREFIX_TMP_INPUT,
                DocumentObjectKeySupport.PREFIX_ARTIFACT_TRIAL,
                DocumentObjectKeySupport.PREFIX_ARTIFACT_STANDARD
        );
        assertThat(prefixCaptor.getAllValues()).doesNotContain(
                DocumentObjectKeySupport.PREFIX_ARTIFACT_PERMANENT,
                DocumentObjectKeySupport.PREFIX_TEMPLATE,
                DocumentObjectKeySupport.PREFIX_SEAL
        );
        verify(lock).release(anyString(), anyString());
    }

    @Test
    @DisplayName("本地互斥锁支持并发抢占互斥与令牌安全释放")
    void shouldEnforceTokenSafeLocalLock() {
        LocalDocCleanupLock localLock = new LocalDocCleanupLock();
        assertThat(localLock.tryAcquire("k1", "tok-a", Duration.ofSeconds(10))).isTrue();
        assertThat(localLock.tryAcquire("k1", "tok-b", Duration.ofSeconds(10))).isFalse();

        localLock.release("k1", "tok-b");
        assertThat(localLock.tryAcquire("k1", "tok-c", Duration.ofSeconds(10))).isFalse();

        localLock.release("k1", "tok-a");
        assertThat(localLock.tryAcquire("k1", "tok-c", Duration.ofSeconds(10))).isTrue();
    }
}
