package io.github.atengk.solid.ext.ai.audit;

import io.github.atengk.boot.storage.model.PrefixCleanupResult;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.ext.ai.entity.ExtAiAuditLog;
import io.github.atengk.solid.ext.ai.enums.AiAuditInvokeSource;
import io.github.atengk.solid.ext.ai.enums.AiAuditStatus;
import io.github.atengk.solid.ext.ai.mapper.ExtAiAuditLogMapper;
import io.github.atengk.solid.ext.ai.properties.SolidExtAiProperties;
import io.github.atengk.solid.ext.ai.scheduler.AiAuditAndTmpCleanupScheduler;
import io.github.atengk.solid.ext.ai.support.AiKbObjectKeySupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link AiAuditService} PII 脱敏截断（{@code <= 256}）与 {@link AiAuditAndTmpCleanupScheduler}
 * 仅清理过期审计及 {@code ext-ai/tmp/}（绝不触碰 {@code ext-ai/kb/}）单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class AiAuditServiceAndCleanupTest {

    @Test
    @DisplayName("审计流水应强制脱敏手机号/邮箱/sk密钥、截断至256字并计算参考费用")
    void shouldMaskPiiTruncateSummaryAndComputeCost() {
        ExtAiAuditLogMapper mapper = mock(ExtAiAuditLogMapper.class);
        SolidExtAiProperties props = new SolidExtAiProperties();
        AiAuditService service = new AiAuditService(mapper, props);

        String noisyPrompt = "请核对客户手机 13812345678 与邮箱 user@example.com，网关密钥 sk-testsecret1234567890abcd。"
                + "A".repeat(300);

        service.recordAudit(AiAuditWriteCommand.builder()
                .tenantId(100L)
                .userId(1001L)
                .username("alice")
                .invokeSource(AiAuditInvokeSource.CHAT_STREAM)
                .modelId(10L)
                .modelCode("gpt-4o-mini")
                .modelType("CHAT")
                .inputPricePerMillion(new BigDecimal("1.500000"))
                .outputPricePerMillion(new BigDecimal("6.000000"))
                .rawPrompt(noisyPrompt)
                .rawResponse("已完成验证，令牌 sk-respsecret1234567890abcd")
                .promptTokens(1000)
                .completionTokens(500)
                .totalTokens(1500)
                .estimated(false)
                .firstTokenMs(120L)
                .durationMs(850L)
                .status(AiAuditStatus.SUCCESS)
                .build());

        ArgumentCaptor<ExtAiAuditLog> captor = ArgumentCaptor.forClass(ExtAiAuditLog.class);
        verify(mapper, times(1)).insert(captor.capture());
        ExtAiAuditLog saved = captor.getValue();

        assertThat(saved.getPromptSummary()).hasSizeLessThanOrEqualTo(256);
        assertThat(saved.getPromptSummary()).doesNotContain("13812345678");
        assertThat(saved.getPromptSummary()).doesNotContain("user@example.com");
        assertThat(saved.getPromptSummary()).doesNotContain("sk-testsecret1234567890abcd");
        assertThat(saved.getResponseSummary()).doesNotContain("sk-respsecret1234567890abcd");
        assertThat(saved.getEstimatedCost()).isEqualByComparingTo("0.004500");
    }

    @Test
    @DisplayName("凌晨低峰清理器应分批删除超期审计，且仅扫描 ext-ai/tmp/ 绝不触碰 ext-ai/kb/")
    void shouldCleanupExpiredAuditsAndOnlyTmpPrefix() {
        ExtAiAuditLogMapper auditMapper = mock(ExtAiAuditLogMapper.class);
        StorageOperations storage = mock(StorageOperations.class);
        SolidExtAiProperties props = new SolidExtAiProperties();
        props.getAudit().setRetentionDays(90);
        props.getAudit().setCleanupBatchSize(2);
        props.getUpload().setTmpOrphanTtl(Duration.ofHours(24));

        when(auditMapper.selectExpiredIds(any(LocalDateTime.class), eq(2)))
                .thenReturn(List.of(1L, 2L))
                .thenReturn(List.of(3L));
        when(auditMapper.deleteByIds(any())).thenReturn(2, 1);
        when(storage.cleanExpiredObjects(eq(AiKbObjectKeySupport.TMP_PREFIX), eq(Duration.ofHours(24))))
                .thenReturn(new PrefixCleanupResult());

        StaticListableBeanFactory bf = new StaticListableBeanFactory();
        bf.addBean("storage", storage);

        AiAuditAndTmpCleanupScheduler scheduler = new AiAuditAndTmpCleanupScheduler(
                auditMapper,
                props,
                bf.getBeanProvider(StringRedisTemplate.class),
                bf.getBeanProvider(StorageOperations.class)
        );
        int deleted = scheduler.runDailyCleanup();

        assertThat(deleted).isEqualTo(3);
        verify(auditMapper, times(2)).selectExpiredIds(any(LocalDateTime.class), anyInt());
        verify(storage, times(1)).cleanExpiredObjects(AiKbObjectKeySupport.TMP_PREFIX, Duration.ofHours(24));
        verify(storage, never()).cleanExpiredObjects(eq(AiKbObjectKeySupport.KB_PREFIX), any());
    }
}
