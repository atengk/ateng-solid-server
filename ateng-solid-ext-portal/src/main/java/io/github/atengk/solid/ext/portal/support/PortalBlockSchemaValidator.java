package io.github.atengk.solid.ext.portal.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.portal.enums.ExtPortalResultCode;
import io.github.atengk.solid.ext.portal.enums.PortalBlockTypeEnum;
import lombok.RequiredArgsConstructor;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 门户 10 类受控首页结构化区块强校验器（白名单类型、64KB 体积上限、核心语义字段、数组容量上限及全量 URL/媒体键安全扫描，零 Servlet 依赖）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@RequiredArgsConstructor
public class PortalBlockSchemaValidator {

    /**
     * 区块 {@code config_json} 与单语种 {@code content_json} 各自允许的最大 UTF-8 字节体积（64KB）
     */
    public static final int MAX_BLOCK_JSON_BYTES = 64 * 1024;

    private static final int MAX_STATS_ITEMS = 6;
    private static final int MAX_FEATURES_ITEMS = 12;
    private static final int MAX_LOGO_WALL_ITEMS = 36;
    private static final int MAX_TESTIMONIALS_ITEMS = 12;
    private static final int MAX_FAQ_ITEMS = 30;
    private static final int MAX_SHOWCASE_ITEMS = 24;

    private static final Set<String> LINK_FIELD_NAMES = Set.of(
            "href", "url", "link", "linkurl", "ctaurl", "targeturl", "website", "websiteurl", "demourl", "docurl"
    );

    private static final Set<String> MEDIA_KEY_FIELD_NAMES = Set.of(
            "imagekey", "coverkey", "logokey", "darklogokey", "avatarkey",
            "iconkey", "bannerkey", "backgroundimagekey", "mediakey", "posterkey"
    );

    private final ObjectMapper objectMapper;
    private final PortalMediaStorageHelper mediaStorageHelper;

    /**
     * 校验区块类型是否在 10 类受控白名单内，非法抛 {@code 131007}。
     *
     * @param rawBlockType 原始区块类型
     * @return 规范化区块类型枚举
     */
    public PortalBlockTypeEnum requireAllowedBlockType(String rawBlockType) {
        PortalBlockTypeEnum type = PortalBlockTypeEnum.fromCode(rawBlockType);
        if (type == null) {
            throw new BusinessException(
                    ExtPortalResultCode.PORTAL_BLOCK_SCHEMA_INVALID,
                    "不支持的首页区块类型: " + rawBlockType
            );
        }
        return type;
    }

    /**
     * 校验并序列化语种无关配置 {@code config_json}（体积上限 64KB + 橱窗容量限制 + URL/媒体键安全扫描）。
     *
     * @param tenantId  当前工作租户主键
     * @param blockType 区块类型枚举
     * @param config    配置 Map（可为空）
     * @return 校验通过后的紧凑 JSON 字符串
     */
    public String validateAndSerializeConfig(
            Long tenantId,
            PortalBlockTypeEnum blockType,
            Map<String, Object> config
    ) {
        Map<String, Object> safeConfig = config != null ? config : Map.of();
        String json = serializeWithSizeLimit(safeConfig, "区块结构配置 config_json");

        // 1. 递归校验所有链接与媒体对象键字段
        scanNodeForUrlAndMediaPolicy(tenantId, null, safeConfig, "config");

        // 2. 橱窗类区块校验展示模式、手选条目上限与数量上限
        if (blockType.isShowcaseBlock()) {
            Object rawLimit = safeConfig.get("limit");
            if (rawLimit != null) {
                int limit = parsePositiveInt(rawLimit, "橱窗展示数量 limit");
                if (limit < 1 || limit > MAX_SHOWCASE_ITEMS) {
                    throw new BusinessException(
                            ExtPortalResultCode.PORTAL_BLOCK_SCHEMA_INVALID,
                            "橱窗展示数量 limit 必须在 1 ~ " + MAX_SHOWCASE_ITEMS + " 之间"
                    );
                }
            }
            Object rawItemIds = safeConfig.get("itemIds");
            if (rawItemIds != null) {
                if (!(rawItemIds instanceof Collection<?> collection)) {
                    throw new BusinessException(
                            ExtPortalResultCode.PORTAL_BLOCK_SCHEMA_INVALID,
                            "橱窗手选条目 itemIds 必须为数组"
                    );
                }
                if (collection.size() > MAX_SHOWCASE_ITEMS) {
                    throw new BusinessException(
                            ExtPortalResultCode.PORTAL_BLOCK_SCHEMA_INVALID,
                            "橱窗手选条目数量不能超过 " + MAX_SHOWCASE_ITEMS + " 项"
                    );
                }
            }
        }
        return json;
    }

