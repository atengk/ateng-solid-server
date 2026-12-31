package io.github.atengk.solid.ext.portal.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.solid.ext.portal.cache.PortalCounterService;
import io.github.atengk.solid.ext.portal.cache.PortalPreviewTokenService;
import io.github.atengk.solid.ext.portal.entity.ExtPortalCategory;
import io.github.atengk.solid.ext.portal.entity.ExtPortalDownload;
import io.github.atengk.solid.ext.portal.entity.ExtPortalEntry;
import io.github.atengk.solid.ext.portal.entity.ExtPortalEntryI18n;
import io.github.atengk.solid.ext.portal.entity.ExtPortalPageBlock;
import io.github.atengk.solid.ext.portal.entity.ExtPortalPageBlockI18n;
import io.github.atengk.solid.ext.portal.entity.ExtPortalSite;
import io.github.atengk.solid.ext.portal.enums.ExtPortalResultCode;
import io.github.atengk.solid.ext.portal.enums.PortalBlockStatusEnum;
import io.github.atengk.solid.ext.portal.enums.PortalBlockTypeEnum;
import io.github.atengk.solid.ext.portal.enums.PortalEntryStatusEnum;
import io.github.atengk.solid.ext.portal.enums.PortalEntryTypeEnum;
import io.github.atengk.solid.ext.portal.enums.PortalPreviewTargetTypeEnum;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalCategoryMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalDownloadMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalEntryI18nMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalEntryMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalPageBlockI18nMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalPageBlockMapper;
import io.github.atengk.solid.ext.portal.search.PortalSearchEngine;
import io.github.atengk.solid.ext.portal.support.PortalBlockSchemaValidator;
import io.github.atengk.solid.ext.portal.support.PortalJsonHelper;
import io.github.atengk.solid.ext.portal.support.PortalMediaUrlResolver;
import io.github.atengk.solid.ext.portal.support.PortalRequestContext;
import io.github.atengk.solid.ext.portal.support.PortalSiteResolver;
import io.github.atengk.solid.ext.portal.vo.PortalDocTreeNodeVO;
import io.github.atengk.solid.ext.portal.vo.PortalEntryBriefVO;
import io.github.atengk.solid.ext.portal.vo.PortalEntryCardVO;
import io.github.atengk.solid.ext.portal.vo.PortalEntryDetailVO;
import io.github.atengk.solid.ext.portal.vo.PortalHomeBlockVO;
import io.github.atengk.solid.ext.portal.vo.PortalHomeVO;
import io.github.atengk.solid.ext.portal.vo.PortalRelatedDownloadVO;
import io.github.atengk.solid.ext.portal.vo.PortalSearchHitVO;
import io.github.atengk.solid.ext.portal.vo.PortalSitemapDataVO;
import lombok.RequiredArgsConstructor;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 门户 7 个公开内容只读聚合服务（严禁直接调用 {@link TenantContextHolder#getTenantId()}，全部经 {@link PortalSiteResolver} 双实时门控后在 {@code runWithTenant} 内执行）。
 * <p>
 * 覆盖 {@code /portal/home}、{@code /portal/pages/{slug}}、{@code /portal/entries}、{@code /portal/entries/{entryType}/{slug}}、
 * {@code /portal/docs/tree}、{@code /portal/search} 与 {@code /portal/sitemap-data}：
 * 1. 首页橱窗单次内嵌精选卡片、详情页单次内嵌关联产品/案例/下载及上下篇，彻底消除 SSR 瀑布流；
 * 2. 严格区分多语回退语义：首页区块缺译优雅回退默认语种；次语种列表/文档树/搜索严格过滤缺译条目，直访缺译详情返回 {@code 404 (131010)}；
 * 3. {@code ptk_} 预览令牌可绕过站点维护态与未发布态、强制输出禁止缓存且绝不增加阅读计数；
 * 4. Sitemap 严守零反射入站 Host，仅输出站点权威 {@code primaryDomain}。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-31
 */
@RequiredArgsConstructor
public class PortalPublicContentService {

    private static final int DEFAULT_SHOWCASE_LIMIT = 6;
    private static final int MAX_PUBLIC_PAGE_SIZE = 50;
    private static final int MAX_SEARCH_KEYWORD_LEN = 64;
    private static final List<String> ALL_SEARCHABLE_TYPES = List.of(
            PortalEntryTypeEnum.PRODUCT.getCode(),
            PortalEntryTypeEnum.CASE.getCode(),
            PortalEntryTypeEnum.NEWS.getCode(),
            PortalEntryTypeEnum.NOTICE.getCode(),
            PortalEntryTypeEnum.DOC.getCode()
    );

    private final PortalSiteResolver siteResolver;
    private final PortalPreviewTokenService previewTokenService;
    private final PortalCounterService counterService;
    private final PortalSearchEngine searchEngine;
    private final PortalMediaUrlResolver mediaUrlResolver;
    private final PortalBlockSchemaValidator schemaValidator;
    private final ExtPortalPageBlockMapper blockMapper;
    private final ExtPortalPageBlockI18nMapper blockI18nMapper;
    private final ExtPortalCategoryMapper categoryMapper;
    private final ExtPortalEntryMapper entryMapper;
    private final ExtPortalEntryI18nMapper entryI18nMapper;
    private final ExtPortalDownloadMapper downloadMapper;
    private final ObjectMapper objectMapper;

    /**
     * 获取公开首页编排区块（单次内嵌产品/案例/新闻橱窗卡片；携带有效 {@code HOME} 预览令牌时包含草稿启用区块并绕过维护态）。
     *
     * @param context Web 边界提取的请求上下文
     * @return 首页聚合结果与强 {@code ETag}
     */
    public PublicCachedResult<PortalHomeVO> getHome(PortalRequestContext context) {
        boolean hasToken = context != null && StringUtils.hasText(context.previewToken());
        PortalSiteResolver.ResolvedPortalSite resolved = siteResolver.resolveForPublic(context, hasToken);
        if (hasToken) {
            previewTokenService.validateToken(
                    context.previewToken(),
                    resolved.tenantId(),
                    PortalPreviewTargetTypeEnum.HOME,
                    null
            );
        }
        return TenantContextHolder.runWithTenant(
                String.valueOf(resolved.tenantId()),
                () -> buildHomeResult(resolved, hasToken)
        );
    }

    /**
     * 获取品牌自定义单页详情（等价于 {@code entryType=PAGE}）。
     *
     * @param context 请求上下文
     * @param slug    单页 Slug
     * @return 单页详情与强 {@code ETag}
     */
    public PublicCachedResult<PortalEntryDetailVO> getPageBySlug(PortalRequestContext context, String slug) {
        return getEntryDetail(context, PortalEntryTypeEnum.PAGE.getCode(), slug);
    }

    /**
     * 分页查询公开已发布内容列表（支持逗号组合类型如 {@code NEWS,NOTICE}，严格过滤次语种缺译条目）。
     *
     * @param context      请求上下文
     * @param rawTypes     内容类型或逗号分隔组合类型
     * @param categoryId   可选分类主键
     * @param categoryCode 可选分类编码
     * @param featured     可选是否精选
     * @param keyword      可选模糊关键词
     * @param current      当前页码
     * @param size         每页条数（上限 50）
     * @return 分页内容卡片结果与强 {@code ETag}
     */
    public PublicCachedResult<PageResult<PortalEntryCardVO>> pageEntries(
            PortalRequestContext context,
            String rawTypes,
            Long categoryId,
            String categoryCode,
            Boolean featured,
            String keyword,
            long current,
            long size
    ) {
        PortalSiteResolver.ResolvedPortalSite resolved = siteResolver.resolveForPublic(context, false);
        List<String> entryTypes = parseRequestedEntryTypes(rawTypes, false);
        long safeCurrent = Math.max(1L, current);
        long safeSize = Math.min(MAX_PUBLIC_PAGE_SIZE, Math.max(1L, size));
        Integer featuredFlag = featured == null ? null : (featured ? 1 : 0);
        String keywordEsc = PortalJsonHelper.toEscapedLikePattern(keyword);

        return TenantContextHolder.runWithTenant(String.valueOf(resolved.tenantId()), () -> {
            Long effectiveCategoryId = resolveCategoryFilter(resolved.tenantId(), entryTypes, categoryId, categoryCode);
            if (effectiveCategoryId != null && effectiveCategoryId < 0L) {
                PageResult<PortalEntryCardVO> empty = PageResult.empty(safeCurrent, safeSize);
                String seed = resolved.tenantId() + ":" + resolved.resolvedLocale() + ":" + siteVersionOf(resolved)
                        + ":entries:" + String.join(",", entryTypes) + ":" + categoryCode + ":" + safeCurrent + ":" + safeSize;
                return new PublicCachedResult<>(empty, PortalJsonHelper.computeStrongEtag(objectMapper, seed, empty), false);
            }

            IPage<ExtPortalEntryMapper.PublicEntryRow> page = entryMapper.selectPublishedLocalizedPage(
                    new Page<>(safeCurrent, safeSize),
                    resolved.tenantId(),
                    resolved.resolvedLocale(),
                    entryTypes,
                    effectiveCategoryId,
                    featuredFlag,
                    keywordEsc
            );
            PageResult<PortalEntryCardVO> pageResult = toCardPageResult(
                    resolved.tenantId(),
                    resolved.resolvedLocale(),
                    resolved.defaultLocale(),
                    page,
                    safeCurrent,
                    safeSize
            );
            String seed = resolved.tenantId() + ":" + resolved.resolvedLocale() + ":" + siteVersionOf(resolved)
                    + ":entries:" + String.join(",", entryTypes) + ":" + effectiveCategoryId
                    + ":" + featuredFlag + ":" + keyword + ":" + safeCurrent + ":" + safeSize;
            String etag = PortalJsonHelper.computeStrongEtag(objectMapper, seed, pageResult);
            return new PublicCachedResult<>(pageResult, etag, false);
        });
    }

    /**
     * 获取公开内容条目详情（单次内嵌关联产品/案例/下载及上下篇；正常态触发异步阅读数 +1；预览态绕过维护态与未发布态且不计阅读数）。
     *
     * @param context      请求上下文
     * @param rawEntryType 内容类型编码
     * @param slug         语义化 Slug
     * @return 内容详情与强 {@code ETag}
     */
    public PublicCachedResult<PortalEntryDetailVO> getEntryDetail(
            PortalRequestContext context,
            String rawEntryType,
            String slug
    ) {
        PortalEntryTypeEnum entryType = PortalEntryTypeEnum.fromCode(rawEntryType);
        if (entryType == null || !StringUtils.hasText(slug)) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_ENTRY_NOT_FOUND);
        }
        String normalizedSlug = slug.trim().toLowerCase(Locale.ROOT);
        boolean hasToken = context != null && StringUtils.hasText(context.previewToken());
        PortalSiteResolver.ResolvedPortalSite resolved = siteResolver.resolveForPublic(context, hasToken);

        return TenantContextHolder.runWithTenant(
                String.valueOf(resolved.tenantId()),
                () -> buildEntryDetailResult(resolved, entryType, normalizedSlug, hasToken ? context.previewToken() : null)
        );
    }

    /**
     * 获取公开帮助文档多级目录树（仅返回启用目录与已发布且含目标语种译文的文档节点，次语种缺译严格过滤）。
     *
     * @param context 请求上下文
     * @return 文档目录树与强 {@code ETag}
     */
    public PublicCachedResult<List<PortalDocTreeNodeVO>> getPublicDocTree(PortalRequestContext context) {
        PortalSiteResolver.ResolvedPortalSite resolved = siteResolver.resolveForPublic(context, false);
        return TenantContextHolder.runWithTenant(
                String.valueOf(resolved.tenantId()),
                () -> buildPublicDocTreeResult(resolved)
        );
    }

    /**
     * 公开 5 类全站聚合检索（跨 {@code PRODUCT}/{@code CASE}/{@code NEWS}/{@code NOTICE}/{@code DOC}，严滤次语种缺译条目，响应强制禁缓存）。
     *
     * @param context      请求上下文
     * @param keyword      搜索关键词（1~64 字符）
     * @param rawEntryType 可选限定类型或逗号组合类型
     * @param current      当前页码
     * @param size         每页条数（上限 50）
     * @return 分页命中结果
     */
    public PageResult<PortalSearchHitVO> search(
            PortalRequestContext context,
            String keyword,
            String rawEntryType,
            long current,
            long size
    ) {
        PortalSiteResolver.ResolvedPortalSite resolved = siteResolver.resolveForPublic(context, false);
        long safeCurrent = Math.max(1L, current);
        long safeSize = Math.min(MAX_PUBLIC_PAGE_SIZE, Math.max(1L, size));
        if (!StringUtils.hasText(keyword)) {
            return PageResult.empty(safeCurrent, safeSize);
        }
        String trimmedKeyword = keyword.trim();
        if (trimmedKeyword.length() > MAX_SEARCH_KEYWORD_LEN) {
            trimmedKeyword = trimmedKeyword.substring(0, MAX_SEARCH_KEYWORD_LEN);
        }
        List<String> targetTypes = StringUtils.hasText(rawEntryType)
                ? parseRequestedEntryTypes(rawEntryType, true)
                : ALL_SEARCHABLE_TYPES;

        final String finalKeyword = trimmedKeyword;
        return TenantContextHolder.runWithTenant(
                String.valueOf(resolved.tenantId()),
                () -> searchEngine.search(
                        resolved.tenantId(),
                        resolved.resolvedLocale(),
                        resolved.defaultLocale(),
                        finalKeyword,
                        targetTypes,
                        safeCurrent,
                        safeSize
                )
        );
    }

    /**
     * 获取公开 Sitemap 元数据（零反射入站 Host，仅基于站点权威 {@code primaryDomain} 输出所有已发布条目与可用语种）。
     *
     * @param context 请求上下文
     * @return Sitemap 数据与强 {@code ETag}
     */
    public PublicCachedResult<PortalSitemapDataVO> getSitemapData(PortalRequestContext context) {
        PortalSiteResolver.ResolvedPortalSite resolved = siteResolver.resolveForPublic(context, false);
        return TenantContextHolder.runWithTenant(
                String.valueOf(resolved.tenantId()),
                () -> buildSitemapResult(resolved)
        );
    }

    // ------------------------------------------------------------------------
    // 首页区块编排与橱窗内嵌装配
    // ------------------------------------------------------------------------

    private PublicCachedResult<PortalHomeVO> buildHomeResult(
            PortalSiteResolver.ResolvedPortalSite resolved,
            boolean previewMode
    ) {
        ExtPortalSite site = resolved.site();
        Long tenantId = resolved.tenantId();
        String targetLocale = resolved.resolvedLocale();
        String defaultLocale = resolved.defaultLocale();

        // 正常态仅返回 PUBLISHED && enabled=1；HOME 预览态额外包含 DRAFT && enabled=1
        List<ExtPortalPageBlock> blocks = blockMapper.selectList(
                Wrappers.<ExtPortalPageBlock>lambdaQuery()
                        .eq(ExtPortalPageBlock::getTenantId, tenantId)
                        .eq(ExtPortalPageBlock::getSiteId, site.getId())
                        .eq(ExtPortalPageBlock::getPageKey, "HOME")
                        .eq(ExtPortalPageBlock::getEnabled, 1)
                        .eq(!previewMode, ExtPortalPageBlock::getStatus, PortalBlockStatusEnum.PUBLISHED.getCode())
                        .orderByAsc(ExtPortalPageBlock::getSort)
                        .orderByAsc(ExtPortalPageBlock::getId)
        );

        Map<Long, List<ExtPortalPageBlockI18n>> i18nByBlock = blocks.isEmpty()
                ? Map.of()
                : blockI18nMapper.selectList(Wrappers.<ExtPortalPageBlockI18n>lambdaQuery()
                        .eq(ExtPortalPageBlockI18n::getTenantId, tenantId)
                        .in(ExtPortalPageBlockI18n::getBlockId, blocks.stream().map(ExtPortalPageBlock::getId).toList()))
                .stream()
                .collect(Collectors.groupingBy(ExtPortalPageBlockI18n::getBlockId));

        List<PortalHomeBlockVO> blockVos = new ArrayList<>(blocks.size());
        for (ExtPortalPageBlock block : blocks) {
            List<ExtPortalPageBlockI18n> rows = i18nByBlock.getOrDefault(block.getId(), Collections.emptyList());
            // 区块缺译优雅回退站点默认语种，保障首页结构完整
            ExtPortalPageBlockI18n chosenI18n = pickBlockI18n(rows, targetLocale, defaultLocale);
            Map<String, Object> rawConfig = PortalJsonHelper.parseObjectMap(objectMapper, block.getConfigJson());
            Map<String, Object> rawContent = chosenI18n != null
                    ? PortalJsonHelper.parseObjectMap(objectMapper, chosenI18n.getContentJson())
                    : new LinkedHashMap<>();

            List<PortalEntryCardVO> embeddedItems = Collections.emptyList();
            PortalBlockTypeEnum blockType = PortalBlockTypeEnum.fromCode(block.getBlockType());
            if (blockType != null && blockType.isShowcaseBlock()) {
                embeddedItems = loadShowcaseEmbeddedItems(tenantId, targetLocale, defaultLocale, blockType, rawConfig);
            }

            blockVos.add(PortalHomeBlockVO.builder()
                    .id(block.getId())
                    .blockType(block.getBlockType())
                    .blockCode(block.getBlockCode())
                    .status(block.getStatus())
                    .sort(block.getSort())
                    .localeCode(chosenI18n != null ? chosenI18n.getLocaleCode() : targetLocale)
                    .title(chosenI18n != null ? chosenI18n.getTitle() : null)
                    .subtitle(chosenI18n != null ? chosenI18n.getSubtitle() : null)
                    .config(schemaValidator.enrichMediaUrlsForPublic(rawConfig))
                    .content(schemaValidator.enrichMediaUrlsForPublic(rawContent))
                    .embeddedItems(embeddedItems)
                    .build());
        }

        PortalHomeVO homeVO = PortalHomeVO.builder()
                .siteId(site.getId())
                .siteCode(site.getSiteCode())
                .currentLocale(targetLocale)
                .siteVersion(siteVersionOf(resolved))
                .previewMode(previewMode)
                .blocks(blockVos)
                .build();

        if (previewMode) {
            return new PublicCachedResult<>(homeVO, null, true);
        }
        String seed = tenantId + ":" + targetLocale + ":" + homeVO.getSiteVersion() + ":home";
        return new PublicCachedResult<>(homeVO, PortalJsonHelper.computeStrongEtag(objectMapper, seed, homeVO), false);
    }

    private List<PortalEntryCardVO> loadShowcaseEmbeddedItems(
            Long tenantId,
            String targetLocale,
            String defaultLocale,
            PortalBlockTypeEnum blockType,
            Map<String, Object> config
    ) {
        List<String> targetTypes = switch (blockType) {
            case PRODUCTS_SHOWCASE -> List.of(PortalEntryTypeEnum.PRODUCT.getCode());
            case CASES_SHOWCASE -> List.of(PortalEntryTypeEnum.CASE.getCode());
            case NEWS_SHOWCASE -> List.of(PortalEntryTypeEnum.NEWS.getCode(), PortalEntryTypeEnum.NOTICE.getCode());
            default -> Collections.emptyList();
        };
        if (targetTypes.isEmpty()) {
            return Collections.emptyList();
        }
        int limit = extractLimit(config.get("limit"), DEFAULT_SHOWCASE_LIMIT);
        List<Long> manualIds = extractLongList(config.get("itemIds"));
        if (!manualIds.isEmpty()) {
            return loadPublishedEntryCardsByIds(tenantId, targetLocale, defaultLocale, manualIds, targetTypes, limit);
        }

        // 默认优先精选，若精选不足则回退至同类型最新已发布且有目标语种译文的条目
        Boolean featuredOnly = Boolean.TRUE.equals(config.get("featuredOnly")) ? Boolean.TRUE : null;
        IPage<ExtPortalEntryMapper.PublicEntryRow> page = entryMapper.selectPublishedLocalizedPage(
                new Page<>(1L, limit),
                tenantId,
                targetLocale,
                targetTypes,
                null,
                featuredOnly != null ? 1 : null,
                null
        );
        return toCardList(tenantId, targetLocale, defaultLocale, page != null ? page.getRecords() : Collections.emptyList());
    }

    // ------------------------------------------------------------------------
    // 内容详情、关联推荐与上下篇装配
    // ------------------------------------------------------------------------

    private PublicCachedResult<PortalEntryDetailVO> buildEntryDetailResult(
            PortalSiteResolver.ResolvedPortalSite resolved,
            PortalEntryTypeEnum entryType,
            String slug,
            String previewToken
    ) {
        Long tenantId = resolved.tenantId();
        String targetLocale = resolved.resolvedLocale();
        String defaultLocale = resolved.defaultLocale();
        boolean previewMode = StringUtils.hasText(previewToken);

        ExtPortalEntry entry = entryMapper.selectOne(
                Wrappers.<ExtPortalEntry>lambdaQuery()
                        .eq(ExtPortalEntry::getTenantId, tenantId)
                        .eq(ExtPortalEntry::getEntryType, entryType.getCode())
                        .eq(ExtPortalEntry::getSlug, slug)
                        .last("LIMIT 1")
        );

        if (previewMode) {
            if (entry == null) {
                // 条目不存在时也先校验令牌，防止通过 404/403 差异探测其他租户或非法令牌
                previewTokenService.validateToken(previewToken, tenantId, PortalPreviewTargetTypeEnum.ENTRY, -1L);
                throw new BusinessException(ExtPortalResultCode.PORTAL_ENTRY_NOT_FOUND);
            }
            previewTokenService.validateToken(previewToken, tenantId, PortalPreviewTargetTypeEnum.ENTRY, entry.getId());
        } else {
            if (entry == null || !PortalEntryStatusEnum.PUBLISHED.getCode().equals(entry.getStatus())) {
                throw new BusinessException(ExtPortalResultCode.PORTAL_ENTRY_NOT_FOUND);
            }
        }

        // 次语种缺译严格返回 404 (131010)，严禁混入默认语种正文造成 SEO 重复惩罚
        ExtPortalEntryI18n i18n = entryI18nMapper.selectOne(
                Wrappers.<ExtPortalEntryI18n>lambdaQuery()
                        .eq(ExtPortalEntryI18n::getTenantId, tenantId)
                        .eq(ExtPortalEntryI18n::getEntryId, entry.getId())
                        .eq(ExtPortalEntryI18n::getLocaleCode, targetLocale)
                        .last("LIMIT 1")
        );
        if (i18n == null) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_ENTRY_NOT_FOUND);
        }

        Map<String, Object> extra = PortalJsonHelper.parseObjectMap(objectMapper, entry.getExtraJson());
        Map<String, Object> extraI18n = PortalJsonHelper.parseObjectMap(objectMapper, i18n.getExtraI18nJson());

        // 单次批量内嵌关联产品、关联案例、关联下载与同域上下篇（零瀑布流）
        List<Long> relatedProductIds = extractLongList(extra.get("relatedProductIds"));
        List<Long> relatedCaseIds = extractLongList(extra.get("relatedCaseIds"));
        List<Long> relatedDownloadIds = extractLongList(extra.get("relatedDownloadIds"));

        List<PortalEntryCardVO> relatedProducts = loadPublishedEntryCardsByIds(
                tenantId, targetLocale, defaultLocale, relatedProductIds, List.of(PortalEntryTypeEnum.PRODUCT.getCode()), 12
        );
        List<PortalEntryCardVO> relatedCases = loadPublishedEntryCardsByIds(
                tenantId, targetLocale, defaultLocale, relatedCaseIds, List.of(PortalEntryTypeEnum.CASE.getCode()), 12
        );
        List<PortalRelatedDownloadVO> relatedDownloads = loadRelatedDownloads(
                tenantId, targetLocale, defaultLocale, relatedDownloadIds
        );

        PrevNextPair neighbors = loadPrevNextNeighbors(tenantId, targetLocale, entry);
        CategoryMeta catMeta = loadSingleCategoryMeta(tenantId, entry.getCategoryId(), targetLocale, defaultLocale);

        // 仅正常公开态异步累加阅读数，草稿预览态严禁污染计数
        if (!previewMode) {
            counterService.recordEntryView(tenantId, entry.getId());
        }

        PortalEntryDetailVO detailVO = PortalEntryDetailVO.builder()
                .id(entry.getId())
                .entryType(entry.getEntryType())
                .categoryId(entry.getCategoryId())
                .categoryCode(catMeta != null ? catMeta.code() : null)
                .categoryName(catMeta != null ? catMeta.name() : null)
                .slug(entry.getSlug())
                .localeCode(i18n.getLocaleCode())
                .status(entry.getStatus())
                .title(i18n.getTitle())
                .summary(i18n.getSummary())
                .contentMd(i18n.getContentMd())
                .coverUrl(mediaUrlResolver.resolvePublicImageUrl(entry.getCoverKey()))
                .isPinned(entry.getIsPinned())
                .isFeatured(entry.getIsFeatured())
                .sort(entry.getSort())
                .viewCount(entry.getViewCount() != null ? entry.getViewCount() : 0L)
                .publishTime(entry.getPublishTime())
                .updateTime(entry.getUpdateTime())
                .seoTitle(i18n.getSeoTitle())
                .seoDescription(i18n.getSeoDescription())
                .seoKeywords(i18n.getSeoKeywords())
                .extra(schemaValidator.enrichMediaUrlsForPublic(extra))
                .extraI18n(schemaValidator.enrichMediaUrlsForPublic(extraI18n))
                .relatedProducts(relatedProducts)
                .relatedCases(relatedCases)
                .relatedDownloads(relatedDownloads)
                .prevEntry(neighbors.prev())
                .nextEntry(neighbors.next())
                .previewMode(previewMode)
                .build();

        if (previewMode) {
            return new PublicCachedResult<>(detailVO, null, true);
        }
        String seed = tenantId + ":" + targetLocale + ":" + siteVersionOf(resolved) + ":entry:" + entry.getId();
        return new PublicCachedResult<>(detailVO, PortalJsonHelper.computeStrongEtag(objectMapper, seed, detailVO), false);
    }

    // ------------------------------------------------------------------------
    // 公开帮助文档多级目录树（严格过滤缺译）
    // ------------------------------------------------------------------------

    private PublicCachedResult<List<PortalDocTreeNodeVO>> buildPublicDocTreeResult(
            PortalSiteResolver.ResolvedPortalSite resolved
    ) {
        Long tenantId = resolved.tenantId();
        String targetLocale = resolved.resolvedLocale();
        String defaultLocale = resolved.defaultLocale();

        List<ExtPortalCategory> categories = categoryMapper.selectList(
                Wrappers.<ExtPortalCategory>lambdaQuery()
                        .eq(ExtPortalCategory::getTenantId, tenantId)
                        .eq(ExtPortalCategory::getEntryType, PortalEntryTypeEnum.DOC.getCode())
                        .eq(ExtPortalCategory::getStatus, 1)
                        .orderByAsc(ExtPortalCategory::getSort)
                        .orderByAsc(ExtPortalCategory::getId)
        );
        List<ExtPortalEntry> publishedDocs = entryMapper.selectList(
                Wrappers.<ExtPortalEntry>lambdaQuery()
                        .eq(ExtPortalEntry::getTenantId, tenantId)
                        .eq(ExtPortalEntry::getEntryType, PortalEntryTypeEnum.DOC.getCode())
                        .eq(ExtPortalEntry::getStatus, PortalEntryStatusEnum.PUBLISHED.getCode())
                        .orderByAsc(ExtPortalEntry::getSort)
                        .orderByAsc(ExtPortalEntry::getId)
        );

        // 仅拉取目标语种译文，严格剔除缺译文档节点
        Map<Long, ExtPortalEntryI18n> localizedMap = publishedDocs.isEmpty()
                ? Map.of()
                : entryI18nMapper.selectList(Wrappers.<ExtPortalEntryI18n>lambdaQuery()
                        .eq(ExtPortalEntryI18n::getTenantId, tenantId)
                        .eq(ExtPortalEntryI18n::getLocaleCode, targetLocale)
                        .in(ExtPortalEntryI18n::getEntryId, publishedDocs.stream().map(ExtPortalEntry::getId).toList()))
                .stream()
                .collect(Collectors.toMap(ExtPortalEntryI18n::getEntryId, row -> row, (a, b) -> a));

        Set<Long> enabledCatIds = categories.stream().map(ExtPortalCategory::getId).collect(Collectors.toSet());
        Map<Long, List<PortalDocTreeNodeVO.DocItem>> docsByCategory = new HashMap<>();
        List<PortalDocTreeNodeVO.DocItem> rootDocs = new ArrayList<>();

        for (ExtPortalEntry doc : publishedDocs) {
            ExtPortalEntryI18n i18n = localizedMap.get(doc.getId());
            if (i18n == null) {
                continue;
            }
            PortalDocTreeNodeVO.DocItem item = PortalDocTreeNodeVO.DocItem.builder()
                    .id(doc.getId())
                    .categoryId(doc.getCategoryId())
                    .slug(doc.getSlug())
                    .title(i18n.getTitle())
                    .status(doc.getStatus())
                    .sort(doc.getSort())
                    .availableLocales(List.of(targetLocale))
                    .build();
            if (doc.getCategoryId() != null && enabledCatIds.contains(doc.getCategoryId())) {
                docsByCategory.computeIfAbsent(doc.getCategoryId(), k -> new ArrayList<>()).add(item);
            } else {
                rootDocs.add(item);
            }
        }

        Map<Long, List<ExtPortalCategory>> childrenMap = new HashMap<>();
        List<ExtPortalCategory> roots = new ArrayList<>();
        for (ExtPortalCategory cat : categories) {
            Long parentId = cat.getParentId() != null ? cat.getParentId() : 0L;
            if (parentId == 0L || !enabledCatIds.contains(parentId)) {
                roots.add(cat);
            } else {
                childrenMap.computeIfAbsent(parentId, k -> new ArrayList<>()).add(cat);
            }
        }

        List<PortalDocTreeNodeVO> tree = new ArrayList<>();
        for (ExtPortalCategory root : roots) {
            PortalDocTreeNodeVO node = buildPublicDocTreeNode(root, childrenMap, docsByCategory, targetLocale, defaultLocale, new HashSet<>());
            if (!CollectionUtils.isEmpty(node.getDocs()) || !CollectionUtils.isEmpty(node.getChildren())) {
                tree.add(node);
            }
        }
        if (!rootDocs.isEmpty()) {
            tree.add(PortalDocTreeNodeVO.builder()
                    .categoryId(0L)
                    .parentId(0L)
                    .code("general")
                    .name("zh-CN".equalsIgnoreCase(targetLocale) ? "文档" : "Docs")
                    .sort(Integer.MAX_VALUE)
                    .status(1)
                    .children(Collections.emptyList())
                    .docs(rootDocs)
                    .build());
        }

        String seed = tenantId + ":" + targetLocale + ":" + siteVersionOf(resolved) + ":docs-tree";
        return new PublicCachedResult<>(tree, PortalJsonHelper.computeStrongEtag(objectMapper, seed, tree), false);
    }

    private PortalDocTreeNodeVO buildPublicDocTreeNode(
            ExtPortalCategory category,
            Map<Long, List<ExtPortalCategory>> childrenMap,
            Map<Long, List<PortalDocTreeNodeVO.DocItem>> docsByCategory,
            String targetLocale,
            String defaultLocale,
            Set<Long> visited
    ) {
        Map<String, String> nameI18n = PortalJsonHelper.parseI18nMap(objectMapper, category.getNameI18nJson());
        String name = PortalJsonHelper.resolveI18nText(nameI18n, targetLocale, defaultLocale);
        List<PortalDocTreeNodeVO.DocItem> docs = docsByCategory.getOrDefault(category.getId(), Collections.emptyList());
        if (!visited.add(category.getId())) {
            return PortalDocTreeNodeVO.builder()
                    .categoryId(category.getId())
                    .parentId(category.getParentId())
                    .code(category.getCode())
                    .name(name)
                    .sort(category.getSort())
                    .status(category.getStatus())
                    .children(Collections.emptyList())
                    .docs(docs)
                    .build();
        }
        List<ExtPortalCategory> rawChildren = childrenMap.getOrDefault(category.getId(), Collections.emptyList());
        List<PortalDocTreeNodeVO> childNodes = new ArrayList<>();
        for (ExtPortalCategory child : rawChildren) {
            PortalDocTreeNodeVO childNode = buildPublicDocTreeNode(child, childrenMap, docsByCategory, targetLocale, defaultLocale, visited);
            if (!CollectionUtils.isEmpty(childNode.getDocs()) || !CollectionUtils.isEmpty(childNode.getChildren())) {
                childNodes.add(childNode);
            }
        }
        return PortalDocTreeNodeVO.builder()
                .categoryId(category.getId())
                .parentId(category.getParentId())
                .code(category.getCode())
                .name(name)
                .sort(category.getSort())
                .status(category.getStatus())
                .children(childNodes)
                .docs(docs)
                .build();
    }

    // ------------------------------------------------------------------------
    // Sitemap 元数据（零反射入站 Host）
    // ------------------------------------------------------------------------

    private PublicCachedResult<PortalSitemapDataVO> buildSitemapResult(PortalSiteResolver.ResolvedPortalSite resolved) {
        ExtPortalSite site = resolved.site();
        Long tenantId = resolved.tenantId();
        Set<String> enabledLocaleSet = new LinkedHashSet<>(resolved.enabledLocales());

        List<ExtPortalEntry> publishedEntries = entryMapper.selectList(
                Wrappers.<ExtPortalEntry>lambdaQuery()
                        .eq(ExtPortalEntry::getTenantId, tenantId)
                        .eq(ExtPortalEntry::getStatus, PortalEntryStatusEnum.PUBLISHED.getCode())
                        .orderByAsc(ExtPortalEntry::getEntryType)
                        .orderByAsc(ExtPortalEntry::getId)
        );
        Map<Long, List<String>> localesByEntryId = new HashMap<>();
        if (!publishedEntries.isEmpty()) {
            List<ExtPortalEntryI18n> i18nRows = entryI18nMapper.selectList(
                    Wrappers.<ExtPortalEntryI18n>lambdaQuery()
                            .select(ExtPortalEntryI18n::getEntryId, ExtPortalEntryI18n::getLocaleCode)
                            .eq(ExtPortalEntryI18n::getTenantId, tenantId)
                            .in(ExtPortalEntryI18n::getEntryId, publishedEntries.stream().map(ExtPortalEntry::getId).toList())
            );
            for (ExtPortalEntryI18n row : i18nRows) {
                if (enabledLocaleSet.contains(row.getLocaleCode())) {
                    localesByEntryId.computeIfAbsent(row.getEntryId(), k -> new ArrayList<>()).add(row.getLocaleCode());
                }
            }
        }

        List<PortalSitemapDataVO.SitemapEntryItem> items = new ArrayList<>();
        for (ExtPortalEntry entry : publishedEntries) {
            List<String> availableLocales = localesByEntryId.getOrDefault(entry.getId(), Collections.emptyList());
            if (availableLocales.isEmpty()) {
                continue;
            }
            items.add(PortalSitemapDataVO.SitemapEntryItem.builder()
                    .entryType(entry.getEntryType())
                    .slug(entry.getSlug())
                    .availableLocales(availableLocales)
                    .updateTime(entry.getUpdateTime() != null ? entry.getUpdateTime() : entry.getPublishTime())
                    .build());
        }

        // 严守零反射入站 Host，仅输出站点权威 primaryDomain
        PortalSitemapDataVO vo = PortalSitemapDataVO.builder()
                .primaryDomain(site.getPrimaryDomain())
                .defaultLocale(resolved.defaultLocale())
                .enabledLocales(resolved.enabledLocales())
                .entries(items)
                .build();

        String seed = tenantId + ":" + siteVersionOf(resolved) + ":sitemap";
        return new PublicCachedResult<>(vo, PortalJsonHelper.computeStrongEtag(objectMapper, seed, vo), false);
    }

    // ------------------------------------------------------------------------
    // 内部批量查询与映射辅助方法
    // ------------------------------------------------------------------------

    private List<PortalEntryCardVO> loadPublishedEntryCardsByIds(
            Long tenantId,
            String targetLocale,
            String defaultLocale,
            List<Long> orderedIds,
            List<String> allowedTypes,
            int maxLimit
    ) {
        if (CollectionUtils.isEmpty(orderedIds)) {
            return Collections.emptyList();
        }
        List<Long> limitedIds = orderedIds.stream().distinct().limit(maxLimit).toList();
        List<ExtPortalEntry> entries = entryMapper.selectList(
                Wrappers.<ExtPortalEntry>lambdaQuery()
                        .eq(ExtPortalEntry::getTenantId, tenantId)
                        .eq(ExtPortalEntry::getStatus, PortalEntryStatusEnum.PUBLISHED.getCode())
                        .in(ExtPortalEntry::getId, limitedIds)
                        .in(!CollectionUtils.isEmpty(allowedTypes), ExtPortalEntry::getEntryType, allowedTypes)
        );
        if (entries.isEmpty()) {
            return Collections.emptyList();
        }
        Map<Long, ExtPortalEntry> entryById = entries.stream()
                .collect(Collectors.toMap(ExtPortalEntry::getId, e -> e, (a, b) -> a));
        Map<Long, ExtPortalEntryI18n> i18nByEntryId = entryI18nMapper.selectList(
                Wrappers.<ExtPortalEntryI18n>lambdaQuery()
                        .eq(ExtPortalEntryI18n::getTenantId, tenantId)
                        .eq(ExtPortalEntryI18n::getLocaleCode, targetLocale)
                        .in(ExtPortalEntryI18n::getEntryId, entryById.keySet())
        ).stream().collect(Collectors.toMap(ExtPortalEntryI18n::getEntryId, r -> r, (a, b) -> a));

        Set<Long> categoryIds = entries.stream()
                .map(ExtPortalEntry::getCategoryId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Long, CategoryMeta> categoryMetaMap = loadCategoryMetaMap(tenantId, categoryIds, targetLocale, defaultLocale);

        // 按配置顺序保序输出，且自动过滤缺失目标语种译文的条目
        List<PortalEntryCardVO> cards = new ArrayList<>();
        for (Long id : limitedIds) {
            ExtPortalEntry entry = entryById.get(id);
            ExtPortalEntryI18n i18n = i18nByEntryId.get(id);
            if (entry == null || i18n == null) {
                continue;
            }
            CategoryMeta cat = entry.getCategoryId() != null ? categoryMetaMap.get(entry.getCategoryId()) : null;
            cards.add(PortalEntryCardVO.builder()
                    .id(entry.getId())
                    .entryType(entry.getEntryType())
                    .categoryId(entry.getCategoryId())
                    .categoryCode(cat != null ? cat.code() : null)
                    .categoryName(cat != null ? cat.name() : null)
                    .slug(entry.getSlug())
                    .localeCode(i18n.getLocaleCode())
                    .title(i18n.getTitle())
                    .summary(i18n.getSummary())
                    .coverUrl(mediaUrlResolver.resolvePublicImageUrl(entry.getCoverKey()))
                    .isPinned(entry.getIsPinned())
                    .isFeatured(entry.getIsFeatured())
                    .sort(entry.getSort())
                    .viewCount(entry.getViewCount() != null ? entry.getViewCount() : 0L)
                    .publishTime(entry.getPublishTime())
                    .updateTime(entry.getUpdateTime())
                    .extra(schemaValidator.enrichMediaUrlsForPublic(PortalJsonHelper.parseObjectMap(objectMapper, entry.getExtraJson())))
                    .extraI18n(schemaValidator.enrichMediaUrlsForPublic(PortalJsonHelper.parseObjectMap(objectMapper, i18n.getExtraI18nJson())))
                    .build());
        }
        return cards;
    }

    private List<PortalRelatedDownloadVO> loadRelatedDownloads(
            Long tenantId,
            String targetLocale,
            String defaultLocale,
            List<Long> orderedIds
    ) {
        if (CollectionUtils.isEmpty(orderedIds)) {
            return Collections.emptyList();
        }
        List<Long> limitedIds = orderedIds.stream().distinct().limit(12).toList();
        List<ExtPortalDownload> rows = downloadMapper.selectList(
                Wrappers.<ExtPortalDownload>lambdaQuery()
                        .eq(ExtPortalDownload::getTenantId, tenantId)
                        .eq(ExtPortalDownload::getStatus, 1)
                        .in(ExtPortalDownload::getId, limitedIds)
        );
        if (rows.isEmpty()) {
            return Collections.emptyList();
        }
        Map<Long, ExtPortalDownload> byId = rows.stream()
                .collect(Collectors.toMap(ExtPortalDownload::getId, d -> d, (a, b) -> a));
        List<PortalRelatedDownloadVO> result = new ArrayList<>();
        for (Long id : limitedIds) {
            ExtPortalDownload dl = byId.get(id);
            if (dl == null) {
                continue;
            }
            Map<String, String> titleMap = PortalJsonHelper.parseI18nMap(objectMapper, dl.getTitleI18nJson());
            Map<String, String> summaryMap = PortalJsonHelper.parseI18nMap(objectMapper, dl.getSummaryI18nJson());
            result.add(PortalRelatedDownloadVO.builder()
                    .id(dl.getId())
                    .title(PortalJsonHelper.resolveI18nText(titleMap, targetLocale, defaultLocale))
                    .summary(PortalJsonHelper.resolveI18nText(summaryMap, targetLocale, defaultLocale))
                    .coverUrl(mediaUrlResolver.resolvePublicImageUrl(dl.getCoverKey()))
                    .fileName(dl.getFileName())
                    .fileExt(dl.getFileExt())
                    .fileSize(dl.getFileSize())
                    .versionLabel(dl.getVersionLabel())
                    .downloadCount(dl.getDownloadCount() != null ? dl.getDownloadCount() : 0L)
                    .build());
        }
        return result;
    }

    private PrevNextPair loadPrevNextNeighbors(Long tenantId, String targetLocale, ExtPortalEntry current) {
        if (PortalEntryTypeEnum.PAGE.getCode().equals(current.getEntryType())) {
            return new PrevNextPair(null, null);
        }
        boolean isDoc = PortalEntryTypeEnum.DOC.getCode().equals(current.getEntryType());
        List<ExtPortalEntry> siblings = entryMapper.selectList(
                Wrappers.<ExtPortalEntry>lambdaQuery()
                        .select(ExtPortalEntry::getId, ExtPortalEntry::getEntryType, ExtPortalEntry::getSlug,
                                ExtPortalEntry::getSort, ExtPortalEntry::getPublishTime)
                        .eq(ExtPortalEntry::getTenantId, tenantId)
                        .eq(ExtPortalEntry::getEntryType, current.getEntryType())
                        .eq(ExtPortalEntry::getStatus, PortalEntryStatusEnum.PUBLISHED.getCode())
                        .eq(isDoc && current.getCategoryId() != null, ExtPortalEntry::getCategoryId, current.getCategoryId())
                        .orderByAsc(isDoc, ExtPortalEntry::getSort)
                        .orderByAsc(isDoc, ExtPortalEntry::getId)
                        .orderByDesc(!isDoc, ExtPortalEntry::getIsPinned)
                        .orderByAsc(!isDoc, ExtPortalEntry::getSort)
                        .orderByDesc(!isDoc, ExtPortalEntry::getPublishTime)
                        .orderByDesc(!isDoc, ExtPortalEntry::getId)
        );
        if (siblings.size() <= 1) {
            return new PrevNextPair(null, null);
        }
        Map<Long, String> localizedTitleMap = entryI18nMapper.selectList(
                Wrappers.<ExtPortalEntryI18n>lambdaQuery()
                        .select(ExtPortalEntryI18n::getEntryId, ExtPortalEntryI18n::getTitle)
                        .eq(ExtPortalEntryI18n::getTenantId, tenantId)
                        .eq(ExtPortalEntryI18n::getLocaleCode, targetLocale)
                        .in(ExtPortalEntryI18n::getEntryId, siblings.stream().map(ExtPortalEntry::getId).toList())
        ).stream().collect(Collectors.toMap(ExtPortalEntryI18n::getEntryId, ExtPortalEntryI18n::getTitle, (a, b) -> a));

        List<ExtPortalEntry> localizedSiblings = siblings.stream()
                .filter(s -> localizedTitleMap.containsKey(s.getId()))
                .toList();
        int idx = -1;
        for (int i = 0; i < localizedSiblings.size(); i++) {
            if (Objects.equals(localizedSiblings.get(i).getId(), current.getId())) {
                idx = i;
                break;
            }
        }
        if (idx < 0) {
            return new PrevNextPair(null, null);
        }
        PortalEntryBriefVO prev = idx > 0 ? toBrief(localizedSiblings.get(idx - 1), localizedTitleMap) : null;
        PortalEntryBriefVO next = idx + 1 < localizedSiblings.size() ? toBrief(localizedSiblings.get(idx + 1), localizedTitleMap) : null;
        return new PrevNextPair(prev, next);
    }

    private PageResult<PortalEntryCardVO> toCardPageResult(
            Long tenantId,
            String targetLocale,
            String defaultLocale,
            IPage<ExtPortalEntryMapper.PublicEntryRow> page,
            long current,
            long size
    ) {
        if (page == null || CollectionUtils.isEmpty(page.getRecords())) {
            return PageResult.empty(current, size);
        }
        List<PortalEntryCardVO> cards = toCardList(tenantId, targetLocale, defaultLocale, page.getRecords());
        return PageResult.of(cards, page.getTotal(), page.getCurrent(), page.getSize(), page.getPages());
    }

    private List<PortalEntryCardVO> toCardList(
            Long tenantId,
            String targetLocale,
            String defaultLocale,
            List<ExtPortalEntryMapper.PublicEntryRow> rows
    ) {
        if (CollectionUtils.isEmpty(rows)) {
            return Collections.emptyList();
        }
        Set<Long> categoryIds = rows.stream()
                .map(ExtPortalEntryMapper.PublicEntryRow::getCategoryId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Long, CategoryMeta> categoryMetaMap = loadCategoryMetaMap(tenantId, categoryIds, targetLocale, defaultLocale);

        return rows.stream().map(row -> {
            CategoryMeta cat = row.getCategoryId() != null ? categoryMetaMap.get(row.getCategoryId()) : null;
            return PortalEntryCardVO.builder()
                    .id(row.getId())
                    .entryType(row.getEntryType())
                    .categoryId(row.getCategoryId())
                    .categoryCode(cat != null ? cat.code() : null)
                    .categoryName(cat != null ? cat.name() : null)
                    .slug(row.getSlug())
                    .localeCode(row.getLocaleCode())
                    .title(row.getTitle())
                    .summary(row.getSummary())
                    .coverUrl(mediaUrlResolver.resolvePublicImageUrl(row.getCoverKey()))
                    .isPinned(row.getIsPinned())
                    .isFeatured(row.getIsFeatured())
                    .sort(row.getSort())
                    .viewCount(row.getViewCount() != null ? row.getViewCount() : 0L)
                    .publishTime(row.getPublishTime())
                    .updateTime(row.getUpdateTime())
                    .extra(schemaValidator.enrichMediaUrlsForPublic(PortalJsonHelper.parseObjectMap(objectMapper, row.getExtraJson())))
                    .extraI18n(schemaValidator.enrichMediaUrlsForPublic(PortalJsonHelper.parseObjectMap(objectMapper, row.getExtraI18nJson())))
                    .build();
        }).toList();
    }

    private Long resolveCategoryFilter(Long tenantId, List<String> entryTypes, Long categoryId, String categoryCode) {
        if (categoryId != null && categoryId > 0L) {
            return categoryId;
        }
        if (!StringUtils.hasText(categoryCode)) {
            return null;
        }
        ExtPortalCategory cat = categoryMapper.selectOne(
                Wrappers.<ExtPortalCategory>lambdaQuery()
                        .eq(ExtPortalCategory::getTenantId, tenantId)
                        .eq(ExtPortalCategory::getCode, categoryCode.trim().toLowerCase(Locale.ROOT))
                        .in(ExtPortalCategory::getEntryType, entryTypes)
                        .eq(ExtPortalCategory::getStatus, 1)
                        .last("LIMIT 1")
        );
        return cat != null ? cat.getId() : -1L;
    }

    private CategoryMeta loadSingleCategoryMeta(Long tenantId, Long categoryId, String targetLocale, String defaultLocale) {
        if (categoryId == null) {
            return null;
        }
        return loadCategoryMetaMap(tenantId, Set.of(categoryId), targetLocale, defaultLocale).get(categoryId);
    }

    private Map<Long, CategoryMeta> loadCategoryMetaMap(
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
        Map<Long, CategoryMeta> result = new HashMap<>();
        for (ExtPortalCategory category : categories) {
            Map<String, String> nameMap = PortalJsonHelper.parseI18nMap(objectMapper, category.getNameI18nJson());
            result.put(category.getId(), new CategoryMeta(
                    category.getCode(),
                    PortalJsonHelper.resolveI18nText(nameMap, targetLocale, defaultLocale)
            ));
        }
        return result;
    }

    private static List<String> parseRequestedEntryTypes(String rawTypes, boolean searchableOnly) {
        if (!StringUtils.hasText(rawTypes)) {
            return searchableOnly ? ALL_SEARCHABLE_TYPES : List.of(PortalEntryTypeEnum.NEWS.getCode());
        }
        Set<String> resolved = new LinkedHashSet<>();
        for (String token : rawTypes.split(",")) {
            if (!StringUtils.hasText(token)) {
                continue;
            }
            PortalEntryTypeEnum type = PortalEntryTypeEnum.fromCode(token);
            if (type == null || (searchableOnly && !type.isSearchable())) {
                throw new BusinessException(ExtPortalResultCode.PORTAL_ENTRY_NOT_FOUND, "不支持的内容类型筛选: " + token.trim());
            }
            resolved.add(type.getCode());
        }
        if (resolved.isEmpty()) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_ENTRY_NOT_FOUND, "请提供有效的内容类型筛选参数");
        }
        return new ArrayList<>(resolved);
    }

    private static ExtPortalPageBlockI18n pickBlockI18n(
            List<ExtPortalPageBlockI18n> rows,
            String targetLocale,
            String defaultLocale
    ) {
        if (CollectionUtils.isEmpty(rows)) {
            return null;
        }
        for (ExtPortalPageBlockI18n row : rows) {
            if (targetLocale.equalsIgnoreCase(row.getLocaleCode())) {
                return row;
            }
        }
        for (ExtPortalPageBlockI18n row : rows) {
            if (defaultLocale.equalsIgnoreCase(row.getLocaleCode())) {
                return row;
            }
        }
        return rows.get(0);
    }

    private static PortalEntryBriefVO toBrief(ExtPortalEntry entry, Map<Long, String> titleMap) {
        return PortalEntryBriefVO.builder()
                .id(entry.getId())
                .entryType(entry.getEntryType())
                .slug(entry.getSlug())
                .title(titleMap.getOrDefault(entry.getId(), entry.getSlug()))
                .build();
    }

    private static List<Long> extractLongList(Object raw) {
        if (!(raw instanceof Collection<?> col) || col.isEmpty()) {
            return Collections.emptyList();
        }
        List<Long> ids = new ArrayList<>();
        for (Object item : col) {
            if (item instanceof Number number) {
                long val = number.longValue();
                if (val > 0L) {
                    ids.add(val);
                }
            } else if (item != null) {
                try {
                    long val = Long.parseLong(String.valueOf(item).trim());
                    if (val > 0L) {
                        ids.add(val);
                    }
                } catch (NumberFormatException ignored) {
                    // 忽略非数字残留项
                }
            }
        }
        return ids;
    }

    private static int extractLimit(Object raw, int defaultLimit) {
        if (raw instanceof Number number) {
            return Math.min(24, Math.max(1, number.intValue()));
        }
        if (raw != null) {
            try {
                return Math.min(24, Math.max(1, Integer.parseInt(String.valueOf(raw).trim())));
            } catch (NumberFormatException ignored) {
                return defaultLimit;
            }
        }
        return defaultLimit;
    }

    private static long siteVersionOf(PortalSiteResolver.ResolvedPortalSite resolved) {
        return resolved.site() != null && resolved.site().getSiteVersion() != null
                ? resolved.site().getSiteVersion()
                : 1L;
    }

    private record CategoryMeta(String code, String name) {
    }

    private record PrevNextPair(PortalEntryBriefVO prev, PortalEntryBriefVO next) {
    }

    /**
     * 公开只读接口统一封装结果（含强 {@code ETag} 与预览模式标记）。
     *
     * @param payload     视图载荷
     * @param etag        强 {@code ETag}（预览态为 {@code null}）
     * @param previewMode 是否为草稿预览态
     * @param <T>         响应载荷泛型
     */
    public record PublicCachedResult<T>(T payload, String etag, boolean previewMode) {
    }
}
