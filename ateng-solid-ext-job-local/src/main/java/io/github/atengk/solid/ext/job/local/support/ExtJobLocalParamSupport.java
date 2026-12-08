package io.github.atengk.solid.ext.job.local.support;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.job.local.enums.ExtJobLocalResultCode;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 动态/静态定时任务 JSON 参数校验、上下文伪造保留键剥离与默认参数浅合并工具。
 *
 * @author Ateng
 * @since 2026-12-08
 */
public class ExtJobLocalParamSupport {

    /**
     * 严禁外部或持久化参数覆盖的上下文保留键集合
     */
    public static final Set<String> RESERVED_PARAM_KEYS = Set.of("traceId", "userId", "tenantId");

    private static final TypeReference<LinkedHashMap<String, Object>> MAP_TYPE_REF =
            new TypeReference<>() {
            };

    private final ObjectMapper objectMapper;

    public ExtJobLocalParamSupport(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
    }

    /**
     * 校验参数文本为空或不超过上限的合法顶层 JSON Object，剥离保留键后重新序列化为紧凑 JSON 字符串。
     *
     * @param rawJson   原始参数 JSON 字符串（可为 {@code null} 或空白）
     * @param maxLength 允许的最大字符串长度（字节/字符安全阈值）
     * @return 剥离保留键后的紧凑 JSON 字符串；入参为空白时返回 {@code null}
     */
    public String sanitizeAndNormalizeJson(String rawJson, int maxLength) {
        if (!StringUtils.hasText(rawJson)) {
            return null;
        }
        Map<String, Object> sanitizedMap = parseSanitizedMap(rawJson, maxLength);
        try {
            String normalized = objectMapper.writeValueAsString(sanitizedMap);
            if (normalized.length() > maxLength) {
                throw new BusinessException(ExtJobLocalResultCode.JOB_PARAMS_INVALID);
            }
            return normalized;
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BusinessException(ExtJobLocalResultCode.JOB_PARAMS_INVALID, ex);
        }
    }

    /**
     * 校验参数文本为空或合法顶层 JSON Object，剥离保留键后返回不可变映射。
     *
     * @param rawJson   原始参数 JSON 字符串（可为 {@code null} 或空白）
     * @param maxLength 允许的最大字符串长度
     * @return 剥离保留键后的不可变参数映射（空白时返回空不可变映射）
     */
    public Map<String, Object> parseSanitizedMap(String rawJson, int maxLength) {
        if (!StringUtils.hasText(rawJson)) {
            return Collections.emptyMap();
        }
        String trimmed = rawJson.trim();
        if (trimmed.length() > maxLength) {
            throw new BusinessException(ExtJobLocalResultCode.JOB_PARAMS_INVALID);
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(trimmed);
        } catch (Exception ex) {
            throw new BusinessException(ExtJobLocalResultCode.JOB_PARAMS_INVALID, ex);
        }
        if (root == null || !root.isObject()) {
            throw new BusinessException(ExtJobLocalResultCode.JOB_PARAMS_INVALID);
        }
        try {
            LinkedHashMap<String, Object> rawMap = objectMapper.convertValue(root, MAP_TYPE_REF);
            return stripReservedKeys(rawMap);
        } catch (Exception ex) {
            throw new BusinessException(ExtJobLocalResultCode.JOB_PARAMS_INVALID, ex);
        }
    }

    /**
     * 解析持久化 {@code defaultParams} 并对本次调度参数执行保留键剥离与顶层浅合并（同键以本次传入覆盖默认值）。
     *
     * @param defaultParamsJson 持久化默认 JSON 参数（可空；容错忽略历史脏数据）
     * @param runtimeParams     本次调度/手动触发传入参数（可空）
     * @return 不可变生效参数映射
     */
    public Map<String, Object> mergeEffectiveParams(String defaultParamsJson, Map<String, Object> runtimeParams) {
        Map<String, Object> merged = new LinkedHashMap<>();
        if (StringUtils.hasText(defaultParamsJson)) {
            try {
                JsonNode root = objectMapper.readTree(defaultParamsJson.trim());
                if (root != null && root.isObject()) {
                    LinkedHashMap<String, Object> base = objectMapper.convertValue(root, MAP_TYPE_REF);
                    merged.putAll(stripReservedKeys(base));
                }
            } catch (Exception ignored) {
                // 运行期兜底防御异常持久化文本不阻断合并，其余字段按规则交由处理器处理
            }
        }
        if (runtimeParams != null && !runtimeParams.isEmpty()) {
            merged.putAll(stripReservedKeys(runtimeParams));
        }
        return merged.isEmpty() ? Collections.emptyMap() : Collections.unmodifiableMap(merged);
    }

    /**
     * 从任意 Map 中剔除上下文保留键并返回不可变拷贝。
     *
     * @param source 原始参数 Map
     * @return 不含保留键的不可变映射
     */
    public Map<String, Object> stripReservedKeys(Map<String, Object> source) {
        if (source == null || source.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, Object> sanitized = new LinkedHashMap<>(source.size());
        for (Map.Entry<String, Object> entry : source.entrySet()) {
            String key = entry.getKey();
            if (key == null || RESERVED_PARAM_KEYS.contains(key)) {
                continue;
            }
            sanitized.put(key, entry.getValue());
        }
        return sanitized.isEmpty() ? Collections.emptyMap() : Collections.unmodifiableMap(sanitized);
    }
}
