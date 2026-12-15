package io.github.atengk.solid.common.spi.audit;

import io.github.atengk.boot.core.audit.OperateTypeEnum;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 结构化字段变更审计上报指令，聚合单业务对象的标量字段变更、集合关联变更及可选租户上下文覆写。
 *
 * @param bizType          业务类型编码（参考 {@link AuditDiffBizTypes} 或自定义扩展项）
 * @param bizName          业务中文展示名
 * @param bizId            目标业务对象主键字符串
 * @param bizLabel         目标业务对象操作瞬间可读名称快照
 * @param operateType      操作类型枚举
 * @param tenantIdOverride 可选目标归属租户覆盖（用于跨租户平台运维及个人中心等防隔离泄漏场景）
 * @param fields           单字段变更描述列表（自动归一化为空安全不可变列表）
 * @param collections      关联集合字段变更描述列表（自动归一化为空安全不可变列表）
 * @param extra            可选扩展上下文键值对（自动归一化为空安全不可变有序映射）
 * @author Ateng
 * @since 2026-12-15
 */
public record AuditDiffCommand(
        String bizType,
        String bizName,
        String bizId,
        String bizLabel,
        OperateTypeEnum operateType,
        Long tenantIdOverride,
        List<AuditDiffFieldSpec> fields,
        List<AuditDiffCollectionSpec> collections,
        Map<String, Object> extra
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    public AuditDiffCommand {
        fields = normalizeList(fields);
        collections = normalizeList(collections);
        extra = normalizeMap(extra);
    }

    /**
     * 创建流式指令构造器。
     *
     * @return {@link Builder} 实例
     */
    public static Builder builder() {
        return new Builder();
    }

    private static <T> List<T> normalizeList(List<T> source) {
        if (source == null || source.isEmpty()) {
            return List.of();
        }
        return source.stream()
                .filter(Objects::nonNull)
                .toList();
    }

    private static Map<String, Object> normalizeMap(Map<String, Object> source) {
        if (source == null || source.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> copy = new LinkedHashMap<>(source.size());
        for (Map.Entry<String, Object> entry : source.entrySet()) {
            if (entry != null && entry.getKey() != null) {
                copy.put(entry.getKey(), entry.getValue());
            }
        }
        return copy.isEmpty() ? Map.of() : Collections.unmodifiableMap(copy);
    }

    @Override
    public String toString() {
        return "AuditDiffCommand[bizType=" + bizType
                + ", bizName=" + bizName
                + ", bizId=" + bizId
                + ", bizLabel=" + bizLabel
                + ", operateType=" + operateType
                + ", tenantIdOverride=" + tenantIdOverride
                + ", fieldCount=" + fields.size()
                + ", collectionCount=" + collections.size()
                + ", extraKeys=" + extra.keySet() + "]";
    }

    /**
     * {@link AuditDiffCommand} 流式构造器。
     *
     * @author Ateng
     * @since 2026-12-15
     */
    public static final class Builder {

        private String bizType;
        private String bizName;
        private String bizId;
        private String bizLabel;
        private OperateTypeEnum operateType;
        private Long tenantIdOverride;
        private final List<AuditDiffFieldSpec> fields = new ArrayList<>();
        private final List<AuditDiffCollectionSpec> collections = new ArrayList<>();
        private final Map<String, Object> extra = new LinkedHashMap<>();

        private Builder() {
        }

        public Builder bizType(String bizType) {
            this.bizType = bizType;
            return this;
        }

        public Builder bizName(String bizName) {
            this.bizName = bizName;
            return this;
        }

        public Builder bizId(String bizId) {
            this.bizId = bizId;
            return this;
        }

        public Builder bizLabel(String bizLabel) {
            this.bizLabel = bizLabel;
            return this;
        }

        public Builder operateType(OperateTypeEnum operateType) {
            this.operateType = operateType;
            return this;
        }

        public Builder tenantIdOverride(Long tenantIdOverride) {
            this.tenantIdOverride = tenantIdOverride;
            return this;
        }

        public Builder fields(List<AuditDiffFieldSpec> fields) {
            this.fields.clear();
            if (fields != null) {
                for (AuditDiffFieldSpec field : fields) {
                    if (field != null) {
                        this.fields.add(field);
                    }
                }
            }
            return this;
        }

        public Builder addField(AuditDiffFieldSpec field) {
            if (field != null) {
                this.fields.add(field);
            }
            return this;
        }

        public Builder collections(List<AuditDiffCollectionSpec> collections) {
            this.collections.clear();
            if (collections != null) {
                for (AuditDiffCollectionSpec collection : collections) {
                    if (collection != null) {
                        this.collections.add(collection);
                    }
                }
            }
            return this;
        }

        public Builder addCollection(AuditDiffCollectionSpec collection) {
            if (collection != null) {
                this.collections.add(collection);
            }
            return this;
        }

        public Builder extra(Map<String, Object> extra) {
            this.extra.clear();
            if (extra != null) {
                for (Map.Entry<String, Object> entry : extra.entrySet()) {
                    if (entry != null && entry.getKey() != null) {
                        this.extra.put(entry.getKey(), entry.getValue());
                    }
                }
            }
            return this;
        }

        public Builder putExtra(String key, Object value) {
            if (key != null) {
                this.extra.put(key, value);
            }
            return this;
        }

        public AuditDiffCommand build() {
            return new AuditDiffCommand(
                    bizType,
                    bizName,
                    bizId,
                    bizLabel,
                    operateType,
                    tenantIdOverride,
                    fields,
                    collections,
                    extra
            );
        }
    }
}
