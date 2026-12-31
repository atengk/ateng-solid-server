package io.github.atengk.solid.ext.portal.search;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.solid.ext.portal.entity.ExtPortalCategory;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalCategoryMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalEntryMapper;
import io.github.atengk.solid.ext.portal.support.PortalJsonHelper;
import io.github.atengk.solid.ext.portal.support.PortalMediaUrlResolver;
import io.github.atengk.solid.ext.portal.vo.PortalSearchHitVO;
import lombok.RequiredArgsConstructor;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 基于 MySQL / PostgreSQL 双库兼容 ANSI {@code LIKE ... ESCAPE '!'} 的默认门户聚合检索引擎实现。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@RequiredArgsConstructor
public class SqlPortalSearchEngine implements PortalSearchEngine {

    private static final int SNIPPET_MAX_LEN = 160;

    private final ExtPortalEntryMapper entryMapper;
    private final ExtPortalCategoryMapper categoryMapper;
    private final PortalMediaUrlResolver mediaUrlResolver;
    private final ObjectMapper objectMapper;

    @Override
    public PageResult<PortalSearchHitVO> search(
            Long tenantId,
            String localeCode,
            String defaultLocale,
            String keyword,
            List<String> entryTypes,
            long current,
            long size
    ) {
        if (!StringUtils.hasText(keyword) || CollectionUtils.isEmpty(entryTypes)) {
            return PageResult.empty(current, size);
        }
        String pattern = PortalJsonHelper.toEscapedLikePattern(keyword);
        Page<ExtPortalEntryMapper.PublicEntryRow> pageParam = new Page<>(current, size);
        IPage<ExtPortalEntryMapper.PublicEntryRow> page = entryMapper.selectPublishedLocalizedPage(
                pageParam,
                tenantId,
                localeCode,
                entryTypes,
                null,
                null,
                pattern
        );
        if (page == null || CollectionUtils.isEmpty(page.getRecords())) {
            return PageResult.empty(current, size);
        }

        // 批量加载命中条目的分类名称（零 N+1 查询）
        Set<Long> categoryIds = page.getRecords().stream()
                .map(ExtPortalEntryMapper.PublicEntryRow::getCategoryId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Long, String> categoryNameMap = loadCategoryNames(tenantId, categoryIds, localeCode, defaultLocale);

        List<PortalSearchHitVO> records = page.getRecords().stream()
                .map(row -> PortalSearchHitVO.builder()
                        .id(row.getId())
                        .entryType(row.getEntryType())
                        .categoryId(row.getCategoryId())
                        .categoryName(row.getCategoryId() != null ? categoryNameMap.get(row.getCategoryId()) : null)
                        .slug(row.getSlug())
                        .localeCode(row.getLocaleCode())
                        .title(row.getTitle())
                        .snippet(buildSnippet(row.getSummary(), row.getContentMd(), keyword))
                        .coverUrl(mediaUrlResolver.resolvePublicImageUrl(row.getCoverKey()))
                        .publishTime(row.getPublishTime())
                        .build())
                .toList();

        return PageResult.of(records, page.getTotal(), page.getCurrent(), page.getSize(), page.getPages());
    }

    private Map<Long, String> loadCategoryNames(
            Long tenantId,
            Set<Long> categoryIds,
            String targetLocale,
            String defaultLocale
    ) {
        if (CollectionUtils.isEmpty(categoryIds)) {
            return Map.of();
        }
        List<ExtPortalCategory> categories = categoryMapper.selectList(
                Wrappers.<ExtPortalCategory>lambdaQuery()
                        .eq(ExtPortalCategory::getTenantId, tenantId)
                        .in(ExtPortalCategory::getId, categoryIds)
        );
        Map<Long, String> result = new HashMap<>();
        for (ExtPortalCategory category : categories) {
            Map<String, String> nameMap = PortalJsonHelper.parseI18nMap(objectMapper, category.getNameI18nJson());
            result.put(category.getId(), PortalJsonHelper.resolveI18nText(nameMap, targetLocale, defaultLocale));
        }
        return result;
    }

    private static String buildSnippet(String summary, String contentMd, String keyword) {
        String source = StringUtils.hasText(summary) ? summary.trim() : stripMarkdownNoise(contentMd);
        if (!StringUtils.hasText(source)) {
            return "";
        }
        String lowerSource = source.toLowerCase(Locale.ROOT);
        String lowerKey = keyword.trim().toLowerCase(Locale.ROOT);
        int idx = lowerSource.indexOf(lowerKey);
        if (idx < 0 && StringUtils.hasText(contentMd)) {
            String plainContent = stripMarkdownNoise(contentMd);
            int contentIdx = plainContent.toLowerCase(Locale.ROOT).indexOf(lowerKey);
            if (contentIdx >= 0) {
                source = plainContent;
                idx = contentIdx;
            }
        }
        if (source.length() <= SNIPPET_MAX_LEN) {
            return source;
        }
        if (idx <= 40) {
            return source.substring(0, SNIPPET_MAX_LEN) + "...";
        }
        int start = Math.max(0, idx - 40);
        int end = Math.min(source.length(), start + SNIPPET_MAX_LEN);
        return (start > 0 ? "..." : "") + source.substring(start, end) + (end < source.length() ? "..." : "");
    }

    private static String stripMarkdownNoise(String rawMd) {
        if (!StringUtils.hasText(rawMd)) {
            return "";
        }
        return rawMd
                .replaceAll("```[\\s\\S]*?```", " ")
                .replaceAll("[#>*_`\\[\\]]+", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }
}
