package io.github.atengk.solid.ext.auditdiff.engine;

import io.github.atengk.boot.auditdiff.core.AuditDiffBuilder;
import io.github.atengk.boot.auditdiff.enums.DiffChangeType;
import io.github.atengk.boot.auditdiff.enums.DiffProtectionMode;
import io.github.atengk.boot.auditdiff.model.AuditDiffItem;
import io.github.atengk.boot.auditdiff.properties.AuditDiffProperties;
import io.github.atengk.boot.auditdiff.template.AuditDiffTemplate;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.enums.IBaseEnum;
import io.github.atengk.boot.core.enums.SensitiveType;
import io.github.atengk.solid.common.spi.audit.AuditDiffBizTypes;
import io.github.atengk.solid.common.spi.audit.AuditDiffCollectionSpec;
import io.github.atengk.solid.common.spi.audit.AuditDiffCommand;
import io.github.atengk.solid.common.spi.audit.AuditDiffFieldSpec;
import io.github.atengk.solid.common.spi.audit.AuditDiffLabeledValue;
import io.github.atengk.solid.common.spi.audit.AuditDiffService;
import io.github.atengk.solid.ext.auditdiff.properties.SolidExtAuditDiffProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * {@link AuditDiffService} 公共 SPI 真实实现，桥接 {@link AuditDiffTemplate} 与三道永久不可逆安全防线，
 * 确保敏感字段与加密凭据仅在内存中完成归一化判等且输出载体零明文接触。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Slf4j
@RequiredArgsConstructor
public class AuditDiffServiceImpl implements AuditDiffService {

    private final SolidExtAuditDiffProperties extProperties;
    private final ObjectProvider<AuditDiffTemplate> templateProvider;
    private final ObjectProvider<AuditDiffProperties> bootPropertiesProvider;

    @Override
    public boolean isEnabled() {
        return extProperties != null
                && extProperties.isEnabled()
                && templateProvider != null
                && templateProvider.getIfAvailable() != null;
    }

    @Override
    public void record(AuditDiffCommand command) {
        if (command == null || !isEnabled() || !StringUtils.hasText(command.bizType())) {
            return;
        }
        AuditDiffTemplate template = templateProvider.getIfAvailable();
        if (template == null) {
            return;
        }
        try {
            boolean treatBlankAsNull = resolveTreatBlankAsNull();
            AuditDiffBuilder builder = template.builder(command.bizType(), command.bizName(), command.operateType());
            if (StringUtils.hasText(command.bizId())) {
                builder.bizId(command.bizId().trim());
            }
            attachCommandContextExtras(builder, command.bizLabel(), command.tenantIdOverride(), command.extra());

            for (AuditDiffFieldSpec spec : command.fields()) {
                if (spec != null && StringUtils.hasText(spec.fieldName())) {
                    appendFieldSpec(builder, spec, treatBlankAsNull);
                }
            }
            for (AuditDiffCollectionSpec collectionSpec : command.collections()) {
                if (collectionSpec != null && StringUtils.hasText(collectionSpec.fieldName())) {
                    appendCollectionSpec(builder, collectionSpec);
                }
            }

            String configKey = resolveSysConfigKeyFromCommand(command);
            AuditDiffRedactorContext.runWithConfigKey(configKey, builder::buildAndRecord);
        } catch (Throwable ex) {
            log.warn("字段变更审计结构化对比记录异常，已旁路隔离: bizType={}, bizId={}, error={}",
                    command.bizType(), command.bizId(), ex.getMessage(), ex);
        }
    }

