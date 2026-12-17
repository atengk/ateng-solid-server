package io.github.atengk.solid.ext.ai.audit;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.ai.observability.AiPiiMasker;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.solid.ext.ai.entity.ExtAiAuditLog;
import io.github.atengk.solid.ext.ai.enums.AiAuditInvokeSource;
import io.github.atengk.solid.ext.ai.enums.AiAuditStatus;
import io.github.atengk.solid.ext.ai.mapper.ExtAiAuditLogMapper;
import io.github.atengk.solid.ext.ai.properties.SolidExtAiProperties;
import io.github.atengk.solid.ext.ai.request.AiAuditLogPageQuery;
import io.github.atengk.solid.ext.ai.request.AiAuditSummaryQuery;
import io.github.atengk.solid.ext.ai.support.AiContextSupport;
import io.github.atengk.solid.ext.ai.support.AiOperatorContext;
import io.github.atengk.solid.ext.ai.vo.AiAuditLogVO;
import io.github.atengk.solid.ext.ai.vo.AiAuditSummaryVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * AI 调用永久脱敏审计流水写入、脱敏截断、费用估算与只读分页汇总服务。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Slf4j
@RequiredArgsConstructor
public class AiAuditService {

    private static final BigDecimal ONE_MILLION = new BigDecimal("1000000");
    private static final int DEFAULT_SUMMARY_MAX_CHARS = 256;
    private static final Pattern EXTRA_SK_PATTERN = Pattern.compile("\\b(sk|rk|ak|pk)-[A-Za-z0-9_-]{8,}\\b");
    private static final Pattern EXTRA_PHONE_PATTERN = Pattern.compile("(?<!\\d)(1[3-9]\\d)(\\d{4})(\\d{4})(?!\\d)");
    private static final Pattern EXTRA_KV_SECRET_PATTERN = Pattern.compile(
            "(?i)\\b(api[_-]?key|secret|password|token)\\s*[:=]\\s*([^\\s,;\"']{4,})"
    );

    private final ExtAiAuditLogMapper auditLogMapper;
    private final SolidExtAiProperties properties;

    /**
     * 对输入输出文本强制执行 PII 脱敏与最大 256 字硬截断后落库永久审计流水（任何持久化异常均安全兜底不阻断主链路）。
     *
     * @param command 审计写入指令
     */
    public void recordAudit(AiAuditWriteCommand command) {
        if (command == null || command.tenantId() == null) {
            return;
        }
        try {
            int maxChars = resolveSummaryMaxChars();
            int promptTokens = Math.max(0, command.promptTokens());
            int completionTokens = Math.max(0, command.completionTokens());
            int totalTokens = Math.max(promptTokens + completionTokens, command.totalTokens());

            ExtAiAuditLog entity = new ExtAiAuditLog();
            entity.setTenantId(command.tenantId());
            entity.setTraceId(resolveTraceId(command.traceId()));
            entity.setSessionId(command.sessionId());
            entity.setAssistantId(command.assistantId());
            entity.setUserId(command.userId() != null ? command.userId() : 0L);
            entity.setUsername(resolveUsername(command.username(), command.userId()));
            entity.setInvokeSource((command.invokeSource() != null ? command.invokeSource() : AiAuditInvokeSource.CHAT_STREAM).name());
            entity.setModelId(command.modelId());
            entity.setModelCode(truncateRaw(AiContextSupport.trimToNull(command.modelCode()), 64));
            entity.setModelType(truncateRaw(AiContextSupport.trimToNull(command.modelType()), 32));
            entity.setPromptSummary(maskAndTruncate(command.rawPrompt(), maxChars));
            entity.setResponseSummary(maskAndTruncate(command.rawResponse(), maxChars));
            entity.setPromptTokens(promptTokens);
            entity.setCompletionTokens(completionTokens);
            entity.setTotalTokens(totalTokens);
            entity.setEstimated(command.estimated() ? 1 : 0);
            entity.setEstimatedCost(calculateEstimatedCost(
                    promptTokens,
                    completionTokens,
                    command.inputPricePerMillion(),
                    command.outputPricePerMillion()
            ));
            entity.setFirstTokenMs(command.firstTokenMs());
            entity.setDurationMs(Math.max(0L, command.durationMs()));
            entity.setStatus((command.status() != null ? command.status() : AiAuditStatus.SUCCESS).name());
            entity.setErrorCode(truncateRaw(AiContextSupport.trimToNull(command.errorCode()), 64));
            entity.setErrorMessage(maskAndTruncate(command.errorMessage(), 500));

            TenantContextHolder.runWithTenant(command.tenantId(), () -> auditLogMapper.insert(entity));
        } catch (Exception ex) {
            log.warn("写入 AI 调用脱敏审计流水失败: tenantId={}, source={}, error={}",
                    command.tenantId(), command.invokeSource(), ex.getMessage());
        }
    }

