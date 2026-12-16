package io.github.atengk.solid.ext.auditdiff.engine;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.auditdiff.enums.DiffChangeType;
import io.github.atengk.boot.auditdiff.enums.DiffProtectionMode;
import io.github.atengk.boot.auditdiff.model.AuditDiffItem;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.auditdiff.enums.ExtAuditDiffResultCode;
import io.github.atengk.solid.ext.auditdiff.vo.AuditDiffItemVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 详情出参对比明细组装器：还原结构化条项列表、将同路径纯集合增删条项归并为单行芯片集合，
 * 并对 {@code ENCRYPTED} 与 {@code REDACTED} 受保护字段强制置空原始值完成纵深防泄。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Slf4j
@RequiredArgsConstructor
public class AuditDiffItemAssembler {

    private static final String COLLECTION_PATH_SUFFIX = "[]";
    private static final TypeReference<List<AuditDiffItem>> DIFF_ITEM_LIST_TYPE = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, Object>> EXTRA_MAP_TYPE = new TypeReference<>() {
    };

    private final ObjectMapper objectMapper;

    /**
     * 解析持久化的变更条项 JSON 并组装详情响应条目列表。
     *
     * @param diffItemsJson {@code ext_audit_diff.diff_items_json} 字符串
     * @return 归并及纵深脱敏后的视图列表
     */
    public List<AuditDiffItemVO> parseAndAssemble(String diffItemsJson) {
        if (!StringUtils.hasText(diffItemsJson)) {
            return Collections.emptyList();
        }
        try {
            List<AuditDiffItem> items = objectMapper.readValue(diffItemsJson, DIFF_ITEM_LIST_TYPE);
            return assemble(items);
        } catch (Exception ex) {
            throw new BusinessException(
                    ExtAuditDiffResultCode.AUDIT_DIFF_DESERIALIZE_FAILED,
                    "变更审计明细解析失败"
            );
        }
    }

    /**
     * 安全反序列化扩展元数据 JSON（损坏或非对象格式时降级返回空映射，不阻断主详情查看）。
     *
     * @param extraJson {@code ext_audit_diff.extra_json} 字符串
     * @return 不可变扩展元数据映射
     */
    public Map<String, Object> parseExtra(String extraJson) {
        if (!StringUtils.hasText(extraJson)) {
            return Collections.emptyMap();
        }
        try {
            Map<String, Object> parsed = objectMapper.readValue(extraJson, EXTRA_MAP_TYPE);
            return parsed == null || parsed.isEmpty()
                    ? Collections.emptyMap()
                    : Collections.unmodifiableMap(parsed);
        } catch (Exception ex) {
            log.warn("扩展审计元数据 JSON 解析异常，已安全降级为空映射: error={}", ex.getMessage());
            return Collections.emptyMap();
        }
    }

    /**
     * 对原始结构化条项列表执行按字段路径的集合芯片归并与纵深脱敏。
     *
     * @param items 持久化保真还原的变更条目列表
     * @return 详情出参条目列表
     */
    public List<AuditDiffItemVO> assemble(List<AuditDiffItem> items) {
        if (CollectionUtils.isEmpty(items)) {
            return Collections.emptyList();
        }

        // 1. 按归一化基路径（剥离末尾 "[]" 显式集合后缀）保序分组，准备识别单/多元素集合芯片组
        Map<String, List<AuditDiffItem>> grouped = new LinkedHashMap<>();
        for (AuditDiffItem item : items) {
            if (item == null) {
                continue;
            }
            String groupKey = normalizeBasePath(item.getFieldPath(), item.getFieldName());
            grouped.computeIfAbsent(groupKey, ignored -> new ArrayList<>()).add(item);
        }

        List<AuditDiffItemVO> assembled = new ArrayList<>(grouped.size());
        for (Map.Entry<String, List<AuditDiffItem>> entry : grouped.entrySet()) {
            List<AuditDiffItem> group = entry.getValue();
            if (isCollectionGroup(group)) {
                assembled.add(mergeCollectionGroup(group, entry.getKey()));
            } else {
                for (AuditDiffItem item : group) {
                    assembled.add(toSingleItemVO(item));
                }
            }
        }
        return Collections.unmodifiableList(assembled);
    }

    private static String normalizeBasePath(String fieldPath, String fieldName) {
        String candidate = StringUtils.hasText(fieldPath) ? fieldPath.trim() : String.valueOf(fieldName);
        if (candidate.endsWith(COLLECTION_PATH_SUFFIX) && candidate.length() > COLLECTION_PATH_SUFFIX.length()) {
            return candidate.substring(0, candidate.length() - COLLECTION_PATH_SUFFIX.length());
        }
        return candidate;
    }