    @Override
    public void recordObjectDiff(String bizType,
                                 String bizName,
                                 String bizId,
                                 String bizLabel,
                                 OperateTypeEnum operateType,
                                 Object before,
                                 Object after,
                                 Map<String, Object> extra) {
        if (!isEnabled() || !StringUtils.hasText(bizType) || (before == null && after == null)) {
            return;
        }
        AuditDiffTemplate template = templateProvider.getIfAvailable();
        if (template == null) {
            return;
        }
        try {
            AuditDiffBuilder builder = template.builder(bizType, bizName, operateType);
            if (StringUtils.hasText(bizId)) {
                builder.bizId(bizId.trim());
            }
            Long tenantIdOverride = extractTenantIdOverride(extra);
            attachCommandContextExtras(builder, bizLabel, tenantIdOverride, extra);
            builder.compareObject(before, after);

            String configKey = resolveSysConfigKeyFromObjects(bizType, before, after, extra, bizLabel);
            AuditDiffRedactorContext.runWithConfigKey(configKey, builder::buildAndRecord);
        } catch (Throwable ex) {
            log.warn("字段变更审计对象对比记录异常，已旁路隔离: bizType={}, bizId={}, error={}",
                    bizType, bizId, ex.getMessage(), ex);
        }
    }

    private void appendFieldSpec(AuditDiffBuilder builder, AuditDiffFieldSpec spec, boolean treatBlankAsNull) {
        String fieldName = spec.fieldName().trim();
        String fieldLabel = StringUtils.hasText(spec.fieldLabel()) ? spec.fieldLabel().trim() : fieldName;

        // 1. 防线 2（显式 encrypted）：先在内存中对真实值判等，确认变更后再注入统一密文占位符
        if (spec.encrypted()) {
            Object oldNorm = normalizeScalar(spec.oldValue(), treatBlankAsNull);
            Object newNorm = normalizeScalar(spec.newValue(), treatBlankAsNull);
            if (scalarsEqual(oldNorm, newNorm)) {
                return;
            }
            String placeholder = AuditDiffProperties.SecurityProperties.ENCRYPTED_PLACEHOLDER;
            String oldMasked = oldNorm != null ? placeholder : null;
            String newMasked = newNorm != null ? placeholder : null;
            builder.addItem(AuditDiffItem.builder()
                    .fieldPath(fieldName)
                    .fieldName(fieldName)
                    .fieldLabel(fieldLabel)
                    .changeType(resolveChangeType(oldNorm, newNorm))
                    .oldRawValue(oldMasked)
                    .newRawValue(newMasked)
                    .oldDisplayValue(oldMasked)
                    .newDisplayValue(newMasked)
                    .protectionMode(DiffProtectionMode.ENCRYPTED)
                    .truncated(false)
                    .order(spec.order())
                    .build());
            return;
        }

        // 2. 防线 1（显式 SensitiveType）：内存真值判等后即刻计算掩码，确保输出载体零明文接触
        if (spec.sensitiveType() != null && spec.sensitiveType() != SensitiveType.NONE) {
            Object oldNorm = normalizeScalar(spec.oldValue(), treatBlankAsNull);
            Object newNorm = normalizeScalar(spec.newValue(), treatBlankAsNull);
            if (scalarsEqual(oldNorm, newNorm)) {
                return;
            }
            String maskedOld = maskSensitiveValue(spec.sensitiveType(), oldNorm);
            String maskedNew = maskSensitiveValue(spec.sensitiveType(), newNorm);
            builder.addItem(AuditDiffItem.builder()
                    .fieldPath(fieldName)
                    .fieldName(fieldName)
                    .fieldLabel(fieldLabel)
                    .changeType(resolveChangeType(oldNorm, newNorm))
                    .oldRawValue(maskedOld)
                    .newRawValue(maskedNew)
                    .oldDisplayValue(maskedOld)
                    .newDisplayValue(maskedNew)
                    .protectionMode(DiffProtectionMode.MASKED)
                    .truncated(false)
                    .order(spec.order())
                    .build());
            return;
        }

        // 3. 显式静态枚举译文双存（原始编码 + 中文标签）
        if (spec.enumClass() != null) {
            Object oldNorm = normalizeScalar(spec.oldValue(), treatBlankAsNull);
            Object newNorm = normalizeScalar(spec.newValue(), treatBlankAsNull);
            if (scalarsEqual(oldNorm, newNorm)) {
                return;
            }
            String oldRaw = toRawString(oldNorm);
            String newRaw = toRawString(newNorm);
            String oldDisp = resolveEnumDisplay(spec.enumClass(), oldNorm, oldRaw);
            String newDisp = resolveEnumDisplay(spec.enumClass(), newNorm, newRaw);
            builder.addItem(AuditDiffItem.builder()
                    .fieldPath(fieldName)
                    .fieldName(fieldName)
                    .fieldLabel(fieldLabel)
                    .changeType(resolveChangeType(oldNorm, newNorm))
                    .oldRawValue(oldRaw)
                    .newRawValue(newRaw)
                    .oldDisplayValue(oldDisp)
                    .newDisplayValue(newDisp)
                    .protectionMode(DiffProtectionMode.NONE)
                    .truncated(false)
                    .order(spec.order())
                    .build());
            return;
        }

        // 4. 显式同步固化译文对照（如 deptId / parentId / leaderUserId / packageId 关联可读名）
        if (spec.oldDisplayValue() != null || spec.newDisplayValue() != null) {
            Object oldNorm = normalizeScalar(spec.oldValue(), treatBlankAsNull);
            Object newNorm = normalizeScalar(spec.newValue(), treatBlankAsNull);
            if (scalarsEqual(oldNorm, newNorm)) {
                return;
            }
            String oldRaw = toRawString(oldNorm);
            String newRaw = toRawString(newNorm);
            String oldDisp = StringUtils.hasText(spec.oldDisplayValue()) ? spec.oldDisplayValue().trim() : oldRaw;
            String newDisp = StringUtils.hasText(spec.newDisplayValue()) ? spec.newDisplayValue().trim() : newRaw;
            builder.addItem(AuditDiffItem.builder()
                    .fieldPath(fieldName)
                    .fieldName(fieldName)
                    .fieldLabel(fieldLabel)
                    .changeType(resolveChangeType(oldNorm, newNorm))
                    .oldRawValue(oldRaw)
                    .newRawValue(newRaw)
                    .oldDisplayValue(oldDisp)
                    .newDisplayValue(newDisp)
                    .protectionMode(DiffProtectionMode.NONE)
                    .truncated(false)
                    .order(spec.order())
                    .build());
            return;
        }

        // 5. 普通字段或带 dictType 字段交由底座引擎统一对比、批量字典翻译与防线 2/3 动态遮蔽
        builder.compareField(fieldName, fieldLabel, spec.oldValue(), spec.newValue(), spec.dictType(), spec.order());
    }