    /**
     * 只读分页查询当前工作租户的 AI 永久脱敏审计流水。
     *
     * @param query    筛选条件
     * @param operator 当前操作人上下文
     * @return 标准分页视图
     */
    public PageResult<AiAuditLogVO> pageLogs(AiAuditLogPageQuery query, AiOperatorContext operator) {
        AiAuditLogPageQuery safeQuery = query != null ? query : new AiAuditLogPageQuery();
        long current = Math.max(1L, safeQuery.getCurrent());
        long size = Math.min(100L, Math.max(1L, safeQuery.getSize()));
        Long workTenantId = operator.workTenantId();

        LambdaQueryWrapper<ExtAiAuditLog> wrapper = Wrappers.<ExtAiAuditLog>lambdaQuery()
                .eq(ExtAiAuditLog::getTenantId, workTenantId);
        if (safeQuery.getUserId() != null) {
            wrapper.eq(ExtAiAuditLog::getUserId, safeQuery.getUserId());
        }
        AiContextSupport.applyContainsLike(wrapper, ExtAiAuditLog::getUsername, safeQuery.getUsername());
        String source = AiContextSupport.trimToNull(safeQuery.getInvokeSource());
        if (source != null) {
            wrapper.eq(ExtAiAuditLog::getInvokeSource, source.toUpperCase(Locale.ROOT));
        }
        if (safeQuery.getModelId() != null) {
            wrapper.eq(ExtAiAuditLog::getModelId, safeQuery.getModelId());
        }
        String modelCode = AiContextSupport.trimToNull(safeQuery.getModelCode());
        if (modelCode != null) {
            wrapper.eq(ExtAiAuditLog::getModelCode, modelCode);
        }
        String status = AiContextSupport.trimToNull(safeQuery.getStatus());
        if (status != null) {
            wrapper.eq(ExtAiAuditLog::getStatus, status.toUpperCase(Locale.ROOT));
        }
        if (safeQuery.getStartTime() != null) {
            wrapper.ge(ExtAiAuditLog::getCreateTime, safeQuery.getStartTime());
        }
        if (safeQuery.getEndTime() != null) {
            wrapper.le(ExtAiAuditLog::getCreateTime, safeQuery.getEndTime());
        }
        wrapper.orderByDesc(ExtAiAuditLog::getCreateTime)
                .orderByDesc(ExtAiAuditLog::getId);

        Page<ExtAiAuditLog> page = TenantContextHolder.runWithTenant(
                workTenantId,
                () -> auditLogMapper.selectPage(new Page<>(current, size), wrapper)
        );
        if (CollectionUtils.isEmpty(page.getRecords())) {
            return PageResult.empty(current, size);
        }
        return AiContextSupport.toPageResult(page, AiAuditService::toVO);
    }

    /**
     * 查询当前工作租户在指定条件下的调用次数、Token 消耗及估算费用汇总。
     *
     * @param query    筛选条件
     * @param operator 当前操作人上下文
     * @return 统计汇总视图
     */
    public AiAuditSummaryVO getSummary(AiAuditSummaryQuery query, AiOperatorContext operator) {
        Long workTenantId = operator.workTenantId();
        AiAuditSummaryQuery safeQuery = query != null ? query : new AiAuditSummaryQuery();
        String invokeSource = AiContextSupport.trimToNull(safeQuery.getInvokeSource());
        String normalizedSource = invokeSource != null ? invokeSource.toUpperCase(Locale.ROOT) : null;

        ExtAiAuditLogMapper.AuditSummaryRow row = TenantContextHolder.runWithTenant(
                workTenantId,
                () -> auditLogMapper.selectTenantSummary(
                        workTenantId,
                        safeQuery.getStartTime(),
                        safeQuery.getEndTime(),
                        safeQuery.getUserId(),
                        safeQuery.getModelId(),
                        normalizedSource
                )
        );
        if (row == null) {
            return AiAuditSummaryVO.builder()
                    .tenantId(workTenantId)
                    .totalEstimatedCost(BigDecimal.ZERO.setScale(6, RoundingMode.HALF_UP))
                    .build();
        }
        return AiAuditSummaryVO.builder()
                .tenantId(workTenantId)
                .totalRequests(safeLong(row.totalRequests()))
                .successRequests(safeLong(row.successRequests()))
                .cancelledRequests(safeLong(row.cancelledRequests()))
                .errorRequests(safeLong(row.errorRequests()))
                .totalPromptTokens(safeLong(row.totalPromptTokens()))
                .totalCompletionTokens(safeLong(row.totalCompletionTokens()))
                .totalTokens(safeLong(row.totalTokens()))
                .totalEstimatedCost(row.totalEstimatedCost() != null
                        ? row.totalEstimatedCost().setScale(6, RoundingMode.HALF_UP)
                        : BigDecimal.ZERO.setScale(6, RoundingMode.HALF_UP))
                .build();
    }

