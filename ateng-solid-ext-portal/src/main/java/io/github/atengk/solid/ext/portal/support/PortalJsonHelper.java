package io.github.atengk.solid.ext.portal.support;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 门户 JSON 序列化、多语短字典解析、强 {@code ETag} 计算与 {@code If-None-Match} 条件匹配工具（零 Servlet 依赖）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
public final class PortalJsonHelper {

    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {
    };
    private static final TypeReference<List<Long>> LONG_LIST_TYPE = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, String>> STRING_MAP_TYPE = new TypeReference<>() {
    };
    private static final TypeReference<List<Map<String, Object>>> MAP_LIST_TYPE = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, Object>> OBJECT_MAP_TYPE = new TypeReference<>() {
    };

    private PortalJsonHelper() {
    }

    /**
     * 安全反序列化字符串数组 JSON，空值或异常返回空列表。
     *
     * @param mapper Jackson 映射器
     * @param json   原始 JSON 字符串
     * @return 不可为 {@code null} 的字符串列表
     */
    public static List<String> parseStringList(ObjectMapper mapper, String json) {
        if (!StringUtils.hasText(json)) {
            return Collections.emptyList();
        }
        try {
            List<String> parsed = mapper.readValue(json, STRING_LIST_TYPE);
            return parsed != null ? parsed : Collections.emptyList();
        } catch (Exception ex) {
            return Collections.emptyList();
        }
    }

    /**
     * 安全反序列化长整型数组 JSON（兼容字符串数字），空值或异常返回空列表。
     *
     * @param mapper Jackson 映射器
     * @param json   原始 JSON 字符串
     * @return 不可为 {@code null} 的长整型列表
     */
    public static List<Long> parseLongList(ObjectMapper mapper, String json) {
        if (!StringUtils.hasText(json)) {
            return Collections.emptyList();
        }
        try {
            List<Long> parsed = mapper.readValue(json, LONG_LIST_TYPE);
            return parsed != null ? parsed : Collections.emptyList();
        } catch (Exception ex) {
            return Collections.emptyList();
        }
    }

    /**
     * 安全反序列化多语短文本字典 JSON（{@code {"zh-CN":"...","en-US":"..."}}），空值返回空有序 Map。
     *
     * @param mapper Jackson 映射器
     * @param json   原始 JSON 字符串
     * @return 不可为 {@code null} 的有序多语字典
     */
    public static Map<String, String> parseI18nMap(ObjectMapper mapper, String json) {
        if (!StringUtils.hasText(json)) {
            return new LinkedHashMap<>();
        }
        try {
            Map<String, String> parsed = mapper.readValue(json, STRING_MAP_TYPE);
            return parsed != null ? new LinkedHashMap<>(parsed) : new LinkedHashMap<>();
        } catch (Exception ex) {
            return new LinkedHashMap<>();
        }
    }

    /**
     * 安全反序列化对象数组 JSON（如社媒外链数组），空值返回空列表。
     *
     * @param mapper Jackson 映射器
     * @param json   原始 JSON 字符串
     * @return 不可为 {@code null} 的对象数组
     */
    public static List<Map<String, Object>> parseMapList(ObjectMapper mapper, String json) {
        if (!StringUtils.hasText(json)) {
            return Collections.emptyList();
        }
        try {
            List<Map<String, Object>> parsed = mapper.readValue(json, MAP_LIST_TYPE);
            return parsed != null ? parsed : Collections.emptyList();
        } catch (Exception ex) {
            return Collections.emptyList();
        }
    }

    /**
     * 按“目标语种 ➔ 站点默认语种 ➔ 首个非空值”回退解析多语短文本。
     *
     * @param i18nMap       多语字典
     * @param targetLocale  目标语种
     * @param defaultLocale 站点默认语种
     * @return 解析后的展示文本（无匹配返回空字符串）
     */
    public static String resolveI18nText(Map<String, String> i18nMap, String targetLocale, String defaultLocale) {
        if (CollectionUtils.isEmpty(i18nMap)) {
            return "";
        }
        if (StringUtils.hasText(targetLocale) && StringUtils.hasText(i18nMap.get(targetLocale))) {
            return i18nMap.get(targetLocale).trim();
        }
        if (StringUtils.hasText(defaultLocale) && StringUtils.hasText(i18nMap.get(defaultLocale))) {
            return i18nMap.get(defaultLocale).trim();
        }
        for (String val : i18nMap.values()) {
            if (StringUtils.hasText(val)) {
                return val.trim();
            }
        }
        return "";
    }