    /**
     * 校验并序列化单语种区块内容 {@code content_json}（体积上限 64KB + 类型专属语义与数组上限 + 全量 URL/媒体键安全扫描）。
     *
     * @param tenantId   当前工作租户主键
     * @param blockType  区块类型枚举
     * @param localeCode 语种编码
     * @param content    多语内容 Map（可为空）
     * @return 校验通过后的紧凑 JSON 字符串
     */
    public String validateAndSerializeContent(
            Long tenantId,
            PortalBlockTypeEnum blockType,
            String localeCode,
            Map<String, Object> content
    ) {
        Map<String, Object> safeContent = content != null ? content : Map.of();
        String json = serializeWithSizeLimit(safeContent, "区块多语内容 content_json(" + localeCode + ")");

        // 1. 全量递归扫描链接协议白名单与持久化媒体键，防 javascript:/data:/vbscript:/预签名 URL 注入
        scanNodeForUrlAndMediaPolicy(tenantId, null, safeContent, "content(" + localeCode + ")");

        // 2. 按 10 类受控区块白名单执行专属结构与数组容量强校验
        switch (blockType) {
            case HERO -> validateOptionalCtaPair(safeContent, false);
            case CTA_BANNER -> validateOptionalCtaPair(safeContent, true);
            case STATS -> validateTypedItemsArray(safeContent, "items", MAX_STATS_ITEMS, List.of("label", "value"), "数字指标");
            case FEATURES -> validateTypedItemsArray(safeContent, "items", MAX_FEATURES_ITEMS, List.of("title"), "能力特性");
            case LOGO_WALL -> validateLogoWallItems(safeContent);
            case TESTIMONIALS -> validateTypedItemsArray(safeContent, "items", MAX_TESTIMONIALS_ITEMS, List.of("quote", "author"), "客户证言");
            case FAQ -> validateTypedItemsArray(safeContent, "items", MAX_FAQ_ITEMS, List.of("question", "answer"), "常见问题");
            case PRODUCTS_SHOWCASE, CASES_SHOWCASE, NEWS_SHOWCASE -> validateOptionalCtaObject(safeContent.get("moreCta"), "moreCta");
        }
        return json;
    }

    /**
     * 对内容条目的扩展 JSON（主表 {@code extra_json} 与译表 {@code extra_i18n_json}）执行安全体积与 URL/媒体键扫描。
     *
     * @param tenantId   当前工作租户主键
     * @param extra      扩展 Map
     * @param fieldLabel 字段说明
     * @return 校验通过后的 JSON 字符串（空 Map 返回 {@code null}）
     */
    public String validateAndSerializeEntryExtra(Long tenantId, Map<String, Object> extra, String fieldLabel) {
        if (CollectionUtils.isEmpty(extra)) {
            return null;
        }
        String json = serializeWithSizeLimit(extra, fieldLabel);
        scanNodeForUrlAndMediaPolicy(tenantId, null, extra, fieldLabel);
        return json;
    }

    /**
     * 递归解析区块配置或内容中的媒体对象键，附带返回已解析的可渲染 URL 视图拷贝（不修改原 Map）。
     *
     * @param source 原始 Map
     * @return 深拷贝且在媒体键同级追加可读 URL 的 Map
     */
    public Map<String, Object> enrichMediaUrlsForPublic(Map<String, Object> source) {
        if (CollectionUtils.isEmpty(source)) {
            return new LinkedHashMap<>();
        }
        return enrichMap(source);
    }

