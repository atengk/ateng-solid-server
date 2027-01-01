package io.github.atengk.solid.ext.portal.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.solid.ext.portal.cache.PortalAntiSpamStore;
import io.github.atengk.solid.ext.portal.cache.PortalCounterService;
import io.github.atengk.solid.ext.portal.entity.ExtPortalCategory;
import io.github.atengk.solid.ext.portal.entity.ExtPortalDownload;
import io.github.atengk.solid.ext.portal.enums.ExtPortalResultCode;
import io.github.atengk.solid.ext.portal.enums.PortalCategoryTypeEnum;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalCategoryMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalDownloadMapper;
import io.github.atengk.solid.ext.portal.support.PortalJsonHelper;
import io.github.atengk.solid.ext.portal.support.PortalMediaUrlResolver;
import io.github.atengk.solid.ext.portal.support.PortalRequestContext;
import io.github.atengk.solid.ext.portal.support.PortalSiteResolver;
import io.github.atengk.solid.ext.portal.vo.PortalDownloadUrlVO;
import io.github.atengk.solid.ext.portal.vo.PortalDownloadVO;
import lombok.RequiredArgsConstructor;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 门户公开资料下载只读与签发下载地址服务（严禁调用 {@link TenantContextHolder#getTenantId()}，全部经 {@link PortalSiteResolver} 双实时门控后在 {@code runWithTenant} 内执行）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@RequiredArgsConstructor
public class PortalPublicDownloadService {

    private static final int MAX_PUBLIC_PAGE_SIZE = 50;

    private final PortalSiteResolver siteResolver;
    private final ExtPortalDownloadMapper downloadMapper;
    private final ExtPortalCategoryMapper categoryMapper;
    private final PortalMediaUrlResolver mediaUrlResolver;
    private final PortalAntiSpamStore antiSpamStore;
    private final PortalCounterService counterService;
    private final ObjectMapper objectMapper;

    /**
     * 分页查询当前站点已上线公开资料列表并生成强 {@code ETag}。
     *
     * @param context      请求上下文
     * @param categoryId   可选分类主键
     * @param categoryCode 可选分类编码
     * @param keyword      可选模糊关键词
     * @param current      当前页码
     * @param size         每页条数（上限 50）
     * @return 分页资料列表与强 {@code ETag}
     */
    public PortalPublicContentService.PublicCachedResult<PageResult<PortalDownloadVO>> pagePublicDownloads(
            PortalRequestContext context,
            Long categoryId,
            String categoryCode,
            String keyword,
            long current,
            long size
    ) {
        PortalSiteResolver.ResolvedPortalSite resolved = siteResolver.resolveForPublic(context, false);
        long safeCurrent = Math.max(1L, current);
        long safeSize = Math.min(MAX_PUBLIC_PAGE_SIZE, Math.max(1L, size));
        String trimmedKeyword = StringUtils.hasText(keyword) ? keyword.trim() : null;

        return TenantContextHolder.runWithTenant(String.valueOf(resolved.tenantId()), () -> {
            Long tenantId = resolved.tenantId();
            Long effectiveCatId = resolveCategoryFilter(tenantId, categoryId, categoryCode);
            if (effectiveCatId != null && effectiveCatId < 0L) {
                PageResult<PortalDownloadVO> empty = PageResult.empty(safeCurrent, safeSize);
                String seed = tenantId + ":" + resolved.resolvedLocale() + ":" + siteVersionOf(resolved) + ":dl:empty";
                return new PortalPublicContentService.PublicCachedResult<>(empty, PortalJsonHelper.computeStrongEtag(objectMapper, seed, empty), false);
            }

            LambdaQueryWrapper<ExtPortalDownload> wrapper = Wrappers.<ExtPortalDownload>lambdaQuery()
                    .eq(ExtPortalDownload::getTenantId, tenantId)
                    .eq(ExtPortalDownload::getStatus, 1)
                    .eq(effectiveCatId != null, ExtPortalDownload::getCategoryId, effectiveCatId)
                    .and(trimmedKeyword != null, w -> w
                            .like(ExtPortalDownload::getTitleI18nJson, trimmedKeyword)
                            .or()
                            .like(ExtPortalDownload::getSummaryI18nJson, trimmedKeyword)
                            .or()
                            .like(ExtPortalDownload::getFileName, trimmedKeyword))
                    .orderByAsc(ExtPortalDownload::getSort)
                    .orderByDesc(ExtPortalDownload::getUpdateTime)
                    .orderByDesc(ExtPortalDownload::getId);

            Page<ExtPortalDownload> page = downloadMapper.selectPage(new Page<>(safeCurrent, safeSize), wrapper);
            PageResult<PortalDownloadVO> pageResult;
            if (page == null || CollectionUtils.isEmpty(page.getRecords())) {
                pageResult = PageResult.empty(safeCurrent, safeSize);
            } else {
                Map<Long, CategoryMeta> categoryMetaMap = loadCategoryMeta(
                        tenantId,
                        page.getRecords(),
                        resolved.resolvedLocale(),
                        resolved.defaultLocale()
                );
                List<PortalDownloadVO> vos = page.getRecords().stream()
                        .map(row -> toPublicVO(
                                row,
                                row.getCategoryId() != null ? categoryMetaMap.get(row.getCategoryId()) : null,
                                resolved.resolvedLocale(),
                                resolved.defaultLocale()
                        ))
                        .toList();
                pageResult = PageResult.of(vos, page.getTotal(), page.getCurrent(), page.getSize(), page.getPages());
            }

            String seed = tenantId + ":" + resolved.resolvedLocale() + ":" + siteVersionOf(resolved)
                    + ":downloads:" + effectiveCatId + ":" + trimmedKeyword + ":" + safeCurrent + ":" + safeSize;
            String etag = PortalJsonHelper.computeStrongEtag(objectMapper, seed, pageResult);
            return new PortalPublicContentService.PublicCachedResult<>(pageResult, etag, false);
        });
    }

    /**
     * 获取单条已上线公开资料的下载链接 JSON（优先公开基址直链，否则降级 30 分钟 {@code attachment} 预签名），
     * 叠加 60 秒单 IP 同资源去重窗口并异步累加下载计数（绝不返回 HTTP 302）。
     *
     * @param context    请求上下文
     * @param downloadId 公开资料主键
     * @return 统一 JSON 下载载荷
     */
    public PortalDownloadUrlVO resolveDownloadUrl(PortalRequestContext context, Long downloadId) {
        PortalSiteResolver.ResolvedPortalSite resolved = siteResolver.resolveForPublic(context, false);
        return TenantContextHolder.runWithTenant(String.valueOf(resolved.tenantId()), () -> {
            Long tenantId = resolved.tenantId();
            ExtPortalDownload entity = downloadMapper.selectOne(
                    Wrappers.<ExtPortalDownload>lambdaQuery()
                            .eq(ExtPortalDownload::getTenantId, tenantId)
                            .eq(ExtPortalDownload::getId, downloadId)
                            .eq(ExtPortalDownload::getStatus, 1)
                            .last("LIMIT 1")
            );
            if (entity == null) {
                throw new BusinessException(ExtPortalResultCode.PORTAL_DOWNLOAD_NOT_FOUND);
            }

            PortalMediaUrlResolver.ResolvedDownloadUrl resolvedUrl = mediaUrlResolver.resolvePublicDownloadUrl(entity.getFileKey());
            String clientIp = context != null ? context.clientIp() : null;
            boolean counted = antiSpamStore.tryMarkDownloadCountWindow(tenantId, entity.getId(), clientIp);
            long baseCount = entity.getDownloadCount() != null ? entity.getDownloadCount() : 0L;
            if (counted) {
                counterService.recordDownloadCount(tenantId, entity.getId());
                baseCount += 1L;
            }

            return PortalDownloadUrlVO.builder()
                    .id(entity.getId())
                    .url(resolvedUrl.url())
                    .fileName(entity.getFileName())
                    .fileExt(entity.getFileExt())
                    .fileSize(entity.getFileSize())
                    .downloadCount(baseCount)
                    .presigned(resolvedUrl.presigned())
                    .expiresInSeconds(resolvedUrl.expiresInSeconds())
                    .build();
        });
    }

    private Long resolveCategoryFilter(Long tenantId, Long categoryId, String categoryCode) {
        if (categoryId != null && categoryId > 0L) {
            return categoryId;
        }
        if (!StringUtils.hasText(categoryCode)) {
            return null;
        }
        ExtPortalCategory cat = categoryMapper.selectOne(
                Wrappers.<ExtPortalCategory>lambdaQuery()
                        .eq(ExtPortalCategory::getTenantId, tenantId)
                        .eq(ExtPortalCategory::getEntryType, PortalCategoryTypeEnum.DOWNLOAD.getCode())
                        .eq(ExtPortalCategory::getCode, categoryCode.trim().toLowerCase(Locale.ROOT))
                        .eq(ExtPortalCategory::getStatus, 1)
                        .last("LIMIT 1")
        );
        return cat != null ? cat.getId() : -1L;
    }

    private Map<Long, CategoryMeta> loadCategoryMeta(
            Long tenantId,
            List<ExtPortalDownload> rows,
            String targetLocale,
            String defaultLocale
    ) {
        Set<Long> ids = rows.stream()
                .map(ExtPortalDownload::getCategoryId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return Collections.emptyMap();
        }
        List<ExtPortalCategory> categories = categoryMapper.selectList(
                Wrappers.<ExtPortalCategory>lambdaQuery()
                        .eq(ExtPortalCategory::getTenantId, tenantId)
                        .in(ExtPortalCategory::getId, ids)
        );
        Map<Long, CategoryMeta> map = new HashMap<>();
        for (ExtPortalCategory cat : categories) {
            Map<String, String> nameMap = PortalJsonHelper.parseI18nMap(objectMapper, cat.getNameI18nJson());
            map.put(cat.getId(), new CategoryMeta(
                    cat.getCode(),
                    PortalJsonHelper.resolveI18nText(nameMap, targetLocale, defaultLocale)
            ));
        }
        return map;
    }

    private PortalDownloadVO toPublicVO(
            ExtPortalDownload entity,
            CategoryMeta catMeta,
            String targetLocale,
            String defaultLocale
    ) {
        Map<String, String> titleMap = PortalJsonHelper.parseI18nMap(objectMapper, entity.getTitleI18nJson());
        Map<String, String> summaryMap = PortalJsonHelper.parseI18nMap(objectMapper, entity.getSummaryI18nJson());
        return PortalDownloadVO.builder()
                .id(entity.getId())
                .categoryId(entity.getCategoryId())
                .categoryCode(catMeta != null ? catMeta.code() : null)
                .categoryName(catMeta != null ? catMeta.name() : null)
                .title(PortalJsonHelper.resolveI18nText(titleMap, targetLocale, defaultLocale))
                .summary(PortalJsonHelper.resolveI18nText(summaryMap, targetLocale, defaultLocale))
                .coverUrl(mediaUrlResolver.resolvePublicImageUrl(entity.getCoverKey()))
                .fileName(entity.getFileName())
                .fileExt(entity.getFileExt())
                .fileSize(entity.getFileSize())
                .versionLabel(entity.getVersionLabel())
                .sort(entity.getSort())
                .downloadCount(entity.getDownloadCount() != null ? entity.getDownloadCount() : 0L)
                .updateTime(entity.getUpdateTime())
                .build();
    }

    private static long siteVersionOf(PortalSiteResolver.ResolvedPortalSite resolved) {
        return resolved.site() != null && resolved.site().getSiteVersion() != null
                ? resolved.site().getSiteVersion()
                : 1L;
    }

    private record CategoryMeta(String code, String name) {
    }
}
