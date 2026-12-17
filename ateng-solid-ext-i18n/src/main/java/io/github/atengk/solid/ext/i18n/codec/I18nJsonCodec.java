package io.github.atengk.solid.ext.i18n.codec;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.i18n.enums.ExtI18nResultCode;
import io.github.atengk.solid.ext.i18n.enums.I18nJsonExportFormat;
import io.github.atengk.solid.ext.i18n.enums.I18nMessageCategory;
import io.github.atengk.solid.ext.i18n.runtime.properties.SolidExtI18nProperties;
import io.github.atengk.solid.ext.i18n.support.I18nMessageKeyValidator;
import io.github.atengk.solid.ext.i18n.support.I18nMessageKeyValidator.ValidationDiagnostic;
import io.github.atengk.solid.ext.i18n.vo.I18nImportErrorVO;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 动态多语言 JSON 语言包导入展平与导出序列化编解码器（支持平铺/嵌套双模、深度/条数/大小硬防线与原型污染拦截）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class I18nJsonCodec {

    private static final long DEFAULT_MAX_JSON_BYTES = 2_097_152L;
    private static final int DEFAULT_MAX_JSON_DEPTH = 10;
    private static final int DEFAULT_MAX_IMPORT_ROWS = 5000;

    private final ObjectMapper objectMapper;

    /**
     * 构建 JSON 语言包编解码器。
     *
     * @param objectMapper 统一 Jackson 映射器（为空时初始化默认实例）
     */
    public I18nJsonCodec(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
    }

    /**
     * 解析并安全展平导入的 JSON 语言包（任意单条错误均不抛中断而纳入错误明细以支持整批原子反馈；超限/语法损坏立即阻断）。
     *
     * @param rawBytes   原始 UTF-8 JSON 字节数组
     * @param category   目标词条分类
     * @param properties 多语言扩展限制配置
     * @return 展平映射与键级错误明细
     */
    public JsonFlattenResult parseAndFlatten(
            byte[] rawBytes,
            I18nMessageCategory category,
            SolidExtI18nProperties properties
    ) {
        long maxBytes = properties != null && properties.getMaxJsonImportBytes() > 0
                ? properties.getMaxJsonImportBytes()
                : DEFAULT_MAX_JSON_BYTES;
        if (rawBytes == null || rawBytes.length == 0) {
            throw new BusinessException(ExtI18nResultCode.INVALID_IMPORT_PAYLOAD, "导入 JSON 内容不能为空");
        }
        if (rawBytes.length > maxBytes) {
            throw new BusinessException(
                    ExtI18nResultCode.IMPORT_LIMIT_EXCEEDED,
                    "导入 JSON 体积超过上限（最大允许 " + maxBytes + " 字节）"
            );
        }

        JsonNode root;
        try {
            root = objectMapper.readTree(rawBytes);
        } catch (IOException ex) {
            throw new BusinessException(ExtI18nResultCode.INVALID_IMPORT_PAYLOAD, "JSON 语法解析失败，请确认文件为有效 UTF-8 JSON 对象", ex);
        }
        if (root == null || !root.isObject()) {
            throw new BusinessException(ExtI18nResultCode.INVALID_IMPORT_PAYLOAD, "导入 JSON 根节点必须为对象（{ ... }）");
        }
        if (root.isEmpty()) {
            throw new BusinessException(ExtI18nResultCode.INVALID_IMPORT_PAYLOAD, "导入 JSON 不包含任何词条键");
        }

        int maxDepth = properties != null && properties.getMaxJsonImportDepth() > 0
                ? properties.getMaxJsonImportDepth()
                : DEFAULT_MAX_JSON_DEPTH;
        int maxRows = properties != null && properties.getMaxImportRows() > 0
                ? properties.getMaxImportRows()
                : DEFAULT_MAX_IMPORT_ROWS;

        FlattenState state = new FlattenState(category, properties, maxDepth, maxRows);
        flattenObject(root, "", 1, state);
        if (state.totalCount == 0 && state.errors.isEmpty()) {
            throw new BusinessException(ExtI18nResultCode.INVALID_IMPORT_PAYLOAD, "导入 JSON 不包含有效词条条目");
        }
        return new JsonFlattenResult(
                state.totalCount,
                state.errors.isEmpty() ? Collections.unmodifiableMap(state.entries) : Collections.emptyMap(),
                state.errors.isEmpty() ? Collections.emptyList() : Collections.unmodifiableList(state.errors)
        );
    }

    /**
     * 将扁平词条映射编码为格式化 UTF-8 JSON 字节流。
     *
     * @param entries 待导出词条键值对
     * @param format  导出格式（{@link I18nJsonExportFormat#FLAT} 或 {@link I18nJsonExportFormat#NESTED}）
     * @return UTF-8 JSON 字节数组
     */
    public byte[] encodeToBytes(Map<String, String> entries, I18nJsonExportFormat format) {
        Map<String, String> sorted = new TreeMap<>(entries != null ? entries : Collections.emptyMap());
        Object payload = format == I18nJsonExportFormat.NESTED ? toNestedMap(sorted) : sorted;
        try {
            return objectMapper.writer()
                    .with(SerializationFeature.INDENT_OUTPUT)
                    .writeValueAsString(payload)
                    .getBytes(StandardCharsets.UTF_8);
        } catch (JsonProcessingException ex) {
            throw new BusinessException(ExtI18nResultCode.INVALID_IMPORT_PAYLOAD, "JSON 导出序列化失败", ex);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> toNestedMap(Map<String, String> sortedEntries) {
        Map<String, Object> root = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : sortedEntries.entrySet()) {
            String key = entry.getKey();
            if (!StringUtils.hasText(key)) {
                continue;
            }
            String[] segments = key.split("\\.");
            Map<String, Object> current = root;
            for (int i = 0; i < segments.length; i++) {
                String seg = segments[i];
                if (I18nMessageKeyValidator.isPrototypePollutionSegment(seg)) {
                    throw new BusinessException(
                            ExtI18nResultCode.INVALID_MESSAGE_KEY,
                            "词条键包含禁止的原型污染段，无法安全展开导出: " + key
                    );
                }
                boolean leaf = (i == segments.length - 1);
                if (leaf) {
                    Object existing = current.get(seg);
                    if (existing instanceof Map<?, ?>) {
                        throw new BusinessException(
                                ExtI18nResultCode.INVALID_IMPORT_PAYLOAD,
                                "词条键存在前后缀结构冲突（" + key + "），请切换 FLAT 格式导出"
                        );
                    }
                    current.put(seg, entry.getValue());
                } else {
                    Object next = current.get(seg);
                    if (next == null) {
                        Map<String, Object> child = new LinkedHashMap<>();
                        current.put(seg, child);
                        current = child;
                    } else if (next instanceof Map<?, ?> childMap) {
                        current = (Map<String, Object>) childMap;
                    } else {
                        throw new BusinessException(
                                ExtI18nResultCode.INVALID_IMPORT_PAYLOAD,
                                "词条键存在前后缀结构冲突（" + key + "），请切换 FLAT 格式导出"
                        );
                    }
                }
            }
        }
        return root;
    }

    private void flattenObject(JsonNode objectNode, String prefix, int depth, FlattenState state) {
        if (depth > state.maxDepth) {
            throw new BusinessException(
                    ExtI18nResultCode.IMPORT_LIMIT_EXCEEDED,
                    "导入 JSON 嵌套深度超过安全上限（最大允许 " + state.maxDepth + " 层）"
            );
        }
        Iterator<Map.Entry<String, JsonNode>> fields = objectNode.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            String segment = field.getKey();
            JsonNode valueNode = field.getValue();
            String fullKey = prefix.isEmpty() ? segment : prefix + "." + segment;

            if (valueNode != null && valueNode.isObject()) {
                if (hasSegmentPollution(segment)) {
                    state.incrementRowAndCheckLimit();
                    state.addError(fullKey, ExtI18nResultCode.INVALID_MESSAGE_KEY, "嵌套键段包含禁止的原型污染标识: " + segment, null);
                    continue;
                }
                if (valueNode.isEmpty()) {
                    state.incrementRowAndCheckLimit();
                    state.addError(fullKey, ExtI18nResultCode.INVALID_IMPORT_PAYLOAD, "嵌套节点不能为空对象 {}", "{}");
                    continue;
                }
                flattenObject(valueNode, fullKey, depth + 1, state);
                continue;
            }

            state.incrementRowAndCheckLimit();
            if (valueNode == null || !valueNode.isTextual()) {
                String rawVal = valueNode == null ? "null" : valueNode.asText(valueNode.getNodeType().name());
                state.addError(
                        fullKey,
                        ExtI18nResultCode.INVALID_IMPORT_PAYLOAD,
                        "词条译文仅允许非空白字符串标量，禁止数组、数字、布尔值或 null",
                        rawVal
                );
                continue;
            }

            String textValue = valueNode.asText();
            ValidationDiagnostic keyDiag = I18nMessageKeyValidator.validateKeyDiagnostic(
                    fullKey, state.category, state.properties
            );
            if (keyDiag != null) {
                state.addError(fullKey, keyDiag.resultCode(), keyDiag.message(), textValue);
                continue;
            }
            ValidationDiagnostic valDiag = I18nMessageKeyValidator.validateValueDiagnostic(textValue, state.properties);
            if (valDiag != null) {
                state.addError(fullKey, valDiag.resultCode(), valDiag.message(), textValue);
                continue;
            }
            String normalizedKey = fullKey.trim();
            if (state.entries.containsKey(normalizedKey)) {
                state.addError(
                        normalizedKey,
                        ExtI18nResultCode.INVALID_IMPORT_PAYLOAD,
                        "导入 JSON 中展平后出现重复词条键: " + normalizedKey,
                        textValue
                );
                continue;
            }
            state.entries.put(normalizedKey, textValue);
        }
    }

    private static boolean hasSegmentPollution(String segment) {
        if (!StringUtils.hasText(segment)) {
            return true;
        }
        for (String part : segment.split("\\.")) {
            if (I18nMessageKeyValidator.isPrototypePollutionSegment(part)) {
                return true;
            }
        }
        return false;
    }

    /**
     * JSON 展平解析结果。
     *
     * @param totalCount 识别到的叶子条目总数
     * @param entries    全部通过校验时的归一化扁平映射（存在错误时为空 Map）
     * @param errors     错误明细列表（全部通过时为空列表）
     */
    public record JsonFlattenResult(
            int totalCount,
            Map<String, String> entries,
            List<I18nImportErrorVO> errors
    ) {
        public boolean hasErrors() {
            return !CollectionUtils.isEmpty(errors);
        }
    }

    private static final class FlattenState {
        private final I18nMessageCategory category;
        private final SolidExtI18nProperties properties;
        private final int maxDepth;
        private final int maxRows;
        private final Map<String, String> entries = new LinkedHashMap<>();
        private final List<I18nImportErrorVO> errors = new ArrayList<>();
        private int totalCount = 0;

        private FlattenState(
                I18nMessageCategory category,
                SolidExtI18nProperties properties,
                int maxDepth,
                int maxRows
        ) {
            this.category = category;
            this.properties = properties;
            this.maxDepth = maxDepth;
            this.maxRows = maxRows;
        }

        private void incrementRowAndCheckLimit() {
            totalCount++;
            if (totalCount > maxRows) {
                throw new BusinessException(
                        ExtI18nResultCode.IMPORT_LIMIT_EXCEEDED,
                        "导入 JSON 展平条数超过单次安全上限（最大允许 " + maxRows + " 条）"
                );
            }
        }

        private void addError(String keyPath, ExtI18nResultCode resultCode, String message, String rawValue) {
            errors.add(I18nImportErrorVO.builder()
                    .rowNum(null)
                    .keyPath(keyPath)
                    .columnName("messageKey")
                    .errorCode(resultCode.getCode())
                    .errorMessage(message)
                    .rawValue(rawValue)
                    .build());
        }
    }
}