    private void appendCollectionSpec(AuditDiffBuilder builder, AuditDiffCollectionSpec spec) {
        String fieldName = spec.fieldName().trim();
        String collectionFieldPath = fieldName + "[]";
        String fieldLabel = StringUtils.hasText(spec.fieldLabel()) ? spec.fieldLabel().trim() : fieldName;

        List<AuditDiffLabeledValue> oldItems = spec.oldItems();
        List<AuditDiffLabeledValue> newItems = spec.newItems();

        // 计算无序多重集差集（新增集合与移除集合），保持原有声明顺序输出供摘要与芯片归并使用
        Map<String, Integer> oldRemaining = countByRawKey(oldItems);
        List<AuditDiffLabeledValue> addedItems = new ArrayList<>();
        for (AuditDiffLabeledValue item : newItems) {
            String key = extractItemKey(item);
            int remaining = oldRemaining.getOrDefault(key, 0);
            if (remaining > 0) {
                oldRemaining.put(key, remaining - 1);
            } else {
                addedItems.add(item);
            }
        }

        Map<String, Integer> newRemaining = countByRawKey(newItems);
        List<AuditDiffLabeledValue> removedItems = new ArrayList<>();
        for (AuditDiffLabeledValue item : oldItems) {
            String key = extractItemKey(item);
            int remaining = newRemaining.getOrDefault(key, 0);
            if (remaining > 0) {
                newRemaining.put(key, remaining - 1);
            } else {
                removedItems.add(item);
            }
        }

        for (AuditDiffLabeledValue added : addedItems) {
            String raw = added.rawValue();
            String disp = StringUtils.hasText(added.displayLabel()) ? added.displayLabel().trim() : raw;
            builder.addItem(AuditDiffItem.builder()
                    .fieldPath(collectionFieldPath)
                    .fieldName(fieldName)
                    .fieldLabel(fieldLabel)
                    .changeType(DiffChangeType.ADDED)
                    .newRawValue(raw)
                    .newDisplayValue(disp)
                    .protectionMode(DiffProtectionMode.NONE)
                    .truncated(false)
                    .order(spec.order())
                    .build());
        }

        for (AuditDiffLabeledValue removed : removedItems) {
            String raw = removed.rawValue();
            String disp = StringUtils.hasText(removed.displayLabel()) ? removed.displayLabel().trim() : raw;
            builder.addItem(AuditDiffItem.builder()
                    .fieldPath(collectionFieldPath)
                    .fieldName(fieldName)
                    .fieldLabel(fieldLabel)
                    .changeType(DiffChangeType.REMOVED)
                    .oldRawValue(raw)
                    .oldDisplayValue(disp)
                    .protectionMode(DiffProtectionMode.NONE)
                    .truncated(false)
                    .order(spec.order())
                    .build());
        }
    }

