package io.github.atengk.solid.ext.ai.support;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * AI 模型 {@code apiKey} 脱敏掩码判定与附加请求头 {@code customHeaders} 安全编解码及合并器。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RequiredArgsConstructor
public class AiModelSecretCodec {

    private static final TypeReference<LinkedHashMap<String, String>> HEADER_MAP_TYPE = new TypeReference<>() {
    };
    private static final String MASK_SENTINEL = "****";

    private final ObjectMapper objectMapper;

    /**
     * 生成不可逆脱敏密钥掩码快照（如 {@code sk-****1234}）。
     *
     * @param rawApiKey 原始明文密钥
     * @return 脱敏掩码字符串；输入为空时返回 {@code null}
     */
    public String maskApiKey(String rawApiKey) {
        String trimmed = AiContextSupport.trimToNull(rawApiKey);
        if (trimmed == null) {
            return null;
        }
        int len = trimmed.length();
        if (len <= 4) {
            return MASK_SENTINEL;
        }
        if (len <= 8) {
            return trimmed.charAt(0) + MASK_SENTINEL + trimmed.substring(len - 2);
        }
        String prefix = trimmed.startsWith("sk-") ? "sk-" : trimmed.substring(0, 3);
        return prefix + MASK_SENTINEL + trimmed.substring(len - 4);
    }

    /**
     * 判断编辑态提交的密钥是否为哨兵值（空串、等于既有脱敏掩码或包含通用 {@code ****} 占位符），
     * 命中时应原封保留历史加密密文。
     *
     * @param incomingApiKey   编辑请求提交的密钥字段
     * @param existingMasked   库中既有脱敏掩码快照
     * @return 若应保留原密文返回 {@code true}
     */
    public boolean isPreserveKeySentinel(String incomingApiKey, String existingMasked) {
        String trimmed = AiContextSupport.trimToNull(incomingApiKey);
        if (trimmed == null) {
            return true;
        }
        if (existingMasked != null && existingMasked.equals(trimmed)) {
            return true;
        }
        return trimmed.contains(MASK_SENTINEL);
    }

    /**
     * 将附加请求头映射序列化为 JSON 字符串（为空映射时返回 {@code null}）。
     *
     * @param headers 规范化请求头映射
     * @return JSON 字符串或 {@code null}
     */
    public String encodeCustomHeaders(Map<String, String> headers) {
        if (CollectionUtils.isEmpty(headers)) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(headers);
        } catch (Exception ex) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "附加请求头序列化失败", ex);
        }
    }

    /**
     * 解码加密持久化列解密后的 JSON 请求头映射（永不返回 {@code null}）。
     *
     * @param decodedJson 解密后的 JSON 字符串
     * @return 键值对映射（只读安全副本）
     */
    public Map<String, String> decodeCustomHeaders(String decodedJson) {
        if (!StringUtils.hasText(decodedJson)) {
            return Collections.emptyMap();
        }
        try {
            Map<String, String> parsed = objectMapper.readValue(decodedJson, HEADER_MAP_TYPE);
            return CollectionUtils.isEmpty(parsed) ? Collections.emptyMap() : parsed;
        } catch (Exception ex) {
            throw new IllegalStateException("AI 模型附加请求头 JSON 解析失败", ex);
        }
    }

    /**
     * 从已解密的 JSON 提取只读键名列表（绝不返回任何请求头密文值）。
     *
     * @param decodedJson 解密后的 JSON 字符串
     * @return 排序去重的请求头名称列表
     */
    public List<String> extractHeaderKeys(String decodedJson) {
        Map<String, String> headers = decodeCustomHeaders(decodedJson);
        if (headers.isEmpty()) {
            return Collections.emptyList();
        }
        return headers.keySet().stream().sorted().toList();
    }

    /**
     * 校验新建场景提交的附加请求头集合，返回规范化键值对。
     *
     * @param incoming 提交请求头映射
     * @return 校验后的有序映射
     */
    public Map<String, String> sanitizeNewCustomHeaders(Map<String, String> incoming) {
        if (CollectionUtils.isEmpty(incoming)) {
            return Collections.emptyMap();
        }
        Map<String, String> sanitized = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : incoming.entrySet()) {
            String key = validateHeaderName(entry.getKey());
            String value = AiContextSupport.trimToNull(entry.getValue());
            if (value == null || containsControlChar(value)) {
                throw new BusinessException(CommonResultCode.BAD_REQUEST, "请求头 [" + key + "] 取值不能为空或包含换行控制符");
            }
            if (value.contains(MASK_SENTINEL)) {
                throw new BusinessException(CommonResultCode.BAD_REQUEST, "新建模型时请求头 [" + key + "] 不能传入脱敏掩码");
            }
            sanitized.put(key, value);
        }
        return sanitized;
    }

    /**
     * 编辑场景按密钥级合并附加请求头（支持显式全清空、指定键删除、传空/哨兵保留旧值及覆写新值）。
     *
     * @param existingJson 历史请求头 JSON
     * @param incoming     本次增量请求头
     * @param removeKeys   显式移除的请求头名称列表
     * @param clearAll     是否清空全部附加请求头
     * @return 合并后的加密序列化 JSON（为空时返回 {@code null}）
     */
    public String mergeCustomHeaders(
            String existingJson,
            Map<String, String> incoming,
            Collection<String> removeKeys,
            Boolean clearAll
    ) {
        if (Boolean.TRUE.equals(clearAll)) {
            return null;
        }
        Map<String, String> merged = new LinkedHashMap<>(decodeCustomHeaders(existingJson));
        Set<String> removed = new HashSet<>();
        if (removeKeys != null) {
            for (String rawRemove : removeKeys) {
                String trimmed = AiContextSupport.trimToNull(rawRemove);
                if (trimmed != null) {
                    removed.add(trimmed);
                    merged.remove(trimmed);
                }
            }
        }
        if (incoming != null) {
            for (Map.Entry<String, String> entry : incoming.entrySet()) {
                String key = validateHeaderName(entry.getKey());
                if (removed.contains(key)) {
                    continue;
                }
                String value = AiContextSupport.trimToNull(entry.getValue());
                if (value == null || value.contains(MASK_SENTINEL)) {
                    // 留空或哨兵仅保留已有键原密文；若该键此前不存在则拒绝空占位写入
                    if (!merged.containsKey(key)) {
                        throw new BusinessException(
                                CommonResultCode.BAD_REQUEST,
                                "新增请求头 [" + key + "] 时必须提供有效取值"
                        );
                    }
                    continue;
                }
                if (containsControlChar(value)) {
                    throw new BusinessException(
                            CommonResultCode.BAD_REQUEST,
                            "请求头 [" + key + "] 取值包含非法控制字符"
                    );
                }
                merged.put(key, value);
            }
        }
        return encodeCustomHeaders(merged);
    }

    private static String validateHeaderName(String rawName) {
        String name = AiContextSupport.trimToNull(rawName);
        if (name == null || containsControlChar(name) || name.length() > 128) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "附加请求头名称不合法");
        }
        if ("host".equalsIgnoreCase(name) || "content-length".equalsIgnoreCase(name)) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "禁止通过附加请求头覆写受保护协议头: " + name);
        }
        return name;
    }

    private static boolean containsControlChar(String value) {
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (ch == '\r' || ch == '\n' || ch == '\0') {
                return true;
            }
        }
        return false;
    }
}
