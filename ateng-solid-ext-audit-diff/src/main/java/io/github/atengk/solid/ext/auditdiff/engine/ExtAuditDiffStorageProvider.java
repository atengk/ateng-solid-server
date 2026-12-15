package io.github.atengk.solid.ext.auditdiff.engine;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.auditdiff.model.AuditDiffItem;
import io.github.atengk.boot.auditdiff.model.AuditDiffRecord;
import io.github.atengk.boot.auditdiff.spi.AuditDiffStorageProvider;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.auditdiff.entity.ExtAuditDiff;
import io.github.atengk.solid.ext.auditdiff.mapper.ExtAuditDiffMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code ext_audit_diff} 字段级变更审计只读持久化存储器（旁路隔离，异常仅记告警绝不回滚主业务）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Slf4j
@RequiredArgsConstructor
public class ExtAuditDiffStorageProvider implements AuditDiffStorageProvider {

    private static final int MAX_TRACE_ID_LEN = 64;
    private static final int MAX_BIZ_TYPE_LEN = 64;
    private static final int MAX_BIZ_NAME_LEN = 64;
    private static final int MAX_BIZ_ID_LEN = 64;
    private static final int MAX_BIZ_LABEL_LEN = 128;
    private static final int MAX_OPERATOR_NAME_LEN = 64;
    private static final int MAX_SUMMARY_LEN = 512;

    private final ExtAuditDiffMapper extAuditDiffMapper;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Override
    public void store(AuditDiffRecord record) {
        if (record == null || !StringUtils.hasText(record.getBizType())) {
            return;
        }
        try {
            Map<String, Object> rawExtra = record.getExtra();
            Long tenantId = resolveTargetTenantId(record, rawExtra);
            String bizLabel = extractBizLabel(rawExtra);
            String extraJson = serializeCleanExtra(rawExtra);
            String diffItemsJson = serializeDiffItems(record.getItems());

            LocalDateTime now = LocalDateTime.now(clock);
            LocalDateTime occurredAt = record.getOccurredAt() != null ? record.getOccurredAt() : now;
            String operatorName = truncateOrNull(record.getOperatorUserName(), MAX_OPERATOR_NAME_LEN);
            OperateTypeEnum operateType = record.getOperateType() != null ? record.getOperateType() : OperateTypeEnum.OTHER;

            ExtAuditDiff entity = new ExtAuditDiff();
            entity.setTenantId(tenantId);
            entity.setTraceId(truncateOrNull(record.getTraceId(), MAX_TRACE_ID_LEN));
            entity.setBizType(truncateOrDefault(record.getBizType(), MAX_BIZ_TYPE_LEN, "unknown"));
            entity.setBizName(truncateOrDefault(record.getBizName(), MAX_BIZ_NAME_LEN, entity.getBizType()));
            entity.setBizId(truncateOrDefault(record.getBizId(), MAX_BIZ_ID_LEN, ""));
            entity.setBizLabel(bizLabel);
            entity.setOperateType(operateType.getCode());
            entity.setOperatorUserId(parseNullableLong(record.getOperatorUserId()));
            entity.setOperatorUserName(operatorName);
            entity.setOriginalUserId(parseNullableLong(record.getOriginalUserId()));
            entity.setRunAs(record.isRunAs() ? 1 : 0);
            entity.setChangedCount(Math.max(0, record.getChangedCount()));
            entity.setTotalChangedCount(Math.max(0, record.getTotalChangedCount()));
            entity.setTruncated(record.isTruncated() ? 1 : 0);
            entity.setChangeSummary(truncateOrDefault(record.getSummary(), MAX_SUMMARY_LEN, ""));
            entity.setDiffItemsJson(diffItemsJson);
            entity.setExtraJson(extraJson);
            entity.setOccurredAt(occurredAt);
            entity.setCreateBy(operatorName != null ? operatorName : "SYSTEM");
            entity.setCreateTime(now);
            entity.setUpdateTime(now);

            TenantContextHolder.runWithTenant(tenantId, () -> extAuditDiffMapper.insert(entity));
        } catch (Throwable ex) {
            log.warn("字段变更审计记录异步落盘失败，已旁路隔离不影响主业务: bizType={}, bizId={}, traceId={}, error={}",
                    record.getBizType(), record.getBizId(), record.getTraceId(), ex.getMessage(), ex);
        }
    }

    private static Long resolveTargetTenantId(AuditDiffRecord record, Map<String, Object> extra) {
        if (extra != null) {
            Long override = parseObjectLong(extra.get(AuditDiffInternalKeys.TENANT_ID_OVERRIDE));
            if (override != null) {
                return override;
            }
        }
        Long fromRecord = parseNullableLong(record.getTenantId());
        return fromRecord != null ? fromRecord : SolidConstants.PLATFORM_TENANT_ID;
    }

    private static String extractBizLabel(Map<String, Object> extra) {
        if (extra == null) {
            return null;
        }
        Object raw = extra.get(AuditDiffInternalKeys.BIZ_LABEL);
        if (raw == null) {
            return null;
        }
        return truncateOrNull(String.valueOf(raw), MAX_BIZ_LABEL_LEN);
    }

    private String serializeDiffItems(List<AuditDiffItem> items) throws JsonProcessingException {
        List<AuditDiffItem> safeItems = items == null ? Collections.emptyList() : items;
        return objectMapper.writeValueAsString(safeItems);
    }

    private String serializeCleanExtra(Map<String, Object> extra) throws JsonProcessingException {
        if (extra == null || extra.isEmpty()) {
            return null;
        }
        Map<String, Object> clean = new LinkedHashMap<>(extra.size());
        for (Map.Entry<String, Object> entry : extra.entrySet()) {
            String key = entry.getKey();
            if (key == null
                    || AuditDiffInternalKeys.BIZ_LABEL.equals(key)
                    || AuditDiffInternalKeys.TENANT_ID_OVERRIDE.equals(key)) {
                continue;
            }
            clean.put(key, entry.getValue());
        }
        return clean.isEmpty() ? null : objectMapper.writeValueAsString(clean);
    }

    private static Long parseObjectLong(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number num) {
            return num.longValue();
        }
        return parseNullableLong(String.valueOf(value));
    }

    private static Long parseNullableLong(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static String truncateOrNull(String raw, int maxLen) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
    }

    private static String truncateOrDefault(String raw, int maxLen, String defaultValue) {
        String truncated = truncateOrNull(raw, maxLen);
        return truncated != null ? truncated : defaultValue;
    }
}