    private static Map<String, Integer> countByRawKey(List<AuditDiffLabeledValue> items) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (AuditDiffLabeledValue item : items) {
            counts.merge(extractItemKey(item), 1, Integer::sum);
        }
        return counts;
    }

    private static String extractItemKey(AuditDiffLabeledValue item) {
        if (item == null) {
            return "";
        }
        if (item.rawValue() != null) {
            return "R:" + item.rawValue();
        }
        return "L:" + Objects.toString(item.displayLabel(), "");
    }

    private boolean resolveTreatBlankAsNull() {
        AuditDiffProperties props = bootPropertiesProvider != null ? bootPropertiesProvider.getIfAvailable() : null;
        return props == null || props.isTreatBlankAsNull();
    }

    private static void attachCommandContextExtras(AuditDiffBuilder builder,
                                                   String bizLabel,
                                                   Long tenantIdOverride,
                                                   Map<String, Object> extra) {
        if (extra != null && !extra.isEmpty()) {
            builder.extra(extra);
        }
        if (StringUtils.hasText(bizLabel)) {
            builder.extra(AuditDiffInternalKeys.BIZ_LABEL, bizLabel.trim());
        }
        if (tenantIdOverride != null) {
            builder.extra(AuditDiffInternalKeys.TENANT_ID_OVERRIDE, tenantIdOverride);
        }
    }

    private static Long extractTenantIdOverride(Map<String, Object> extra) {
        if (extra == null || extra.isEmpty()) {
            return null;
        }
        Object candidate = extra.get("tenantIdOverride");
        if (candidate == null) {
            candidate = extra.get(AuditDiffInternalKeys.TENANT_ID_OVERRIDE);
        }
        if (candidate instanceof Number number) {
            return number.longValue();
        }
        if (candidate instanceof String raw && StringUtils.hasText(raw)) {
            try {
                return Long.parseLong(raw.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static String resolveSysConfigKeyFromCommand(AuditDiffCommand command) {
        if (!AuditDiffBizTypes.SYS_CONFIG.equals(command.bizType())) {
            return null;
        }
        for (AuditDiffFieldSpec field : command.fields()) {
            if (field != null && AuditDiffInternalKeys.CONFIG_KEY.equals(field.fieldName())) {
                Object candidate = field.newValue() != null ? field.newValue() : field.oldValue();
                if (candidate != null && StringUtils.hasText(String.valueOf(candidate))) {
                    return String.valueOf(candidate).trim();
                }
            }
        }
        Object fromExtra = command.extra().get(AuditDiffInternalKeys.CONFIG_KEY);
        if (fromExtra != null && StringUtils.hasText(String.valueOf(fromExtra))) {
            return String.valueOf(fromExtra).trim();
        }
        return extractParenthesizedConfigKey(command.bizLabel());
    }

    private static String resolveSysConfigKeyFromObjects(String bizType,
                                                         Object before,
                                                         Object after,
                                                         Map<String, Object> extra,
                                                         String bizLabel) {
        if (!AuditDiffBizTypes.SYS_CONFIG.equals(bizType)) {
            return null;
        }
        String fromAfter = extractConfigKeyProperty(after);
        if (StringUtils.hasText(fromAfter)) {
            return fromAfter;
        }
        String fromBefore = extractConfigKeyProperty(before);
        if (StringUtils.hasText(fromBefore)) {
            return fromBefore;
        }
        if (extra != null) {
            Object fromExtra = extra.get(AuditDiffInternalKeys.CONFIG_KEY);
            if (fromExtra != null && StringUtils.hasText(String.valueOf(fromExtra))) {
                return String.valueOf(fromExtra).trim();
            }
        }
        return extractParenthesizedConfigKey(bizLabel);
    }

    private static String extractConfigKeyProperty(Object target) {
        if (target == null) {
            return null;
        }
        if (target instanceof Map<?, ?> map) {
            Object val = map.get(AuditDiffInternalKeys.CONFIG_KEY);
            return val != null ? String.valueOf(val).trim() : null;
        }
        try {
            Method getter = target.getClass().getMethod("getConfigKey");
            Object val = getter.invoke(target);
            return val != null ? String.valueOf(val).trim() : null;
        } catch (ReflectiveOperationException ignored) {
            return null;
        }
    }

    private static String extractParenthesizedConfigKey(String bizLabel) {
        if (!StringUtils.hasText(bizLabel)) {
            return null;
        }
        int open = bizLabel.lastIndexOf('(');
        int close = bizLabel.lastIndexOf(')');
        if (open >= 0 && close > open + 1) {
            return bizLabel.substring(open + 1, close).trim();
        }
        return bizLabel.trim();
    }

    private static Object normalizeScalar(Object value, boolean treatBlankAsNull) {
        if (value == null) {
            return null;
        }
        if (treatBlankAsNull && value instanceof CharSequence cs && cs.toString().isBlank()) {
            return null;
        }
        return value;
    }

    private static boolean scalarsEqual(Object left, Object right) {
        if (left == right) {
            return true;
        }
        if (left == null || right == null) {
            return false;
        }
        if (left instanceof BigDecimal bdLeft && right instanceof BigDecimal bdRight) {
            return bdLeft.compareTo(bdRight) == 0;
        }
        return Objects.equals(left, right);
    }

    private static DiffChangeType resolveChangeType(Object oldNorm, Object newNorm) {
        if (oldNorm == null && newNorm != null) {
            return DiffChangeType.ADDED;
        }
        if (oldNorm != null && newNorm == null) {
            return DiffChangeType.REMOVED;
        }
        return DiffChangeType.MODIFIED;
    }

    private static String maskSensitiveValue(SensitiveType sensitiveType, Object norm) {
        if (norm == null) {
            return null;
        }
        return sensitiveType.mask(String.valueOf(norm));
    }

    private static String toRawString(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof IBaseEnum<?> enumVal) {
            return enumVal.getCode() != null ? String.valueOf(enumVal.getCode()) : null;
        }
        return String.valueOf(value);
    }

    private static String resolveEnumDisplay(Class<?> enumClass, Object rawValue, String fallback) {
        if (rawValue == null) {
            return null;
        }
        if (rawValue instanceof IBaseEnum<?> enumVal) {
            return StringUtils.hasText(enumVal.getLabel()) ? enumVal.getLabel() : fallback;
        }
        if (enumClass != null && enumClass.isEnum() && IBaseEnum.class.isAssignableFrom(enumClass)) {
            Object[] constants = enumClass.getEnumConstants();
            if (constants != null) {
                String rawText = String.valueOf(rawValue);
                for (Object constant : constants) {
                    IBaseEnum<?> item = (IBaseEnum<?>) constant;
                    Object code = item.getCode();
                    if (Objects.equals(code, rawValue)
                            || (code != null && Objects.equals(String.valueOf(code), rawText))) {
                        return StringUtils.hasText(item.getLabel()) ? item.getLabel() : fallback;
                    }
                }
            }
        }
        return fallback;
    }
}