    private static boolean hasExplicitCollectionMarker(AuditDiffItem item) {
        return item != null
                && StringUtils.hasText(item.getFieldPath())
                && item.getFieldPath().trim().endsWith(COLLECTION_PATH_SUFFIX);
    }

    private static boolean isCollectionGroup(List<AuditDiffItem> group) {
        if (group.isEmpty()) {
            return false;
        }
        boolean hasMarker = false;
        for (AuditDiffItem item : group) {
            if (item.getChangeType() != DiffChangeType.ADDED && item.getChangeType() != DiffChangeType.REMOVED) {
                return false;
            }
            if (hasExplicitCollectionMarker(item)) {
                hasMarker = true;
            }
        }
        return hasMarker || group.size() > 1;
    }

    private static AuditDiffItemVO mergeCollectionGroup(List<AuditDiffItem> group, String baseFieldPath) {
        AuditDiffItem first = group.getFirst();
        List<String> addedItems = new ArrayList<>();
        List<String> removedItems = new ArrayList<>();
        DiffProtectionMode highestMode = DiffProtectionMode.NONE;
        boolean anyTruncated = false;

        for (AuditDiffItem item : group) {
            highestMode = higherProtection(highestMode, item.getProtectionMode());
            anyTruncated = anyTruncated || item.isTruncated();
            if (item.getChangeType() == DiffChangeType.ADDED) {
                String chip = chooseChipText(item.getNewDisplayValue(), item.getNewRawValue());
                if (chip != null) {
                    addedItems.add(chip);
                }
            } else if (item.getChangeType() == DiffChangeType.REMOVED) {
                String chip = chooseChipText(item.getOldDisplayValue(), item.getOldRawValue());
                if (chip != null) {
                    removedItems.add(chip);
                }
            }
        }

        String mergedChangeType;
        if (!addedItems.isEmpty() && !removedItems.isEmpty()) {
            mergedChangeType = DiffChangeType.MODIFIED.name();
        } else if (!addedItems.isEmpty()) {
            mergedChangeType = DiffChangeType.ADDED.name();
        } else {
            mergedChangeType = DiffChangeType.REMOVED.name();
        }

        boolean masked = highestMode != DiffProtectionMode.NONE;
        return AuditDiffItemVO.builder()
                .fieldPath(baseFieldPath)
                .fieldName(first.getFieldName())
                .fieldLabel(first.getFieldLabel())
                .changeType(mergedChangeType)
                .protectionMode(highestMode.name())
                .masked(masked)
                .truncated(anyTruncated)
                .order(first.getOrder())
                .oldDisplayValue(null)
                .newDisplayValue(null)
                .oldRawValue(null)
                .newRawValue(null)
                .addedItems(Collections.unmodifiableList(addedItems))
                .removedItems(Collections.unmodifiableList(removedItems))
                .build();
    }

    private static AuditDiffItemVO toSingleItemVO(AuditDiffItem item) {
        DiffProtectionMode mode = item.getProtectionMode() != null
                ? item.getProtectionMode()
                : DiffProtectionMode.NONE;
        DiffChangeType changeType = item.getChangeType() != null
                ? item.getChangeType()
                : DiffChangeType.MODIFIED;
        boolean masked = mode != DiffProtectionMode.NONE;
        boolean clearRaw = mode == DiffProtectionMode.ENCRYPTED || mode == DiffProtectionMode.REDACTED;

        return AuditDiffItemVO.builder()
                .fieldPath(item.getFieldPath())
                .fieldName(item.getFieldName())
                .fieldLabel(item.getFieldLabel())
                .changeType(changeType.name())
                .protectionMode(mode.name())
                .masked(masked)
                .truncated(item.isTruncated())
                .order(item.getOrder())
                .oldDisplayValue(item.getOldDisplayValue())
                .newDisplayValue(item.getNewDisplayValue())
                .oldRawValue(clearRaw ? null : item.getOldRawValue())
                .newRawValue(clearRaw ? null : item.getNewRawValue())
                .addedItems(Collections.emptyList())
                .removedItems(Collections.emptyList())
                .build();
    }

    private static String chooseChipText(String displayValue, String rawValue) {
        if (StringUtils.hasText(displayValue)) {
            return displayValue;
        }
        return StringUtils.hasText(rawValue) ? rawValue : null;
    }

    private static DiffProtectionMode higherProtection(DiffProtectionMode left, DiffProtectionMode right) {
        DiffProtectionMode l = left != null ? left : DiffProtectionMode.NONE;
        DiffProtectionMode r = right != null ? right : DiffProtectionMode.NONE;
        return protectionRank(l) >= protectionRank(r) ? l : r;
    }

    private static int protectionRank(DiffProtectionMode mode) {
        return switch (mode) {
            case ENCRYPTED -> 3;
            case REDACTED -> 2;
            case MASKED -> 1;
            case NONE -> 0;
        };
    }
}