    private void validateOptionalCtaPair(Map<String, Object> content, boolean primaryRequired) {
        Object primaryCta = content.get("primaryCta");
        if (primaryCta == null) {
            if (primaryRequired) {
                throw new BusinessException(
                        ExtPortalResultCode.PORTAL_BLOCK_SCHEMA_INVALID,
                        "行动转化横幅（cta_banner）必须提供 primaryCta 主按钮配置"
                );
            }
        } else {
            validateCtaObject(primaryCta, "primaryCta");
        }
        validateOptionalCtaObject(content.get("secondaryCta"), "secondaryCta");
    }

    private void validateOptionalCtaObject(Object rawCta, String label) {
        if (rawCta != null) {
            validateCtaObject(rawCta, label);
        }
    }

    private void validateCtaObject(Object rawCta, String label) {
        if (!(rawCta instanceof Map<?, ?> map)) {
            throw new BusinessException(
                    ExtPortalResultCode.PORTAL_BLOCK_SCHEMA_INVALID,
                    label + " 必须为包含 label 与 href 的对象"
            );
        }
        String text = asTrimmedString(map.get("label"));
        String href = asTrimmedString(map.get("href"));
        if (!StringUtils.hasText(text) || !StringUtils.hasText(href)) {
            throw new BusinessException(
                    ExtPortalResultCode.PORTAL_BLOCK_SCHEMA_INVALID,
                    label + " 必须包含非空 label 与 href"
            );
        }
        PortalUrlAndDomainValidator.validateSafeLinkUrl(href, true, true, label + ".href");
    }

    private void validateTypedItemsArray(
            Map<String, Object> content,
            String key,
            int maxSize,
            List<String> requiredFields,
            String itemLabel
    ) {
        Object rawItems = content.get(key);
        if (!(rawItems instanceof Collection<?> items) || items.isEmpty()) {
            throw new BusinessException(
                    ExtPortalResultCode.PORTAL_BLOCK_SCHEMA_INVALID,
                    itemLabel + "区块必须提供非空 " + key + " 数组"
            );
        }
        if (items.size() > maxSize) {
            throw new BusinessException(
                    ExtPortalResultCode.PORTAL_BLOCK_SCHEMA_INVALID,
                    itemLabel + "数组长度超出上限，最多允许 " + maxSize + " 项"
            );
        }
        int index = 0;
        for (Object item : items) {
            if (!(item instanceof Map<?, ?> map)) {
                throw new BusinessException(
                        ExtPortalResultCode.PORTAL_BLOCK_SCHEMA_INVALID,
                        itemLabel + "第 " + (index + 1) + " 项必须为对象"
                );
            }
            for (String required : requiredFields) {
                if (!StringUtils.hasText(asTrimmedString(map.get(required)))) {
                    throw new BusinessException(
                            ExtPortalResultCode.PORTAL_BLOCK_SCHEMA_INVALID,
                            itemLabel + "第 " + (index + 1) + " 项缺少必填字段 " + required
                    );
                }
            }
            index++;
        }
    }

    private void validateLogoWallItems(Map<String, Object> content) {
        Object rawItems = content.get("items");
        if (!(rawItems instanceof Collection<?> items) || items.isEmpty()) {
            throw new BusinessException(
                    ExtPortalResultCode.PORTAL_BLOCK_SCHEMA_INVALID,
                    "客户 Logo 墙必须提供非空 items 数组"
            );
        }
        if (items.size() > MAX_LOGO_WALL_ITEMS) {
            throw new BusinessException(
                    ExtPortalResultCode.PORTAL_BLOCK_SCHEMA_INVALID,
                    "客户 Logo 墙数组长度超出上限，最多允许 " + MAX_LOGO_WALL_ITEMS + " 项"
            );
        }
        int index = 0;
        for (Object item : items) {
            if (!(item instanceof Map<?, ?> map)) {
                throw new BusinessException(
                        ExtPortalResultCode.PORTAL_BLOCK_SCHEMA_INVALID,
                        "Logo 墙第 " + (index + 1) + " 项必须为对象"
                );
            }
            String name = asTrimmedString(map.get("name"));
            String logoKey = asTrimmedString(map.get("logoKey"));
            if (!StringUtils.hasText(name) && !StringUtils.hasText(logoKey)) {
                throw new BusinessException(
                        ExtPortalResultCode.PORTAL_BLOCK_SCHEMA_INVALID,
                        "Logo 墙第 " + (index + 1) + " 项须至少包含 name 或 logoKey"
                );
            }
            index++;
        }
    }

