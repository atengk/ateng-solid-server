package io.github.atengk.solid.ext.portal.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.solid.common.spi.audit.AuditDiffService;
import io.github.atengk.solid.ext.portal.cache.PortalSiteCacheService;
import io.github.atengk.solid.ext.portal.entity.ExtPortalCategory;
import io.github.atengk.solid.ext.portal.entity.ExtPortalEntry;
import io.github.atengk.solid.ext.portal.entity.ExtPortalEntryI18n;
import io.github.atengk.solid.ext.portal.entity.ExtPortalSite;
import io.github.atengk.solid.ext.portal.enums.ExtPortalResultCode;
import io.github.atengk.solid.ext.portal.enums.PortalEntryStatusEnum;
import io.github.atengk.solid.ext.portal.enums.PortalEntryTypeEnum;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalCategoryMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalEntryI18nMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalEntryMapper;
import io.github.atengk.solid.ext.portal.request.PortalEntrySaveRequest;
import io.github.atengk.solid.ext.portal.support.PortalAdminAccessSupport;
import io.github.atengk.solid.ext.portal.support.PortalBlockSchemaValidator;
import io.github.atengk.solid.ext.portal.support.PortalJsonHelper;
import io.github.atengk.solid.ext.portal.support.PortalMediaStorageHelper;
import io.github.atengk.solid.ext.portal.support.PortalUrlAndDomainValidator;
import io.github.atengk.solid.ext.portal.vo.PortalDocTreeNodeVO;
import io.github.atengk.solid.ext.portal.vo.PortalEntryAdminVO;
import io.github.atengk.solid.ext.portal.vo.PortalEntryI18nVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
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
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 门户统一 6 类公开内容与帮助文档核心管理服务（双层扩展 JSON 分离、纯 Markdown 原样存储、单行四态发布状态机与字段级 Diff 审计弱联动）。
 * <p>
 * 通过 {@code docOnlyBoundary} 明确隔离「统一内容管理（{@code PAGE}/{@code PRODUCT}/{@code CASE}/{@code NEWS}/{@code NOTICE}）」
 * 与「帮助文档（{@code DOC}）」双权限边界，确保技术文档角色与市场运营角色互不越权。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Slf4j
@RequiredArgsConstructor
public class PortalEntryAdminService {

    /**
     * 字段变更审计业务类型：门户内容条目
     */
    public static final String AUDIT_BIZ_TYPE_ENTRY = "PORTAL_ENTRY";

    /**
     * 单语种纯 Markdown 正文最大允许 UTF-8 字节体积（512KB）
     */
    public static final int MAX_CONTENT_MD_BYTES = 512 * 1024;