    /**
     * 将对象序列化为紧凑 JSON 字符串。
     *
     * @param mapper Jackson 映射器
     * @param value  待序列化对象
     * @return JSON 字符串
     */
    public static String toJson(ObjectMapper mapper, Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException("门户数据 JSON 序列化失败", ex);
        }
    }

    /**
     * 基于对象规范序列化结果生成带双引号的强 {@code ETag}（SHA-256 截断 32 位十六进制）。
     *
     * @param mapper   Jackson 映射器
     * @param seedMeta 附加元数据（如租户、语种、站点版本号）
     * @param payload  响应体载荷
     * @return 带双引号强 {@code ETag}（形如 {@code "a1b2..."}）
     */
    public static String computeStrongEtag(ObjectMapper mapper, String seedMeta, Object payload) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            if (StringUtils.hasText(seedMeta)) {
                digest.update(seedMeta.getBytes(StandardCharsets.UTF_8));
                digest.update((byte) '|');
            }
            digest.update(toJson(mapper, payload).getBytes(StandardCharsets.UTF_8));
            byte[] hash = digest.digest();
            return "\"" + HexFormat.of().formatHex(hash, 0, 16) + "\"";
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("缺少 SHA-256 摘要算法", ex);
        }
    }

    /**
     * 判断请求头 {@code If-None-Match} 是否命中当前强 {@code ETag}（支持逗号多值、弱标记剥离与通配符 {@code *}）。
     *
     * @param ifNoneMatch 请求头值
     * @param currentEtag 当前资源强 {@code ETag}
     * @return 命中返回 {@code true}
     */
    public static boolean matchesIfNoneMatch(String ifNoneMatch, String currentEtag) {
        if (!StringUtils.hasText(ifNoneMatch) || !StringUtils.hasText(currentEtag)) {
            return false;
        }
        String normalizedCurrent = stripWeakPrefix(currentEtag.trim());
        for (String token : ifNoneMatch.split(",")) {
            String trimmed = token.trim();
            if ("*".equals(trimmed)) {
                return true;
            }
            if (normalizedCurrent.equals(stripWeakPrefix(trimmed))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 规范化并去重语种列表（保证有序且至少包含默认语种）。
     *
     * @param defaultLocale 规范化后的默认语种
     * @param rawLocales    原始语种列表
     * @return 去重规范化后的启用语种列表
     */
    public static List<String> normalizeEnabledLocales(String defaultLocale, List<String> rawLocales) {
        List<String> result = new ArrayList<>();
        result.add(defaultLocale);
        if (!CollectionUtils.isEmpty(rawLocales)) {
            for (String item : rawLocales) {
                if (!StringUtils.hasText(item)) {
                    continue;
                }
                String normalized = PortalUrlAndDomainValidator.validateLocaleCode(item);
                if (!result.contains(normalized)) {
                    result.add(normalized);
                }
            }
        }
        return result;
    }

    /**
     * 安全反序列化通用 JSON 对象为有序 {@code Map<String, Object>}，空值或异常返回空有序 Map。
     *
     * @param mapper Jackson 映射器
     * @param json   原始 JSON 字符串
     * @return 不可为 {@code null} 的有序 Map
     */
    public static Map<String, Object> parseObjectMap(ObjectMapper mapper, String json) {
        if (!StringUtils.hasText(json)) {
            return new LinkedHashMap<>();
        }
        try {
            Map<String, Object> parsed = mapper.readValue(json, OBJECT_MAP_TYPE);
            return parsed != null ? new LinkedHashMap<>(parsed) : new LinkedHashMap<>();
        } catch (Exception ex) {
            return new LinkedHashMap<>();
        }
    }

    /**
     * 转义 ANSI SQL {@code LIKE ... ESCAPE '!'} 模糊查询关键词并包裹首尾通配符。
     *
     * @param rawKeyword 原始搜索词
     * @return 小写转义后的 LIKE 模式（空值返回 {@code null}）
     */
    public static String toEscapedLikePattern(String rawKeyword) {
        if (!StringUtils.hasText(rawKeyword)) {
            return null;
        }
        String trimmed = rawKeyword.trim().toLowerCase(java.util.Locale.ROOT);
        String escaped = trimmed
                .replace("!", "!!")
                .replace("%", "!%")
                .replace("_", "!_");
        return "%" + escaped + "%";
    }

    private static String stripWeakPrefix(String etag) {
        if (etag.startsWith("W/") || etag.startsWith("w/")) {
            return etag.substring(2).trim();
        }
        return etag;
    }
}
