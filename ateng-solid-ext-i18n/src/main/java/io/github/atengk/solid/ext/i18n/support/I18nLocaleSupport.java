package io.github.atengk.solid.ext.i18n.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.util.DigestUtil;
import io.github.atengk.boot.i18n.template.I18nTemplate;
import io.github.atengk.boot.i18n.web.AtengLocaleResolver;
import io.github.atengk.solid.ext.i18n.entity.ExtI18nLanguage;
import io.github.atengk.solid.ext.i18n.enums.ExtI18nResultCode;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 语种 BCP-47 严格归一化、回退链协商及强 {@code ETag} 计算支撑工具（零 Servlet 依赖）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public final class I18nLocaleSupport {

    private static final int MAX_LOCALE_CODE_LENGTH = 32;
    private static final Pattern BCP47_PATTERN = Pattern.compile(
            "^[a-zA-Z]{2,3}(-[a-zA-Z]{4})?(-([a-zA-Z]{2}|[0-9]{3}))?$"
    );

    private I18nLocaleSupport() {
    }

    /**
     * 严格校验并经 {@link AtengLocaleResolver#parseAndNormalize(String)} 归一化 BCP-47 语种标签。
     *
     * @param rawTag 原始语种标签
     * @return 归一化 BCP-47 语种标签（如 {@code zh-CN}、{@code en-US}）
     * @throws BusinessException 标签为空、超长或格式非法时抛出 {@link ExtI18nResultCode#INVALID_LOCALE_CODE}
     */
    public static String normalizeStrict(String rawTag) {
        if (!StringUtils.hasText(rawTag)) {
            throw new BusinessException(ExtI18nResultCode.INVALID_LOCALE_CODE);
        }
        String candidate = rawTag.trim().replace('_', '-');
        if (candidate.length() > MAX_LOCALE_CODE_LENGTH || !BCP47_PATTERN.matcher(candidate).matches()) {
            throw new BusinessException(ExtI18nResultCode.INVALID_LOCALE_CODE,
                    "语种标签格式不合法: " + rawTag.trim() + "，须符合 BCP-47 规范（如 zh-CN、en-US）");
        }
        Locale parsed = AtengLocaleResolver.parseAndNormalize(candidate);
        if (parsed == null) {
            throw new BusinessException(ExtI18nResultCode.INVALID_LOCALE_CODE,
                    "语种标签无法解析: " + rawTag.trim());
        }
        String normalized = parsed.toLanguageTag();
        if (!StringUtils.hasText(normalized) || "und".equalsIgnoreCase(normalized)
                || normalized.length() > MAX_LOCALE_CODE_LENGTH) {
            throw new BusinessException(ExtI18nResultCode.INVALID_LOCALE_CODE,
                    "语种标签归一化失败: " + rawTag.trim());
        }
        return normalized;
    }

    /**
     * 按 {@code ?lang= -> X-Locale -> Accept-Language} 优先级抽取去重候选语种标签列表。
     *
     * @param queryLang      查询参数 {@code lang}
     * @param headerLocale   请求头 {@code X-Locale}
     * @param acceptLanguage 请求头 {@code Accept-Language}
     * @return 有序去重候选语种标签集合（无候选返回空列表）
     */
    public static List<String> extractCandidateTags(
            String queryLang,
            String headerLocale,
            String acceptLanguage
    ) {
        Set<String> candidates = new LinkedHashSet<>();
        addCandidateIfValid(candidates, queryLang);
        addCandidateIfValid(candidates, headerLocale);
        if (StringUtils.hasText(acceptLanguage)) {
            List<WeightedTag> weightedTags = parseAcceptLanguageHeader(acceptLanguage);
            for (WeightedTag weighted : weightedTags) {
                addCandidateIfValid(candidates, weighted.tag());
            }
        }
        return candidates.isEmpty() ? List.of() : new ArrayList<>(candidates);
    }

    /**
     * 执行三段式语种协商回退链：精确命中启用语种 ➔ 同主语言前缀匹配 ➔ 平台启用默认语种。
     *
     * @param candidateTags           候选语种标签列表
     * @param enabledLanguages        当前启用态语种清单（建议已按 {@code sort, id} 升序）
     * @param configuredDefaultLocale 配置兜底默认语种
     * @return 协商后的归一化语种标签
     */
    public static String negotiateLocale(
            List<String> candidateTags,
            List<ExtI18nLanguage> enabledLanguages,
            String configuredDefaultLocale
    ) {
        String platformDefault = resolvePlatformDefaultLocale(enabledLanguages, configuredDefaultLocale);
        if (CollectionUtils.isEmpty(enabledLanguages) || CollectionUtils.isEmpty(candidateTags)) {
            return platformDefault;
        }

        // 1. 精确命中启用语种（忽略大小写）
        for (String rawCandidate : candidateTags) {
            String normalized = normalizeCandidateOrNull(rawCandidate);
            if (normalized == null) {
                continue;
            }
            for (ExtI18nLanguage lang : enabledLanguages) {
                if (lang != null && normalized.equalsIgnoreCase(lang.getLocaleCode())) {
                    return lang.getLocaleCode();
                }
            }
        }

        // 2. 同语族主语言前缀匹配（如 en-GB -> en-US、zh-Hans -> zh-CN）
        for (String rawCandidate : candidateTags) {
            String normalized = normalizeCandidateOrNull(rawCandidate);
            if (normalized == null) {
                continue;
            }
            String primaryLanguage = extractPrimaryLanguage(normalized);
            if (primaryLanguage == null) {
                continue;
            }
            for (ExtI18nLanguage lang : enabledLanguages) {
                if (lang != null && primaryLanguage.equalsIgnoreCase(extractPrimaryLanguage(lang.getLocaleCode()))) {
                    return lang.getLocaleCode();
                }
            }
        }

        // 3. 回退平台默认启用语种
        return platformDefault;
    }

    /**
     * 从启用语种列表中解析平台默认语种，若不存在则回退首条启用语种或配置默认值。
     *
     * @param enabledLanguages        启用语种列表
     * @param configuredDefaultLocale 配置默认值
     * @return 平台默认语种标签
     */
    public static String resolvePlatformDefaultLocale(
            List<ExtI18nLanguage> enabledLanguages,
            String configuredDefaultLocale
    ) {
        if (!CollectionUtils.isEmpty(enabledLanguages)) {
            for (ExtI18nLanguage lang : enabledLanguages) {
                if (lang != null && Integer.valueOf(1).equals(lang.getIsDefault())
                        && StringUtils.hasText(lang.getLocaleCode())) {
                    return lang.getLocaleCode();
                }
            }
            ExtI18nLanguage first = enabledLanguages.get(0);
            if (first != null && StringUtils.hasText(first.getLocaleCode())) {
                return first.getLocaleCode();
            }
        }
        String fallback = normalizeCandidateOrNull(configuredDefaultLocale);
        return fallback != null ? fallback : "zh-CN";
    }

    /**
     * 基于生效租户、协商语种与 {@code UI} 词条内容摘要生成强 {@code ETag}。
     *
     * @param effectiveTenantId 生效工作租户 ID
     * @param resolvedLocale    协商后的语种标签
     * @param uiMessages        合并后的公开 UI 词条映射
     * @return 形如 {@code "v1-<24hex>"} 的强 ETag 字符串
     */
    public static String computeStrongEtag(
            Long effectiveTenantId,
            String resolvedLocale,
            Map<String, String> uiMessages
    ) {
        long safeTenant = effectiveTenantId != null ? effectiveTenantId : 0L;
        String safeLocale = StringUtils.hasText(resolvedLocale) ? resolvedLocale : "zh-CN";
        String contentDigest = I18nTemplate.computeVersionDigest(uiMessages);
        String combinedHash = DigestUtil.sha256Hex(safeTenant + "|" + safeLocale + "|" + contentDigest);
        return "\"v1-" + combinedHash.substring(0, 24) + "\"";
    }

    /**
     * 判断请求头 {@code If-None-Match} 是否命中当前强 {@code ETag}（兼容多值逗号分隔、{@code *} 与 {@code W/} 前缀）。
     *
     * @param ifNoneMatch 请求头 {@code If-None-Match}
     * @param currentEtag 当前计算出的强 {@code ETag}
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

    private static String stripWeakPrefix(String etag) {
        return etag.startsWith("W/") ? etag.substring(2).trim() : etag;
    }

    private static void addCandidateIfValid(Set<String> collector, String raw) {
        String normalized = normalizeCandidateOrNull(raw);
        if (normalized != null) {
            collector.add(normalized);
        }
    }

    private static String normalizeCandidateOrNull(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        String trimmed = raw.trim();
        if ("*".equals(trimmed)) {
            return null;
        }
        Locale parsed = AtengLocaleResolver.parseAndNormalize(trimmed);
        if (parsed == null) {
            return null;
        }
        String tag = parsed.toLanguageTag();
        return StringUtils.hasText(tag) && !"und".equalsIgnoreCase(tag) ? tag : null;
    }

    private static String extractPrimaryLanguage(String tag) {
        if (!StringUtils.hasText(tag)) {
            return null;
        }
        int dashIdx = tag.indexOf('-');
        return dashIdx > 0 ? tag.substring(0, dashIdx) : tag;
    }

    private static List<WeightedTag> parseAcceptLanguageHeader(String header) {
        List<WeightedTag> result = new ArrayList<>();
        String[] parts = header.split(",");
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i].trim();
            if (part.isEmpty()) {
                continue;
            }
            String[] segments = part.split(";");
            String tag = segments[0].trim();
            if (tag.isEmpty() || "*".equals(tag)) {
                continue;
            }
            double quality = 1.0d;
            for (int j = 1; j < segments.length; j++) {
                String param = segments[j].trim().toLowerCase(Locale.ROOT);
                if (param.startsWith("q=")) {
                    try {
                        quality = Double.parseDouble(param.substring(2).trim());
                    } catch (NumberFormatException ignored) {
                        quality = 0.0d;
                    }
                }
            }
            if (quality > 0.0d) {
                result.add(new WeightedTag(tag, quality, i));
            }
        }
        result.sort(Comparator.comparingDouble(WeightedTag::quality).reversed()
                .thenComparingInt(WeightedTag::order));
        return result;
    }

    private record WeightedTag(String tag, double quality, int order) {
    }
}