    private static final Pattern SLUG_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9-]{0,127}$");

    private final ExtPortalEntryMapper entryMapper;
    private final ExtPortalEntryI18nMapper entryI18nMapper;
    private final ExtPortalCategoryMapper categoryMapper;
    private final PortalSiteAdminService siteAdminService;
    private final PortalAdminAccessSupport accessSupport;
    private final PortalMediaStorageHelper mediaStorageHelper;
    private final PortalBlockSchemaValidator schemaValidator;
    private final PortalSiteCacheService cacheService;
    private final ObjectProvider<AuditDiffService> auditDiffServiceProvider;
    private final ObjectMapper objectMapper;

    /**
     * 分页查询统一内容列表（不含帮助文档 {@code DOC}，受 {@code ext:portal:entry:list} 权限控制）。
     *
     * @param entryType  可选内容类型筛选
     * @param categoryId 可选分类主键筛选
     * @param status     可选状态筛选
     * @param featured   可选精选筛选
     * @param pinned     可选置顶筛选
     * @param keyword    可选标题或 Slug 模糊关键词
     * @param current    当前页码
     * @param size       每页条数
     * @return 内容管理分页结果
     */
    @Transactional(rollbackFor = Exception.class)
    public PageResult<PortalEntryAdminVO> pageGeneralEntries(
            String entryType,
            Long categoryId,
            String status,
            Integer featured,
            Integer pinned,
            String keyword,
            long current,
            long size
    ) {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalSite site = siteAdminService.getOrInitSiteEntity(tenantId);
        String defaultLocale = StringUtils.hasText(site.getDefaultLocale()) ? site.getDefaultLocale() : "zh-CN";

        long safeCurrent = Math.max(1L, current);
        long safeSize = Math.min(100L, Math.max(1L, size));

        PortalEntryTypeEnum typeEnum = null;
        if (StringUtils.hasText(entryType)) {
            typeEnum = resolveAndEnforceBoundaryType(entryType, false);
        }
        PortalEntryStatusEnum statusEnum = null;
        if (StringUtils.hasText(status)) {
            statusEnum = PortalEntryStatusEnum.fromCode(status);
            if (statusEnum == null) {
                throw new BusinessException(ExtPortalResultCode.PORTAL_ENTRY_PUBLISH_STATE_INVALID, "非法内容状态: " + status);
            }
        }

        // 若传入关键词，先按译表标题反查匹配条目 ID 集合，结合主表 slug 匹配
        Set<Long> matchedEntryIds = null;
        String trimmedKeyword = StringUtils.hasText(keyword) ? keyword.trim() : null;
        if (trimmedKeyword != null) {
            List<ExtPortalEntryI18n> titleMatches = entryI18nMapper.selectList(
                    Wrappers.<ExtPortalEntryI18n>lambdaQuery()
                            .select(ExtPortalEntryI18n::getEntryId)
                            .eq(ExtPortalEntryI18n::getTenantId, tenantId)
                            .like(ExtPortalEntryI18n::getTitle, trimmedKeyword)
            );
            matchedEntryIds = titleMatches.stream()
                    .map(ExtPortalEntryI18n::getEntryId)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
        }

        LambdaQueryWrapper<ExtPortalEntry> wrapper = Wrappers.<ExtPortalEntry>lambdaQuery()
                .eq(ExtPortalEntry::getTenantId, tenantId)
                .ne(ExtPortalEntry::getEntryType, PortalEntryTypeEnum.DOC.getCode())
                .eq(typeEnum != null, ExtPortalEntry::getEntryType, typeEnum != null ? typeEnum.getCode() : null)
                .eq(categoryId != null, ExtPortalEntry::getCategoryId, categoryId)
                .eq(statusEnum != null, ExtPortalEntry::getStatus, statusEnum != null ? statusEnum.getCode() : null)
                .eq(featured != null, ExtPortalEntry::getIsFeatured, featured)
                .eq(pinned != null, ExtPortalEntry::getIsPinned, pinned);

        if (trimmedKeyword != null) {
            final Set<Long> idFilter = matchedEntryIds;
            wrapper.and(w -> {
                w.like(ExtPortalEntry::getSlug, trimmedKeyword);
                if (idFilter != null && !idFilter.isEmpty()) {
                    w.or().in(ExtPortalEntry::getId, idFilter);
                }
            });
        }
        wrapper.orderByDesc(ExtPortalEntry::getIsPinned)
                .orderByAsc(ExtPortalEntry::getSort)
                .orderByDesc(ExtPortalEntry::getUpdateTime)
                .orderByDesc(ExtPortalEntry::getId);

        Page<ExtPortalEntry> page = entryMapper.selectPage(new Page<>(safeCurrent, safeSize), wrapper);
        if (page == null || CollectionUtils.isEmpty(page.getRecords())) {
            return PageResult.empty(safeCurrent, safeSize);
        }

        List<Long> entryIds = page.getRecords().stream().map(ExtPortalEntry::getId).toList();
        Map<Long, List<ExtPortalEntryI18n>> i18nMap = loadI18nMap(tenantId, entryIds);
        Map<Long, String> categoryNameMap = loadCategoryNameMap(tenantId, page.getRecords(), defaultLocale);

        List<PortalEntryAdminVO> vos = page.getRecords().stream()
                .map(entry -> toAdminVO(
                        entry,
                        entry.getCategoryId() != null ? categoryNameMap.get(entry.getCategoryId()) : null,
                        i18nMap.getOrDefault(entry.getId(), Collections.emptyList()),
                        defaultLocale,
                        false
                ))
                .toList();
        return PageResult.of(vos, page.getTotal(), page.getCurrent(), page.getSize(), page.getPages());
    }

    /**
     * 查询管理端帮助文档多级目录树与各目录下的全部文档节点（含草稿/定时/已发布/已下线）。
     *
     * @return 文档目录树列表
     */
    @Transactional(rollbackFor = Exception.class)
    public List<PortalDocTreeNodeVO> getDocAdminTree() {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalSite site = siteAdminService.getOrInitSiteEntity(tenantId);
        String defaultLocale = StringUtils.hasText(site.getDefaultLocale()) ? site.getDefaultLocale() : "zh-CN";

        List<ExtPortalCategory> categories = categoryMapper.selectList(
                Wrappers.<ExtPortalCategory>lambdaQuery()
                        .eq(ExtPortalCategory::getTenantId, tenantId)
                        .eq(ExtPortalCategory::getEntryType, PortalEntryTypeEnum.DOC.getCode())
                        .orderByAsc(ExtPortalCategory::getSort)
                        .orderByAsc(ExtPortalCategory::getId)
        );
        List<ExtPortalEntry> docs = entryMapper.selectList(
                Wrappers.<ExtPortalEntry>lambdaQuery()
                        .eq(ExtPortalEntry::getTenantId, tenantId)
                        .eq(ExtPortalEntry::getEntryType, PortalEntryTypeEnum.DOC.getCode())
                        .orderByAsc(ExtPortalEntry::getSort)
                        .orderByAsc(ExtPortalEntry::getId)
        );
        Map<Long, List<ExtPortalEntryI18n>> i18nMap = docs.isEmpty()
                ? Map.of()
                : loadI18nMap(tenantId, docs.stream().map(ExtPortalEntry::getId).toList());

        Map<Long, List<PortalDocTreeNodeVO.DocItem>> docsByCategory = new HashMap<>();
        List<PortalDocTreeNodeVO.DocItem> uncategorized = new ArrayList<>();
        Set<Long> categoryIds = categories.stream().map(ExtPortalCategory::getId).collect(Collectors.toSet());

        for (ExtPortalEntry doc : docs) {
            List<ExtPortalEntryI18n> rows = i18nMap.getOrDefault(doc.getId(), Collections.emptyList());
            String title = pickDefaultTitle(rows, defaultLocale, doc.getSlug());
            List<String> locales = rows.stream().map(ExtPortalEntryI18n::getLocaleCode).toList();
            PortalDocTreeNodeVO.DocItem item = PortalDocTreeNodeVO.DocItem.builder()
                    .id(doc.getId())
                    .categoryId(doc.getCategoryId())
                    .slug(doc.getSlug())
                    .title(title)
                    .status(doc.getStatus())
                    .sort(doc.getSort())
                    .availableLocales(locales)
                    .build();
            if (doc.getCategoryId() != null && categoryIds.contains(doc.getCategoryId())) {
                docsByCategory.computeIfAbsent(doc.getCategoryId(), k -> new ArrayList<>()).add(item);
            } else {
                uncategorized.add(item);
            }
        }

        Map<Long, List<ExtPortalCategory>> childrenMap = new HashMap<>();
        List<ExtPortalCategory> roots = new ArrayList<>();
        for (ExtPortalCategory cat : categories) {
            Long parentId = cat.getParentId() != null ? cat.getParentId() : 0L;
            if (parentId == 0L || !categoryIds.contains(parentId)) {
                roots.add(cat);
            } else {
                childrenMap.computeIfAbsent(parentId, k -> new ArrayList<>()).add(cat);
            }
        }

        List<PortalDocTreeNodeVO> tree = new ArrayList<>();
        for (ExtPortalCategory root : roots) {
            tree.add(buildDocAdminTreeNode(root, childrenMap, docsByCategory, defaultLocale, new HashSet<>()));
        }
        if (!uncategorized.isEmpty()) {
            tree.add(PortalDocTreeNodeVO.builder()
                    .categoryId(0L)
                    .parentId(0L)
                    .code("uncategorized")
                    .name("未归类文档")
                    .nameI18n(Map.of("zh-CN", "未归类文档", "en-US", "Uncategorized"))
                    .sort(Integer.MAX_VALUE)
                    .status(1)
                    .children(Collections.emptyList())
                    .docs(uncategorized)
                    .build());
        }
        return tree;
    }

    /**
     * 获取单条内容或帮助文档完整管理详情（含所有语种纯 Markdown 正文与本地化扩展）。
     *
     * @param entryId         条目主键
     * @param docOnlyBoundary 是否为帮助文档独立边界
     * @return 条目详情视图
     */
    public PortalEntryAdminVO getEntryDetail(Long entryId, boolean docOnlyBoundary) {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalSite site = siteAdminService.getOrInitSiteEntity(tenantId);
        String defaultLocale = StringUtils.hasText(site.getDefaultLocale()) ? site.getDefaultLocale() : "zh-CN";
        ExtPortalEntry entry = requireOwnEntryInBoundary(tenantId, entryId, docOnlyBoundary);

        List<ExtPortalEntryI18n> i18nRows = entryI18nMapper.selectList(
                Wrappers.<ExtPortalEntryI18n>lambdaQuery()
                        .eq(ExtPortalEntryI18n::getTenantId, tenantId)
                        .eq(ExtPortalEntryI18n::getEntryId, entry.getId())
                        .orderByAsc(ExtPortalEntryI18n::getId)
        );
        Map<Long, String> categoryNameMap = loadCategoryNameMap(tenantId, List.of(entry), defaultLocale);
        return toAdminVO(entry, entry.getCategoryId() != null ? categoryNameMap.get(entry.getCategoryId()) : null, i18nRows, defaultLocale, true);
    }

    /**
     * 新增内容条目或帮助文档（初始态 {@code DRAFT}，双层扩展 JSON 分离存储，纯 Markdown 原样无损保存）。
     *
     * @param request         保存请求
     * @param docOnlyBoundary 是否为帮助文档独立边界
     * @return 新增后的详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public PortalEntryAdminVO createEntry(PortalEntrySaveRequest request, boolean docOnlyBoundary) {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalSite site = siteAdminService.getOrInitSiteEntity(tenantId);
        String defaultLocale = StringUtils.hasText(site.getDefaultLocale()) ? site.getDefaultLocale() : "zh-CN";

        PortalEntryTypeEnum typeEnum = resolveAndEnforceBoundaryType(request.getEntryType(), docOnlyBoundary);
        String slug = validateSlug(request.getSlug());
        assertSlugUnique(tenantId, typeEnum.getCode(), slug, null);
        Long categoryId = validateCategoryIfPresent(tenantId, typeEnum, request.getCategoryId());
        String coverKey = mediaStorageHelper.validatePersistablePublicImageKey(tenantId, request.getCoverKey(), false, "内容封面图");
        String extraJson = schemaValidator.validateAndSerializeEntryExtra(tenantId, request.getExtra(), "主表跨语种扩展 extra_json");
        List<ValidatedEntryI18n> validatedI18n = validateTranslations(tenantId, request.getTranslations());

        ExtPortalEntry entity = new ExtPortalEntry();
        entity.setTenantId(tenantId);
        entity.setEntryType(typeEnum.getCode());
        entity.setCategoryId(categoryId);
        entity.setSlug(slug);
        entity.setCoverKey(coverKey);
        entity.setStatus(PortalEntryStatusEnum.DRAFT.getCode());
        entity.setIsPinned(normalizeZeroOne(request.getIsPinned(), 0));
        entity.setIsFeatured(normalizeZeroOne(request.getIsFeatured(), 0));
        entity.setSort(request.getSort() != null ? request.getSort() : 0);
        entity.setViewCount(0L);
        entity.setExtraJson(extraJson);

        try {
            entryMapper.insert(entity);
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_ENTRY_SLUG_DUPLICATE);
        }

        List<ExtPortalEntryI18n> savedI18n = insertTranslations(tenantId, entity.getId(), validatedI18n);
        Map<Long, String> categoryNameMap = loadCategoryNameMap(tenantId, List.of(entity), defaultLocale);
        return toAdminVO(entity, entity.getCategoryId() != null ? categoryNameMap.get(entity.getCategoryId()) : null, savedI18n, defaultLocale, true);
    }

    /**
     * 更新既有内容条目或帮助文档（已发布条目编辑保存即时生效并递增站点版本号刷新 {@code ETag}）。
     *
     * @param entryId         条目主键
     * @param request         保存请求
     * @param docOnlyBoundary 是否为帮助文档独立边界
     * @return 更新后的详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public PortalEntryAdminVO updateEntry(Long entryId, PortalEntrySaveRequest request, boolean docOnlyBoundary) {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalSite site = siteAdminService.getOrInitSiteEntity(tenantId);
        String defaultLocale = StringUtils.hasText(site.getDefaultLocale()) ? site.getDefaultLocale() : "zh-CN";
        ExtPortalEntry entity = requireOwnEntryInBoundary(tenantId, entryId, docOnlyBoundary);

        PortalEntryTypeEnum typeEnum = PortalEntryTypeEnum.fromCode(entity.getEntryType());
        if (StringUtils.hasText(request.getEntryType())) {
            PortalEntryTypeEnum requestedType = resolveAndEnforceBoundaryType(request.getEntryType(), docOnlyBoundary);
            if (requestedType != typeEnum) {
                throw new BusinessException(ExtPortalResultCode.PORTAL_ENTRY_PUBLISH_STATE_INVALID, "不支持修改既有条目的内容类型");
            }
        }

        String slug = validateSlug(request.getSlug());
        if (!slug.equals(entity.getSlug())) {
            assertSlugUnique(tenantId, entity.getEntryType(), slug, entity.getId());
        }
        Long categoryId = validateCategoryIfPresent(tenantId, typeEnum, request.getCategoryId());
        String coverKey = mediaStorageHelper.validatePersistablePublicImageKey(tenantId, request.getCoverKey(), false, "内容封面图");
        String extraJson = schemaValidator.validateAndSerializeEntryExtra(tenantId, request.getExtra(), "主表跨语种扩展 extra_json");
        List<ValidatedEntryI18n> validatedI18n = validateTranslations(tenantId, request.getTranslations());

        entity.setCategoryId(categoryId);
        entity.setSlug(slug);
        entity.setCoverKey(coverKey);
        entity.setIsPinned(normalizeZeroOne(request.getIsPinned(), entity.getIsPinned()));
        entity.setIsFeatured(normalizeZeroOne(request.getIsFeatured(), entity.getIsFeatured()));
        if (request.getSort() != null) {
            entity.setSort(request.getSort());
        }
        entity.setExtraJson(extraJson);
        entryMapper.updateById(entity);

        // 同步替换多语译表（纯 Markdown 原样无损落盘）
        entryI18nMapper.delete(Wrappers.<ExtPortalEntryI18n>lambdaQuery()
                .eq(ExtPortalEntryI18n::getTenantId, tenantId)
                .eq(ExtPortalEntryI18n::getEntryId, entity.getId()));
        List<ExtPortalEntryI18n> savedI18n = insertTranslations(tenantId, entity.getId(), validatedI18n);

        // 已发布条目保存即时生效并递增站点版本号，确保公开强 ETag 与缓存即时刷新
        if (PortalEntryStatusEnum.PUBLISHED.getCode().equals(entity.getStatus())) {
            siteAdminService.incrementSiteVersion(tenantId, site.getId());
            cacheService.evictAllLocalAfterCommit();
        }
        Map<Long, String> categoryNameMap = loadCategoryNameMap(tenantId, List.of(entity), defaultLocale);
        return toAdminVO(entity, entity.getCategoryId() != null ? categoryNameMap.get(entity.getCategoryId()) : null, savedI18n, defaultLocale, true);
    }

    /**
     * 立即发布或设置定时发布（{@code publishTime == null} 立即发布；非空时校验严格晚于当前时间并置为 {@code SCHEDULED}）。
     *
     * @param entryId         条目主键
     * @param publishTime     可选定时发布时间
     * @param docOnlyBoundary 是否为帮助文档独立边界
     * @return 更新后的条目详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public PortalEntryAdminVO publishEntry(Long entryId, LocalDateTime publishTime, boolean docOnlyBoundary) {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalSite site = siteAdminService.getOrInitSiteEntity(tenantId);
        ExtPortalEntry entity = requireOwnEntryInBoundary(tenantId, entryId, docOnlyBoundary);

        // 确认至少存在一条多语译文
        Long i18nCount = entryI18nMapper.selectCount(Wrappers.<ExtPortalEntryI18n>lambdaQuery()
                .eq(ExtPortalEntryI18n::getTenantId, tenantId)
                .eq(ExtPortalEntryI18n::getEntryId, entity.getId()));
        if (i18nCount == null || i18nCount == 0L) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_ENTRY_PUBLISH_STATE_INVALID, "请至少完善一种语种的正文后再发布");
        }

        Map<String, Object> before = toAuditSnapshot(entity);
        LocalDateTime now = LocalDateTime.now();

        if (publishTime != null) {
            if (!publishTime.isAfter(now)) {
                throw new BusinessException(ExtPortalResultCode.PORTAL_ENTRY_PUBLISH_STATE_INVALID);
            }
            entity.setStatus(PortalEntryStatusEnum.SCHEDULED.getCode());
            entity.setPublishTime(publishTime);
            entryMapper.updateById(entity);
        } else {
            entity.setStatus(PortalEntryStatusEnum.PUBLISHED.getCode());
            entity.setPublishTime(now);
            entryMapper.updateById(entity);
            siteAdminService.incrementSiteVersion(tenantId, site.getId());
            cacheService.evictAllLocalAfterCommit();
        }

        recordEntryAuditDiff(tenantId, entity, OperateTypeEnum.UPDATE, before, toAuditSnapshot(entity));
        return getEntryDetail(entity.getId(), docOnlyBoundary);
    }

    /**
     * 下线内容条目或帮助文档，递增站点版本号并记录字段变更审计。
     *
     * @param entryId         条目主键
     * @param docOnlyBoundary 是否为帮助文档独立边界
     * @return 下线后的详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public PortalEntryAdminVO offlineEntry(Long entryId, boolean docOnlyBoundary) {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalSite site = siteAdminService.getOrInitSiteEntity(tenantId);
        ExtPortalEntry entity = requireOwnEntryInBoundary(tenantId, entryId, docOnlyBoundary);
        Map<String, Object> before = toAuditSnapshot(entity);

        entity.setStatus(PortalEntryStatusEnum.OFFLINE.getCode());
        entryMapper.updateById(entity);

        siteAdminService.incrementSiteVersion(tenantId, site.getId());
        cacheService.evictAllLocalAfterCommit();
        recordEntryAuditDiff(tenantId, entity, OperateTypeEnum.UPDATE, before, toAuditSnapshot(entity));
        return getEntryDetail(entity.getId(), docOnlyBoundary);
    }

    /**
     * 批量逻辑删除内容条目（同时物理清理多语从表防孤儿记录），递增站点版本号并记录审计。
     *
     * @param ids             待删除条目主键列表
     * @param docOnlyBoundary 是否为帮助文档独立边界
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteEntries(List<Long> ids, boolean docOnlyBoundary) {
        if (CollectionUtils.isEmpty(ids)) {
            return;
        }
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalSite site = siteAdminService.getOrInitSiteEntity(tenantId);
        boolean publishedAffected = false;

        for (Long id : ids) {
            if (id == null) {
                continue;
            }
            ExtPortalEntry entity = requireOwnEntryInBoundary(tenantId, id, docOnlyBoundary);
            Map<String, Object> before = toAuditSnapshot(entity);
            if (PortalEntryStatusEnum.PUBLISHED.getCode().equals(entity.getStatus())) {
                publishedAffected = true;
            }
            entryI18nMapper.delete(Wrappers.<ExtPortalEntryI18n>lambdaQuery()
                    .eq(ExtPortalEntryI18n::getTenantId, tenantId)
                    .eq(ExtPortalEntryI18n::getEntryId, entity.getId()));
            entryMapper.deleteById(entity.getId());
            recordEntryAuditDiff(tenantId, entity, OperateTypeEnum.DELETE, before, null);
        }

        if (publishedAffected) {
            siteAdminService.incrementSiteVersion(tenantId, site.getId());
            cacheService.evictAllLocalAfterCommit();
        }
    }

    private PortalEntryTypeEnum resolveAndEnforceBoundaryType(String rawType, boolean docOnlyBoundary) {
        if (docOnlyBoundary) {
            if (StringUtils.hasText(rawType)) {
                PortalEntryTypeEnum parsed = PortalEntryTypeEnum.fromCode(rawType);
                if (parsed != PortalEntryTypeEnum.DOC) {
                    throw new BusinessException(ExtPortalResultCode.PORTAL_ENTRY_PUBLISH_STATE_INVALID, "帮助文档接口仅允许操作 DOC 类型");
                }
            }
            return PortalEntryTypeEnum.DOC;
        }
        PortalEntryTypeEnum parsed = PortalEntryTypeEnum.fromCode(rawType);
        if (parsed == null || !parsed.isGeneralEntryBoundary()) {
            throw new BusinessException(
                    ExtPortalResultCode.PORTAL_ENTRY_PUBLISH_STATE_INVALID,
                    "统一内容接口仅支持 PAGE、PRODUCT、CASE、NEWS、NOTICE，帮助文档请使用独立文档接口"
            );
        }
        return parsed;
    }

    private ExtPortalEntry requireOwnEntryInBoundary(Long tenantId, Long entryId, boolean docOnlyBoundary) {
        ExtPortalEntry entry = entryMapper.selectOne(
                Wrappers.<ExtPortalEntry>lambdaQuery()
                        .eq(ExtPortalEntry::getTenantId, tenantId)
                        .eq(ExtPortalEntry::getId, entryId)
                        .last("LIMIT 1")
        );
        if (entry == null) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_ENTRY_NOT_FOUND);
        }
        boolean isDoc = PortalEntryTypeEnum.DOC.getCode().equals(entry.getEntryType());
        if (docOnlyBoundary != isDoc) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_ENTRY_NOT_FOUND, "目标条目不属于当前接口业务边界");
        }
        return entry;
    }

    private Long validateCategoryIfPresent(Long tenantId, PortalEntryTypeEnum entryType, Long categoryId) {
        if (categoryId == null || categoryId <= 0L) {
            return null;
        }
        if (entryType == PortalEntryTypeEnum.PAGE) {
            return null;
        }
        ExtPortalCategory category = categoryMapper.selectOne(
                Wrappers.<ExtPortalCategory>lambdaQuery()
                        .eq(ExtPortalCategory::getTenantId, tenantId)
                        .eq(ExtPortalCategory::getId, categoryId)
                        .last("LIMIT 1")
        );
        if (category == null || !entryType.getCode().equals(category.getEntryType())) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_CATEGORY_IN_USE, "所选分类不存在或与内容类型不匹配");
        }
        return category.getId();
    }

    private void assertSlugUnique(Long tenantId, String entryType, String slug, Long excludeId) {
        Long count = entryMapper.selectCount(
                Wrappers.<ExtPortalEntry>lambdaQuery()
                        .eq(ExtPortalEntry::getTenantId, tenantId)
                        .eq(ExtPortalEntry::getEntryType, entryType)
                        .eq(ExtPortalEntry::getSlug, slug)
                        .ne(excludeId != null, ExtPortalEntry::getId, excludeId)
        );
        if (count != null && count > 0L) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_ENTRY_SLUG_DUPLICATE);
        }
    }

    private List<ValidatedEntryI18n> validateTranslations(
            Long tenantId,
            List<PortalEntrySaveRequest.EntryI18nItem> items
    ) {
        List<ValidatedEntryI18n> result = new ArrayList<>();
        Set<String> seenLocales = new LinkedHashSet<>();
        for (PortalEntrySaveRequest.EntryI18nItem item : items) {
            String locale = PortalUrlAndDomainValidator.validateLocaleCode(item.getLocaleCode());
            if (!seenLocales.add(locale)) {
                continue;
            }
            String title = item.getTitle() != null ? item.getTitle().trim() : "";
            if (!StringUtils.hasText(title)) {
                throw new BusinessException(ExtPortalResultCode.PORTAL_ENTRY_PUBLISH_STATE_INVALID, "语种 " + locale + " 的标题不能为空");
            }
            // 纯 Markdown 正文原样无损保存，仅校验非空与 512KB UTF-8 体积上限
            String contentMd = item.getContentMd();
            if (!StringUtils.hasText(contentMd)) {
                throw new BusinessException(ExtPortalResultCode.PORTAL_ENTRY_PUBLISH_STATE_INVALID, "语种 " + locale + " 的正文不能为空");
            }
            int mdBytes = contentMd.getBytes(StandardCharsets.UTF_8).length;
            if (mdBytes > MAX_CONTENT_MD_BYTES) {
                throw new BusinessException(
                        ExtPortalResultCode.PORTAL_ENTRY_PUBLISH_STATE_INVALID,
                        "语种 " + locale + " 的 Markdown 正文超出 512KB 上限"
                );
            }
            String extraI18nJson = schemaValidator.validateAndSerializeEntryExtra(
                    tenantId,
                    item.getExtraI18n(),
                    "本地化扩展 extra_i18n_json(" + locale + ")"
            );
            result.add(new ValidatedEntryI18n(
                    locale,
                    title,
                    trimToNull(item.getSummary()),
                    contentMd,
                    extraI18nJson,
                    trimToNull(item.getSeoTitle()),
                    trimToNull(item.getSeoDescription()),
                    trimToNull(item.getSeoKeywords())
            ));
        }
        if (result.isEmpty()) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_ENTRY_PUBLISH_STATE_INVALID, "请至少填写一种语种内容");
        }
        return result;
    }

    private List<ExtPortalEntryI18n> insertTranslations(
            Long tenantId,
            Long entryId,
            List<ValidatedEntryI18n> validatedList
    ) {
        List<ExtPortalEntryI18n> saved = new ArrayList<>(validatedList.size());
        for (ValidatedEntryI18n item : validatedList) {
            ExtPortalEntryI18n row = new ExtPortalEntryI18n();
            row.setTenantId(tenantId);
            row.setEntryId(entryId);
            row.setLocaleCode(item.localeCode());
            row.setTitle(item.title());
            row.setSummary(item.summary());
            row.setContentMd(item.contentMd());
            row.setExtraI18nJson(item.extraI18nJson());
            row.setSeoTitle(item.seoTitle());
            row.setSeoDescription(item.seoDescription());
            row.setSeoKeywords(item.seoKeywords());
            entryI18nMapper.insert(row);
            saved.add(row);
        }
        return saved;
    }

    private Map<Long, List<ExtPortalEntryI18n>> loadI18nMap(Long tenantId, List<Long> entryIds) {
        List<ExtPortalEntryI18n> rows = entryI18nMapper.selectList(
                Wrappers.<ExtPortalEntryI18n>lambdaQuery()
                        .eq(ExtPortalEntryI18n::getTenantId, tenantId)
                        .in(ExtPortalEntryI18n::getEntryId, entryIds)
                        .orderByAsc(ExtPortalEntryI18n::getId)
        );
        return rows.stream().collect(Collectors.groupingBy(
                ExtPortalEntryI18n::getEntryId,
                LinkedHashMap::new,
                Collectors.toList()
        ));
    }

    private Map<Long, String> loadCategoryNameMap(Long tenantId, List<ExtPortalEntry> entries, String defaultLocale) {
        Set<Long> categoryIds = entries.stream()
                .map(ExtPortalEntry::getCategoryId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (categoryIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<ExtPortalCategory> categories = categoryMapper.selectList(
                Wrappers.<ExtPortalCategory>lambdaQuery()
                        .eq(ExtPortalCategory::getTenantId, tenantId)
                        .in(ExtPortalCategory::getId, categoryIds)
        );
        Map<Long, String> result = new HashMap<>();
        for (ExtPortalCategory category : categories) {
            Map<String, String> nameMap = PortalJsonHelper.parseI18nMap(objectMapper, category.getNameI18nJson());
            result.put(category.getId(), PortalJsonHelper.resolveI18nText(nameMap, defaultLocale, defaultLocale));
        }
        return result;
    }

    private PortalDocTreeNodeVO buildDocAdminTreeNode(
            ExtPortalCategory category,
            Map<Long, List<ExtPortalCategory>> childrenMap,
            Map<Long, List<PortalDocTreeNodeVO.DocItem>> docsByCategory,
            String defaultLocale,
            Set<Long> visited
    ) {
        Map<String, String> nameI18n = PortalJsonHelper.parseI18nMap(objectMapper, category.getNameI18nJson());
        String name = PortalJsonHelper.resolveI18nText(nameI18n, defaultLocale, defaultLocale);
        if (!visited.add(category.getId())) {
            return PortalDocTreeNodeVO.builder()
                    .categoryId(category.getId())
                    .parentId(category.getParentId())
                    .code(category.getCode())
                    .name(name)
                    .nameI18n(nameI18n)
                    .sort(category.getSort())
                    .status(category.getStatus())
                    .children(Collections.emptyList())
                    .docs(docsByCategory.getOrDefault(category.getId(), Collections.emptyList()))
                    .build();
        }
        List<ExtPortalCategory> rawChildren = childrenMap.getOrDefault(category.getId(), Collections.emptyList());
        List<PortalDocTreeNodeVO> childNodes = new ArrayList<>(rawChildren.size());
        for (ExtPortalCategory child : rawChildren) {
            childNodes.add(buildDocAdminTreeNode(child, childrenMap, docsByCategory, defaultLocale, visited));
        }
        return PortalDocTreeNodeVO.builder()
                .categoryId(category.getId())
                .parentId(category.getParentId())
                .code(category.getCode())
                .name(name)
                .nameI18n(nameI18n)
                .sort(category.getSort())
                .status(category.getStatus())
                .children(childNodes)
                .docs(docsByCategory.getOrDefault(category.getId(), Collections.emptyList()))
                .build();
    }

    private PortalEntryAdminVO toAdminVO(
            ExtPortalEntry entry,
            String categoryName,
            List<ExtPortalEntryI18n> i18nRows,
            String defaultLocale,
            boolean includeFullTranslations
    ) {
        List<String> availableLocales = i18nRows.stream().map(ExtPortalEntryI18n::getLocaleCode).toList();
        String defaultTitle = pickDefaultTitle(i18nRows, defaultLocale, entry.getSlug());
        List<PortalEntryI18nVO> translations = includeFullTranslations
                ? i18nRows.stream()
                .map(row -> PortalEntryI18nVO.builder()
                        .localeCode(row.getLocaleCode())
                        .title(row.getTitle())
                        .summary(row.getSummary())
                        .contentMd(row.getContentMd())
                        .extraI18n(PortalJsonHelper.parseObjectMap(objectMapper, row.getExtraI18nJson()))
                        .seoTitle(row.getSeoTitle())
                        .seoDescription(row.getSeoDescription())
                        .seoKeywords(row.getSeoKeywords())
                        .build())
                .toList()
                : Collections.emptyList();

        return PortalEntryAdminVO.builder()
                .id(entry.getId())
                .entryType(entry.getEntryType())
                .categoryId(entry.getCategoryId())
                .categoryName(categoryName)
                .slug(entry.getSlug())
                .coverKey(entry.getCoverKey())
                .coverUrl(mediaStorageHelper.resolvePublicImageUrl(entry.getCoverKey()))
                .status(entry.getStatus())
                .publishTime(entry.getPublishTime())
                .isPinned(entry.getIsPinned())
                .isFeatured(entry.getIsFeatured())
                .sort(entry.getSort())
                .viewCount(entry.getViewCount() != null ? entry.getViewCount() : 0L)
                .defaultTitle(defaultTitle)
                .availableLocales(availableLocales)
                .extra(PortalJsonHelper.parseObjectMap(objectMapper, entry.getExtraJson()))
                .translations(translations)
                .createTime(entry.getCreateTime())
                .updateTime(entry.getUpdateTime())
                .build();
    }

    private void recordEntryAuditDiff(
            Long tenantId,
            ExtPortalEntry entity,
            OperateTypeEnum operateType,
            Map<String, Object> before,
            Map<String, Object> after
    ) {
        AuditDiffService auditDiff = auditDiffServiceProvider != null ? auditDiffServiceProvider.getIfAvailable() : null;
        if (auditDiff == null || !auditDiff.isEnabled()) {
            return;
        }
        // AuditDiffDispatcher 自身已挂载 afterCommit 异步分发，禁止再套 runAfterCommit 导致内层回调被吞没
        try {
            auditDiff.recordObjectDiff(
                    AUDIT_BIZ_TYPE_ENTRY,
                    "门户内容条目",
                    String.valueOf(entity.getId()),
                    entity.getEntryType() + ":" + entity.getSlug(),
                    operateType,
                    before,
                    after,
                    Collections.singletonMap("tenantIdOverride", tenantId)
            );
        } catch (RuntimeException ex) {
            log.warn("记录门户内容字段变更审计失败（已忽略保留主事务）: entryId={}, msg={}", entity.getId(), ex.getMessage());
        }
    }

    private static Map<String, Object> toAuditSnapshot(ExtPortalEntry entity) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("entryType", entity.getEntryType());
        map.put("slug", entity.getSlug());
        map.put("categoryId", entity.getCategoryId());
        map.put("status", entity.getStatus());
        map.put("publishTime", entity.getPublishTime() != null ? entity.getPublishTime().toString() : null);
        map.put("isPinned", entity.getIsPinned());
        map.put("isFeatured", entity.getIsFeatured());
        return map;
    }

    private static String pickDefaultTitle(List<ExtPortalEntryI18n> rows, String defaultLocale, String fallbackSlug) {
        if (CollectionUtils.isEmpty(rows)) {
            return fallbackSlug;
        }
        for (ExtPortalEntryI18n row : rows) {
            if (defaultLocale.equalsIgnoreCase(row.getLocaleCode()) && StringUtils.hasText(row.getTitle())) {
                return row.getTitle();
            }
        }
        for (ExtPortalEntryI18n row : rows) {
            if (StringUtils.hasText(row.getTitle())) {
                return row.getTitle();
            }
        }
        return fallbackSlug;
    }

    private static String validateSlug(String rawSlug) {
        if (!StringUtils.hasText(rawSlug)) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_ENTRY_PUBLISH_STATE_INVALID, "URL Slug 不能为空");
        }
        String lower = rawSlug.trim().toLowerCase(Locale.ROOT);
        if (!SLUG_PATTERN.matcher(lower).matches()) {
            throw new BusinessException(
                    ExtPortalResultCode.PORTAL_ENTRY_PUBLISH_STATE_INVALID,
                    "URL Slug 须由 1~128 位小写字母、数字或连字符组成，且以字母或数字开头"
            );
        }
        return lower;
    }

    private static int normalizeZeroOne(Integer value, Integer fallback) {
        if (value == null) {
            return fallback != null ? fallback : 0;
        }
        if (value != 0 && value != 1) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_ENTRY_PUBLISH_STATE_INVALID, "开关字段仅支持 0 或 1");
        }
        return value;
    }

    private static String trimToNull(String raw) {
        return StringUtils.hasText(raw) ? raw.trim() : null;
    }

    private record ValidatedEntryI18n(
            String localeCode,
            String title,
            String summary,
            String contentMd,
            String extraI18nJson,
            String seoTitle,
            String seoDescription,
            String seoKeywords
    ) {
    }
}
