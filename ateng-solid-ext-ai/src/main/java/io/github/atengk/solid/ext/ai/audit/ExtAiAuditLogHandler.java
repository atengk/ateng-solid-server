package io.github.atengk.solid.ext.ai.audit;

import io.github.atengk.boot.ai.observability.AiAuditLogHandler;
import io.github.atengk.boot.ai.observability.AiAuditRecord;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.ai.enums.AiAuditInvokeSource;
import io.github.atengk.solid.ext.ai.enums.AiAuditStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;

import java.util.Map;

/**
 * 适配 {@code ateng-boot-ai} {@link AiAuditLogHandler} SPI，兜底转存非 {@code ext-ai} 主链路直接托管的底层模型调用流水，
 * 同时通过元数据标识避免重复落库。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RequiredArgsConstructor
public class ExtAiAuditLogHandler implements AiAuditLogHandler {

    /**
     * 标识某次调用已由 {@code ext-ai} 主业务链路托管落库（跳过底座监听器兜底写入避免双写重复）
     */
    public static final String META_EXT_AI_MANAGED = "extAiAuditManaged";

    private final AiAuditService auditService;

    @Override
    public void handle(AiAuditRecord record) {
        if (record == null) {
            return;
        }
        Map<String, Object> metadata = record.getMetadata();
        if (metadata != null && Boolean.TRUE.equals(metadata.get(META_EXT_AI_MANAGED))) {
            return;
        }
        Long tenantId = parseNonNegativeLong(record.getTenantId(), SolidConstants.PLATFORM_TENANT_ID);
        Long userId = parseNonNegativeLong(record.getUserId(), 0L);

        AiAuditStatus status = mapStatus(record.getStatus());
        auditService.recordAudit(AiAuditWriteCommand.builder()
                .tenantId(tenantId)
                .traceId(record.getTraceId())
                .userId(userId)
                .username(userId > 0L ? String.valueOf(userId) : "SYSTEM")
                .invokeSource(AiAuditInvokeSource.SPI_CHAT)
                .modelCode(record.getModelName())
                .rawPrompt(record.getPromptText())
                .rawResponse(record.getResponseText())
                .promptTokens(record.getPromptTokens() != null ? record.getPromptTokens() : 0)
                .completionTokens(record.getCompletionTokens() != null ? record.getCompletionTokens() : 0)
                .totalTokens(record.getTotalTokens() != null ? record.getTotalTokens() : 0)
                .estimated(record.isEstimated())
                .durationMs(record.getDurationMs())
                .status(status)
                .errorMessage(record.getErrorMessage())
                .build());
    }

    private static AiAuditStatus mapStatus(String raw) {
        if (AiAuditRecord.STATUS_CANCELLED.equalsIgnoreCase(raw)) {
            return AiAuditStatus.CANCELLED;
        }
        if (AiAuditRecord.STATUS_CLIENT_ABORTED.equalsIgnoreCase(raw)) {
            return AiAuditStatus.CLIENT_ABORTED;
        }
        if (AiAuditRecord.STATUS_ERROR.equalsIgnoreCase(raw)) {
            return AiAuditStatus.ERROR;
        }
        return AiAuditStatus.SUCCESS;
    }

    private static Long parseNonNegativeLong(String raw, long fallback) {
        if (!StringUtils.hasText(raw)) {
            return fallback;
        }
        try {
            long val = Long.parseLong(raw.trim());
            return val >= 0L ? val : fallback;
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }
}