    private void scanNodeForUrlAndMediaPolicy(Long tenantId, String fieldName, Object node, String path) {
        if (node == null) {
            return;
        }
        if (node instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String key = entry.getKey() != null ? String.valueOf(entry.getKey()) : "";
                scanNodeForUrlAndMediaPolicy(tenantId, key, entry.getValue(), path + "." + key);
            }
            return;
        }
        if (node instanceof Collection<?> collection) {
            int idx = 0;
            for (Object item : collection) {
                scanNodeForUrlAndMediaPolicy(tenantId, fieldName, item, path + "[" + idx + "]");
                idx++;
            }
            return;
        }
        if (node instanceof String str) {
            String trimmed = str.trim();
            if (trimmed.isEmpty()) {
                return;
            }
            // 全局危险伪协议兜底拦截（防止伪装字段名绕过校验）
            String lower = trimmed.toLowerCase(Locale.ROOT);
            if (lower.startsWith("javascript:") || lower.startsWith("data:") || lower.startsWith("vbscript:")) {
                throw new BusinessException(
                        ExtPortalResultCode.PORTAL_URL_POLICY_VIOLATED,
                        path + " 禁止包含危险协议（javascript:/data:/vbscript:）"
                );
            }
            if (fieldName == null) {
                return;
            }
            String lowerField = fieldName.trim().toLowerCase(Locale.ROOT);
            if (MEDIA_KEY_FIELD_NAMES.contains(lowerField)
                    || lowerField.endsWith("imagekey")
                    || lowerField.endsWith("logokey")
                    || lowerField.endsWith("coverkey")) {
                mediaStorageHelper.validatePersistablePublicImageKey(tenantId, trimmed, false, path);
            } else if (LINK_FIELD_NAMES.contains(lowerField)
                    || lowerField.endsWith("href")
                    || lowerField.endsWith("url")) {
                PortalUrlAndDomainValidator.validateSafeLinkUrl(trimmed, true, false, path);
            }
        }
    }

    private Map<String, Object> enrichMap(Map<?, ?> raw) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : raw.entrySet()) {
            if (entry.getKey() == null) {
                continue;
            }
            String key = String.valueOf(entry.getKey());
            Object value = entry.getValue();
            Object enrichedValue = enrichValue(value);
            result.put(key, enrichedValue);

            if (value instanceof String str && StringUtils.hasText(str)) {
                String lowerKey = key.toLowerCase(Locale.ROOT);
                if (MEDIA_KEY_FIELD_NAMES.contains(lowerKey) || lowerKey.endsWith("key")) {
                    String resolvedUrl = mediaStorageHelper.resolvePublicImageUrl(str);
                    if (resolvedUrl != null && key.endsWith("Key") && key.length() > 3) {
                        String urlField = key.substring(0, key.length() - 3) + "Url";
                        result.putIfAbsent(urlField, resolvedUrl);
                    }
                }
            }
        }
        return result;
    }

    private Object enrichValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            return enrichMap(map);
        }
        if (value instanceof Collection<?> col) {
            return col.stream().map(this::enrichValue).toList();
        }
        return value;
    }

    private String serializeWithSizeLimit(Map<String, Object> map, String fieldLabel) {
        String json = PortalJsonHelper.toJson(objectMapper, map);
        int byteLen = json.getBytes(StandardCharsets.UTF_8).length;
        if (byteLen > MAX_BLOCK_JSON_BYTES) {
            throw new BusinessException(
                    ExtPortalResultCode.PORTAL_BLOCK_SCHEMA_INVALID,
                    fieldLabel + " 体积超出 64KB 上限（当前 " + byteLen + " 字节）"
            );
        }
        return json;
    }

    private static int parsePositiveInt(Object raw, String fieldLabel) {
        if (raw instanceof Number number) {
            return number.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(raw).trim());
        } catch (NumberFormatException ex) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_BLOCK_SCHEMA_INVALID, fieldLabel + " 必须为有效整数");
        }
    }

    private static String asTrimmedString(Object value) {
        return value == null ? null : String.valueOf(value).trim();
    }
}
