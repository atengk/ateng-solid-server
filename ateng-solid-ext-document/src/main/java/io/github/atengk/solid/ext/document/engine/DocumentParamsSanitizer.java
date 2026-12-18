package io.github.atengk.solid.ext.document.engine;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.solid.common.spi.document.DocumentGovernanceSpec;
import io.github.atengk.solid.common.spi.document.DocumentSecuritySpec;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 文档台账参数脱敏快照工具与敏感口令探测守卫（严禁在日志或台账 JSON 中留存任何口令明文）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public final class DocumentParamsSanitizer {

    /**
     * 单值摘要截断最大字符数（对齐 Spec 10B 台账脱敏规约）
     */
    public static final int MAX_VALUE_CHARS = 512;

    private static final String TRUNCATED_SUFFIX = "...(truncated)";

    /**
     * 强制剥离的 7 项 PDF 敏感口令字段名（小写归一化集合）
     */
    public static final Set<String> FORBIDDEN_PASSWORD_KEYS = Set.of(
            "sourcepassword",
            "ownerpassword",
            "userpassword",
            "newownerpassword",
            "newuserpassword",
            "pdfpassword",
            "decryptpassword"
    );

    private DocumentParamsSanitizer() {
    }

    /**
     * 判断治理配置中是否携带任意源口令、管理口令或打开口令。
     *
     * @param governance 治理配置
     * @return 若存在任一非空口令返回 {@code true}
     */
    public static boolean containsAnyPassword(DocumentGovernanceSpec governance) {
        if (governance == null) {
            return false;
        }
        if (StringUtils.hasText(governance.sourcePassword())) {
            return true;
        }
        DocumentSecuritySpec security = governance.security();
        return security != null
                && (StringUtils.hasText(security.ownerPassword())
                || StringUtils.hasText(security.userPassword()));
    }

    /**
     * 判断任意嵌套 Map 参数树中是否包含敏感口令字段的非空值。
     *
     * @param map 参数映射
     * @return 命中任意非空口令键返回 {@code true}
     */
    public static boolean containsAnyPasswordKey(Map<?, ?> map) {
        if (map == null || map.isEmpty()) {
            return false;
        }
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (entry.getKey() != null && isPasswordKey(String.valueOf(entry.getKey()))) {
                Object val = entry.getValue();
                if (val != null && !String.valueOf(val).isBlank()) {
                    return true;
                }
            }
            if (entry.getValue() instanceof Map<?, ?> nested && containsAnyPasswordKey(nested)) {
                return true;
            }
            if (entry.getValue() instanceof List<?> list) {
                for (Object item : list) {
                    if (item instanceof Map<?, ?> nestedItem && containsAnyPasswordKey(nestedItem)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * 判断参数名是否属于受禁的 PDF 口令键（忽略大小写与空白）。
     *
     * @param key 键名
     * @return 命中返回 {@code true}
     */
    public static boolean isPasswordKey(String key) {
        if (!StringUtils.hasText(key)) {
            return false;
        }
        return FORBIDDEN_PASSWORD_KEYS.contains(key.trim().toLowerCase(Locale.ROOT));
    }

    /**
     * 递归剥离全部口令字段、将超长文本截断至 {@code 512} 字符并序列化为脱敏 JSON 快照。
     *
     * @param objectMapper Jackson 序列化器
     * @param rawParams    原始参数键值对
     * @return 安全的脱敏摘要 JSON
     */
    public static String sanitizeToJson(ObjectMapper objectMapper, Map<String, Object> rawParams) {
        Map<String, Object> sanitized = sanitizeMap(rawParams);
        if (sanitized.isEmpty()) {
            return "{}";
        }
        ObjectMapper mapper = objectMapper != null ? objectMapper : new ObjectMapper();
        try {
            return mapper.writeValueAsString(sanitized);
        } catch (JsonProcessingException ex) {
            return "{}";
        }
    }

    /**
     * 构造不含任何口令明文的治理参数脱敏摘要映射。
     *
     * @param governance 治理配置
     * @return 安全摘要映射
     */
    public static Map<String, Object> summarizeGovernance(DocumentGovernanceSpec governance) {
        if (governance == null) {
            return Collections.emptyMap();
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("hasSourcePassword", StringUtils.hasText(governance.sourcePassword()));
        summary.put("flattenForms", Boolean.TRUE.equals(governance.flattenForms()));
        if (governance.redact() != null) {
            Map<String, Object> redactSummary = new LinkedHashMap<>();
            redactSummary.put("keywordCount",
                    governance.redact().keywords() != null ? governance.redact().keywords().size() : 0);
            redactSummary.put("areaCount",
                    governance.redact().areas() != null ? governance.redact().areas().size() : 0);
            redactSummary.put("stripMetadata", !Boolean.FALSE.equals(governance.redact().stripMetadata()));
            summary.put("redact", redactSummary);
        }
        if (governance.seals() != null && !governance.seals().isEmpty()) {
            List<Map<String, Object>> sealsSummary = new ArrayList<>(governance.seals().size());
            governance.seals().forEach(s -> {
                if (s == null) {
                    return;
                }
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("sealId", s.sealId());
                item.put("positionMode", s.positionMode() != null ? s.positionMode().name() : null);
                item.put("pageNo", s.pageNo());
                sealsSummary.add(item);
            });
            summary.put("seals", sealsSummary);
        }
        if (governance.watermark() != null) {
            Map<String, Object> wmSummary = new LinkedHashMap<>();
            wmSummary.put("hasText", StringUtils.hasText(governance.watermark().text()));
            wmSummary.put("imageSealId", governance.watermark().imageSealId());
            wmSummary.put("layer", governance.watermark().layer() != null ? governance.watermark().layer().name() : null);
            summary.put("watermark", wmSummary);
        }
        if (governance.security() != null) {
            DocumentSecuritySpec sec = governance.security();
            Map<String, Object> secSummary = new LinkedHashMap<>();
            secSummary.put("encrypted",
                    StringUtils.hasText(sec.ownerPassword()) || StringUtils.hasText(sec.userPassword()));
            secSummary.put("allowPrint", !Boolean.FALSE.equals(sec.allowPrint()));
            secSummary.put("allowCopy", Boolean.TRUE.equals(sec.allowCopy()));
            secSummary.put("allowModify", Boolean.TRUE.equals(sec.allowModify()));
            summary.put("security", secSummary);
        }
        return summary;
    }

    /**
     * 递归脱敏并截断参数映射。
     *
     * @param source 原始映射
     * @return 脱敏后的新映射
     */
    public static Map<String, Object> sanitizeMap(Map<String, Object> source) {
        if (source == null || source.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : source.entrySet()) {
            String key = entry.getKey();
            if (!StringUtils.hasText(key) || isPasswordKey(key)) {
                continue;
            }
            result.put(key, sanitizeValue(entry.getValue()));
        }
        return result;
    }

    private static Object sanitizeValue(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof String str) {
            return truncateText(str);
        }
        if (value instanceof Map<?, ?> nested) {
            Map<String, Object> converted = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : nested.entrySet()) {
                if (entry.getKey() == null) {
                    continue;
                }
                String k = String.valueOf(entry.getKey());
                if (isPasswordKey(k)) {
                    continue;
                }
                converted.put(k, sanitizeValue(entry.getValue()));
            }
            return converted;
        }
        if (value instanceof List<?> list) {
            int limit = Math.min(list.size(), 50);
            List<Object> sanitizedList = new ArrayList<>(limit);
            for (int i = 0; i < limit; i++) {
                sanitizedList.add(sanitizeValue(list.get(i)));
            }
            return sanitizedList;
        }
        if (value instanceof Number || value instanceof Boolean) {
            return value;
        }
        return truncateText(String.valueOf(value));
    }

    private static String truncateText(String text) {
        if (text.length() <= MAX_VALUE_CHARS) {
            return text;
        }
        int prefixLength = Math.max(0, MAX_VALUE_CHARS - TRUNCATED_SUFFIX.length());
        return text.substring(0, prefixLength) + TRUNCATED_SUFFIX;
    }
}
