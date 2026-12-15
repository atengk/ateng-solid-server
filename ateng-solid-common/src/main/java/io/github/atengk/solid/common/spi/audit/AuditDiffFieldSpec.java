package io.github.atengk.solid.common.spi.audit;

import io.github.atengk.boot.core.enums.SensitiveType;

import java.io.Serial;
import java.io.Serializable;

/**
 * 显式声明式单字段变更对比描述，在核心业务层零注解声明脱敏策略、加密熔断标记与同步译文。
 *
 * @param fieldName       字段英文名
 * @param fieldLabel      字段中文展示名
 * @param oldValue        变更前原始值（创建时可为 {@code null}）
 * @param newValue        变更后原始值（删除时可为 {@code null}）
 * @param sensitiveType   显式脱敏策略（空值归一为 {@link SensitiveType#NONE}）
 * @param encrypted       是否属于口令或密钥等不可逆加密字段
 * @param dictType        关联系统字典类型编码（无字典译文时为 {@code null}）
 * @param enumClass       关联静态枚举类型（无枚举译文时为 {@code null}）
 * @param oldDisplayValue 变更前同期固化可读译文（可选）
 * @param newDisplayValue 变更后同期固化可读译文（可选）
 * @param order           字段排序权值（升序）
 * @author Ateng
 * @since 2026-12-15
 */
public record AuditDiffFieldSpec(
        String fieldName,
        String fieldLabel,
        Object oldValue,
        Object newValue,
        SensitiveType sensitiveType,
        boolean encrypted,
        String dictType,
        Class<?> enumClass,
        String oldDisplayValue,
        String newDisplayValue,
        int order
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    public AuditDiffFieldSpec {
        sensitiveType = sensitiveType == null ? SensitiveType.NONE : sensitiveType;
    }

    /**
     * 创建普通标量字段变更对比描述。
     *
     * @param fieldName  字段英文名
     * @param fieldLabel 字段中文展示名
     * @param oldValue   变更前值
     * @param newValue   变更后值
     * @param order      展示排序权值
     * @return {@link AuditDiffFieldSpec} 实例
     */
    public static AuditDiffFieldSpec of(String fieldName, String fieldLabel,
                                          Object oldValue, Object newValue, int order) {
        return new AuditDiffFieldSpec(
                fieldName, fieldLabel, oldValue, newValue,
                SensitiveType.NONE, false, null, null, null, null, order
        );
    }

    /**
     * 创建附带同步可读译文的字段变更对比描述（适用于外键关联名称等场景）。
     *
     * @param fieldName       字段英文名
     * @param fieldLabel      字段中文展示名
     * @param oldValue        变更前原始值
     * @param newValue        变更后原始值
     * @param oldDisplayValue 变更前同期可读译文
     * @param newDisplayValue 变更后同期可读译文
     * @param order           展示排序权值
     * @return {@link AuditDiffFieldSpec} 实例
     */
    public static AuditDiffFieldSpec withDisplay(String fieldName, String fieldLabel,
                                                   Object oldValue, Object newValue,
                                                   String oldDisplayValue, String newDisplayValue,
                                                   int order) {
        return new AuditDiffFieldSpec(
                fieldName, fieldLabel, oldValue, newValue,
                SensitiveType.NONE, false, null, null, oldDisplayValue, newDisplayValue, order
        );
    }

    /**
     * 创建显式声明 PII 脱敏策略的字段变更对比描述。
     *
     * @param fieldName     字段英文名
     * @param fieldLabel    字段中文展示名
     * @param oldValue      变更前原始值
     * @param newValue      变更后原始值
     * @param sensitiveType 脱敏策略枚举（为 {@code null} 时自动归一为 {@link SensitiveType#NONE}）
     * @param order         展示排序权值
     * @return {@link AuditDiffFieldSpec} 实例
     */
    public static AuditDiffFieldSpec sensitive(String fieldName, String fieldLabel,
                                                 Object oldValue, Object newValue,
                                                 SensitiveType sensitiveType, int order) {
        return new AuditDiffFieldSpec(
                fieldName, fieldLabel, oldValue, newValue,
                sensitiveType == null ? SensitiveType.NONE : sensitiveType,
                false, null, null, null, null, order
        );
    }

    /**
     * 创建不可逆加密熔断字段变更对比描述（如密码、凭据摘要等）。
     *
     * @param fieldName  字段英文名
     * @param fieldLabel 字段中文展示名
     * @param oldValue   变更前特征或摘要值
     * @param newValue   变更后特征或摘要值
     * @param order      展示排序权值
     * @return {@link AuditDiffFieldSpec} 实例
     */
    public static AuditDiffFieldSpec encrypted(String fieldName, String fieldLabel,
                                                 Object oldValue, Object newValue, int order) {
        return new AuditDiffFieldSpec(
                fieldName, fieldLabel, oldValue, newValue,
                SensitiveType.NONE, true, null, null, null, null, order
        );
    }

    /**
     * 创建关联静态枚举译文的字段变更对比描述。
     *
     * @param fieldName  字段英文名
     * @param fieldLabel 字段中文展示名
     * @param oldValue   变更前原始值
     * @param newValue   变更后原始值
     * @param enumClass  关联枚举类型
     * @param order      展示排序权值
     * @return {@link AuditDiffFieldSpec} 实例
     */
    public static AuditDiffFieldSpec withEnum(String fieldName, String fieldLabel,
                                                Object oldValue, Object newValue,
                                                Class<?> enumClass, int order) {
        return new AuditDiffFieldSpec(
                fieldName, fieldLabel, oldValue, newValue,
                SensitiveType.NONE, false, null, enumClass, null, null, order
        );
    }

    /**
     * 创建关联系统数据字典译文的字段变更对比描述。
     *
     * @param fieldName  字段英文名
     * @param fieldLabel 字段中文展示名
     * @param oldValue   变更前原始值
     * @param newValue   变更后原始值
     * @param dictType   字典类型编码
     * @param order      展示排序权值
     * @return {@link AuditDiffFieldSpec} 实例
     */
    public static AuditDiffFieldSpec withDict(String fieldName, String fieldLabel,
                                                Object oldValue, Object newValue,
                                                String dictType, int order) {
        return new AuditDiffFieldSpec(
                fieldName, fieldLabel, oldValue, newValue,
                SensitiveType.NONE, false, dictType, null, null, null, order
        );
    }

    @Override
    public String toString() {
        return "AuditDiffFieldSpec[fieldName=" + fieldName
                + ", fieldLabel=" + fieldLabel
                + ", hasOldValue=" + (oldValue != null)
                + ", hasNewValue=" + (newValue != null)
                + ", sensitiveType=" + sensitiveType
                + ", encrypted=" + encrypted
                + ", dictType=" + dictType
                + ", enumClass=" + (enumClass == null ? null : enumClass.getName())
                + ", hasOldDisplayValue=" + (oldDisplayValue != null)
                + ", hasNewDisplayValue=" + (newDisplayValue != null)
                + ", order=" + order + "]";
    }
}