    /**
     * 先经底座 {@link AiPiiMasker} 与追加规则掩码，再严格截断至指定字符上限。
     *
     * @param raw      原始文本
     * @param maxChars 最大允许字符数
     * @return 脱敏截断文本（空白返回 {@code null}）
     */
    public static String maskAndTruncate(String raw, int maxChars) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        String masked = AiPiiMasker.mask(raw.trim());
        if (masked == null) {
            return null;
        }
        masked = EXTRA_SK_PATTERN.matcher(masked).replaceAll("$1-****");
        masked = EXTRA_PHONE_PATTERN.matcher(masked).replaceAll("$1****$3");
        masked = EXTRA_KV_SECRET_PATTERN.matcher(masked).replaceAll("$1=****");
        return truncateRaw(masked, maxChars);
    }

    /**
     * 按输入输出百万 Token 参考单价估算费用（保留 6 位小数）。
     */
    public static BigDecimal calculateEstimatedCost(
            int promptTokens,
            int completionTokens,
            BigDecimal inputPricePerMillion,
            BigDecimal outputPricePerMillion
    ) {
        BigDecimal total = BigDecimal.ZERO;
        if (promptTokens > 0 && inputPricePerMillion != null && inputPricePerMillion.compareTo(BigDecimal.ZERO) > 0) {
            total = total.add(inputPricePerMillion.multiply(BigDecimal.valueOf(promptTokens)).divide(ONE_MILLION, 8, RoundingMode.HALF_UP));
        }
        if (completionTokens > 0 && outputPricePerMillion != null && outputPricePerMillion.compareTo(BigDecimal.ZERO) > 0) {
            total = total.add(outputPricePerMillion.multiply(BigDecimal.valueOf(completionTokens)).divide(ONE_MILLION, 8, RoundingMode.HALF_UP));
        }
        return total.setScale(6, RoundingMode.HALF_UP);
    }

    private int resolveSummaryMaxChars() {
        int configured = properties != null && properties.getAudit() != null
                ? properties.getAudit().getSummaryMaxChars()
                : DEFAULT_SUMMARY_MAX_CHARS;
        return configured > 0 ? Math.min(configured, DEFAULT_SUMMARY_MAX_CHARS) : DEFAULT_SUMMARY_MAX_CHARS;
    }

    private static String resolveTraceId(String explicitTraceId) {
        String trimmed = AiContextSupport.trimToNull(explicitTraceId);
        if (trimmed != null) {
            return truncateRaw(trimmed, 64);
        }
        return truncateRaw(AiContextSupport.trimToNull(MDC.get("traceId")), 64);
    }

    private static String resolveUsername(String rawUsername, Long userId) {
        String trimmed = AiContextSupport.trimToNull(rawUsername);
        if (trimmed != null) {
            return truncateRaw(trimmed, 64);
        }
        return userId != null && userId > 0L ? String.valueOf(userId) : "SYSTEM";
    }

    private static String truncateRaw(String text, int maxChars) {
        if (text == null || maxChars <= 0) {
            return null;
        }
        if (text.length() <= maxChars) {
            return text;
        }
        if (maxChars <= 3) {
            return text.substring(0, maxChars);
        }
        return text.substring(0, maxChars - 3) + "...";
    }

    private static long safeLong(Long value) {
        return value != null ? value : 0L;
    }

    private static AiAuditLogVO toVO(ExtAiAuditLog entity) {
        return AiAuditLogVO.builder()
                .id(entity.getId())
                .tenantId(entity.getTenantId())
                .traceId(entity.getTraceId())
                .sessionId(entity.getSessionId())
                .assistantId(entity.getAssistantId())
                .userId(entity.getUserId())
                .username(entity.getUsername())
                .invokeSource(entity.getInvokeSource())
                .modelId(entity.getModelId())
                .modelCode(entity.getModelCode())
                .modelType(entity.getModelType())
                .promptSummary(entity.getPromptSummary())
                .responseSummary(entity.getResponseSummary())
                .promptTokens(entity.getPromptTokens())
                .completionTokens(entity.getCompletionTokens())
                .totalTokens(entity.getTotalTokens())
                .estimated(Integer.valueOf(1).equals(entity.getEstimated()))
                .estimatedCost(entity.getEstimatedCost())
                .firstTokenMs(entity.getFirstTokenMs())
                .durationMs(entity.getDurationMs())
                .status(entity.getStatus())
                .errorCode(entity.getErrorCode())
                .errorMessage(entity.getErrorMessage())
                .createTime(entity.getCreateTime())
                .build();
    }
}
