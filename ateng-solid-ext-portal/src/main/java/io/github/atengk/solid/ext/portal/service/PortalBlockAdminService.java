package io.github.atengk.solid.ext.portal.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.spi.audit.AuditDiffService;
import io.github.atengk.solid.ext.portal.cache.PortalPreviewTokenService;
import io.github.atengk.solid.ext.portal.cache.PortalSiteCacheService;
import io.github.atengk.solid.ext.portal.entity.ExtPortalEntry;
import io.github.atengk.solid.ext.portal.entity.ExtPortalPageBlock;
import io.github.atengk.solid.ext.portal.entity.ExtPortalPageBlockI18n;
import io.github.atengk.solid.ext.portal.entity.ExtPortalSite;
import io.github.atengk.solid.ext.portal.enums.ExtPortalResultCode;
import io.github.atengk.solid.ext.portal.enums.PortalBlockStatusEnum;
import io.github.atengk.solid.ext.portal.enums.PortalBlockTypeEnum;
import io.github.atengk.solid.ext.portal.enums.PortalEntryTypeEnum;
import io.github.atengk.solid.ext.portal.enums.PortalPreviewTargetTypeEnum;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalEntryMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalPageBlockI18nMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalPageBlockMapper;
import io.github.atengk.solid.ext.portal.request.PortalBlockReorderRequest;
import io.github.atengk.solid.ext.portal.request.PortalBlockSaveRequest;
import io.github.atengk.solid.ext.portal.request.PortalPreviewTokenCreateRequest;
import io.github.atengk.solid.ext.portal.support.PortalAdminAccessSupport;
import io.github.atengk.solid.ext.portal.support.PortalBlockSchemaValidator;
import io.github.atengk.solid.ext.portal.support.PortalJsonHelper;
import io.github.atengk.solid.ext.portal.support.PortalUrlAndDomainValidator;
import io.github.atengk.solid.ext.portal.vo.PortalBlockAdminVO;
import io.github.atengk.solid.ext.portal.vo.PortalBlockI18nVO;
import io.github.atengk.solid.ext.portal.vo.PortalPreviewTokenVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 门户 10 类受控首页结构化区块治理与草稿预览令牌签发服务（强结构校验、版本号刷新与字段变更审计弱联动）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Slf4j
@RequiredArgsConstructor
public class PortalBlockAdminService {

    /**
     * 字段变更审计业务类型：门户首页区块
     */
    public static final String AUDIT_BIZ_TYPE_BLOCK = "PORTAL_BLOCK";

    private static final String DEFAULT_PAGE_KEY = "HOME";
    private static final Pattern CODE_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9_-]{1,63}$");
    private static final Pattern PAGE_KEY_PATTERN = Pattern.compile("^[A-Z0-9][A-Z0-9_-]{0,31}$");

    private final ExtPortalPageBlockMapper blockMapper;
    private final ExtPortalPageBlockI18nMapper blockI18nMapper;
    private final ExtPortalEntryMapper entryMapper;
    private final PortalSiteAdminService siteAdminService;
    private final PortalAdminAccessSupport accessSupport;
    private final PortalBlockSchemaValidator schemaValidator;
    private final PortalPreviewTokenService previewTokenService;
    private final PortalSiteCacheService cacheService;
    private final ObjectProvider<AuditDiffService> auditDiffServiceProvider;
    private final ObjectMapper objectMapper;

    /**
     * 查询当前工作租户门户站点的首页区块列表（按排序号升序，零 N+1 批量装配多语译文）。
     *
     * @param pageKey   可选页面标识（默认 {@code HOME}）
     * @param status    可选发布状态筛选（{@code DRAFT} / {@code PUBLISHED}）
     * @param blockType 可选区块类型筛选
     * @return 区块管理视图列表
     */
    @Transactional(rollbackFor = Exception.class)
    public List<PortalBlockAdminVO> listBlocks(String pageKey, String status, String blockType) {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalSite site = siteAdminService.getOrInitSiteEntity(tenantId);
        String resolvedPageKey = normalizePageKey(pageKey);

        PortalBlockStatusEnum statusEnum = null;
        if (StringUtils.hasText(status)) {
            statusEnum = PortalBlockStatusEnum.fromCode(status);
            if (statusEnum == null) {
                throw new BusinessException(ExtPortalResultCode.PORTAL_BLOCK_SCHEMA_INVALID, "区块状态仅支持 DRAFT 或 PUBLISHED");
            }
        }
        PortalBlockTypeEnum typeEnum = null;
        if (StringUtils.hasText(blockType)) {
            typeEnum = schemaValidator.requireAllowedBlockType(blockType);
        }

        List<ExtPortalPageBlock> blocks = blockMapper.selectList(
                Wrappers.<ExtPortalPageBlock>lambdaQuery()
                        .eq(ExtPortalPageBlock::getTenantId, tenantId)
                        .eq(ExtPortalPageBlock::getSiteId, site.getId())
                        .eq(ExtPortalPageBlock::getPageKey, resolvedPageKey)
                        .eq(statusEnum != null, ExtPortalPageBlock::getStatus, statusEnum != null ? statusEnum.getCode() : null)
                        .eq(typeEnum != null, ExtPortalPageBlock::getBlockType, typeEnum != null ? typeEnum.getCode() : null)
                        .orderByAsc(ExtPortalPageBlock::getSort)
                        .orderByAsc(ExtPortalPageBlock::getId)
        );
        if (CollectionUtils.isEmpty(blocks)) {
            return Collections.emptyList();
        }

        List<Long> blockIds = blocks.stream().map(ExtPortalPageBlock::getId).toList();
        Map<Long, List<ExtPortalPageBlockI18n>> i18nByBlockId = loadI18nMap(tenantId, blockIds);
        return blocks.stream()
                .map(block -> toAdminVO(block, i18nByBlockId.getOrDefault(block.getId(), Collections.emptyList())))
                .toList();
    }

    /**
     * 查询单条首页区块完整详情（含多语种译文）。
     *
     * @param blockId 区块主键
     * @return 区块详情视图
     */
    public PortalBlockAdminVO getBlockDetail(Long blockId) {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalPageBlock block = requireOwnBlock(tenantId, blockId);
        List<ExtPortalPageBlockI18n> translations = blockI18nMapper.selectList(
                Wrappers.<ExtPortalPageBlockI18n>lambdaQuery()
                        .eq(ExtPortalPageBlockI18n::getTenantId, tenantId)
                        .eq(ExtPortalPageBlockI18n::getBlockId, block.getId())
                        .orderByAsc(ExtPortalPageBlockI18n::getId)
        );
        return toAdminVO(block, translations);
    }

    /**
     * 新增受控结构化区块（初始态 {@code DRAFT}，强制执行 10 类白名单与 64KB/URL 安全校验）。
     *
     * @param request 新增参数
     * @return 新增后的区块视图
     */
    @Transactional(rollbackFor = Exception.class)
    public PortalBlockAdminVO createBlock(PortalBlockSaveRequest request) {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalSite site = siteAdminService.getOrInitSiteEntity(tenantId);

        String pageKey = normalizePageKey(request.getPageKey());
        PortalBlockTypeEnum blockType = schemaValidator.requireAllowedBlockType(request.getBlockType());
        String blockCode = validateBlockCode(request.getBlockCode());
        assertBlockCodeUnique(tenantId, site.getId(), pageKey, blockCode, null);

        String configJson = schemaValidator.validateAndSerializeConfig(tenantId, blockType, request.getConfig());
        List<ValidatedBlockI18n> validatedI18nList = validateTranslations(tenantId, blockType, request.getTranslations());

        ExtPortalPageBlock entity = new ExtPortalPageBlock();
        entity.setTenantId(tenantId);
        entity.setSiteId(site.getId());
        entity.setPageKey(pageKey);
        entity.setBlockType(blockType.getCode());
        entity.setBlockCode(blockCode);
        entity.setStatus(PortalBlockStatusEnum.DRAFT.getCode());
        entity.setEnabled(normalizeZeroOne(request.getEnabled(), 1));
        entity.setSort(request.getSort() != null ? request.getSort() : 0);
        entity.setConfigJson(configJson);

        try {
            blockMapper.insert(entity);
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_BLOCK_SCHEMA_INVALID, "区块编码已存在: " + blockCode);
        }

        List<ExtPortalPageBlockI18n> insertedI18n = insertTranslations(tenantId, entity.getId(), validatedI18nList);
        siteAdminService.incrementSiteVersion(tenantId, site.getId());
        cacheService.evictAllLocalAfterCommit();
        recordBlockAuditDiff(tenantId, entity, OperateTypeEnum.INSERT, null, toAuditSnapshot(entity));
        return toAdminVO(entity, insertedI18n);
    }

    /**
     * 更新既有首页区块配置与多语内容（保留原发布态，递增站点版本号并触发缓存刷新）。
     *
     * @param blockId 区块主键
     * @param request 更新参数
     * @return 更新后的区块视图
     */
    @Transactional(rollbackFor = Exception.class)
    public PortalBlockAdminVO updateBlock(Long blockId, PortalBlockSaveRequest request) {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalPageBlock entity = requireOwnBlock(tenantId, blockId);
        Map<String, Object> before = toAuditSnapshot(entity);

        String pageKey = normalizePageKey(request.getPageKey());
        PortalBlockTypeEnum blockType = schemaValidator.requireAllowedBlockType(request.getBlockType());
        String blockCode = validateBlockCode(request.getBlockCode());
        if (!pageKey.equals(entity.getPageKey()) || !blockCode.equals(entity.getBlockCode())) {
            assertBlockCodeUnique(tenantId, entity.getSiteId(), pageKey, blockCode, entity.getId());
        }

        String configJson = schemaValidator.validateAndSerializeConfig(tenantId, blockType, request.getConfig());
        List<ValidatedBlockI18n> validatedI18nList = validateTranslations(tenantId, blockType, request.getTranslations());

        entity.setPageKey(pageKey);
        entity.setBlockType(blockType.getCode());
        entity.setBlockCode(blockCode);
        entity.setEnabled(normalizeZeroOne(request.getEnabled(), entity.getEnabled()));
        if (request.getSort() != null) {
            entity.setSort(request.getSort());
        }
        entity.setConfigJson(configJson);
        blockMapper.updateById(entity);

        // 同步重建多语从表（保留本次提交的权威语种集合）
        blockI18nMapper.delete(Wrappers.<ExtPortalPageBlockI18n>lambdaQuery()
                .eq(ExtPortalPageBlockI18n::getTenantId, tenantId)
                .eq(ExtPortalPageBlockI18n::getBlockId, entity.getId()));
        List<ExtPortalPageBlockI18n> savedI18n = insertTranslations(tenantId, entity.getId(), validatedI18nList);

        siteAdminService.incrementSiteVersion(tenantId, entity.getSiteId());
        cacheService.evictAllLocalAfterCommit();
        recordBlockAuditDiff(tenantId, entity, OperateTypeEnum.UPDATE, before, toAuditSnapshot(entity));
        return toAdminVO(entity, savedI18n);
    }

    /**
     * 切换区块发布状态（默认发布为 {@code PUBLISHED}，支持撤回为 {@code DRAFT}）。
     *
     * @param blockId      区块主键
     * @param targetStatus 目标状态编码（为空默认 {@code PUBLISHED}）
     * @return 更新后的区块视图
     */
    @Transactional(rollbackFor = Exception.class)
    public PortalBlockAdminVO publishBlock(Long blockId, String targetStatus) {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalPageBlock entity = requireOwnBlock(tenantId, blockId);
        PortalBlockStatusEnum statusEnum = StringUtils.hasText(targetStatus)
                ? PortalBlockStatusEnum.fromCode(targetStatus)
                : PortalBlockStatusEnum.PUBLISHED;
        if (statusEnum == null) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_BLOCK_SCHEMA_INVALID, "区块状态仅支持 PUBLISHED 或 DRAFT");
        }

        Map<String, Object> before = toAuditSnapshot(entity);
        entity.setStatus(statusEnum.getCode());
        blockMapper.updateById(entity);

        siteAdminService.incrementSiteVersion(tenantId, entity.getSiteId());
        cacheService.evictAllLocalAfterCommit();
        recordBlockAuditDiff(tenantId, entity, OperateTypeEnum.UPDATE, before, toAuditSnapshot(entity));
        return getBlockDetail(entity.getId());
    }

    /**
     * 切换区块显隐开关（1启用 0隐藏）。
     *
     * @param blockId 区块主键
     * @param enabled 显隐状态
     * @return 更新后的区块视图
     */
    @Transactional(rollbackFor = Exception.class)
    public PortalBlockAdminVO updateBlockEnabled(Long blockId, Integer enabled) {
        if (!Integer.valueOf(0).equals(enabled) && !Integer.valueOf(1).equals(enabled)) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_BLOCK_SCHEMA_INVALID, "显隐开关仅支持 1(启用) 或 0(隐藏)");
        }
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalPageBlock entity = requireOwnBlock(tenantId, blockId);
        Map<String, Object> before = toAuditSnapshot(entity);

        entity.setEnabled(enabled);
        blockMapper.updateById(entity);
        siteAdminService.incrementSiteVersion(tenantId, entity.getSiteId());
        cacheService.evictAllLocalAfterCommit();
        recordBlockAuditDiff(tenantId, entity, OperateTypeEnum.UPDATE, before, toAuditSnapshot(entity));
        return getBlockDetail(entity.getId());
    }

    /**
     * 批量更新首页区块排序号并刷新站点版本号。
     *
     * @param request 批量排序参数
     */
    @Transactional(rollbackFor = Exception.class)
    public void reorderBlocks(PortalBlockReorderRequest request) {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalSite site = siteAdminService.getOrInitSiteEntity(tenantId);
        for (PortalBlockReorderRequest.SortItem item : request.getItems()) {
            blockMapper.update(null, Wrappers.<ExtPortalPageBlock>lambdaUpdate()
                    .eq(ExtPortalPageBlock::getTenantId, tenantId)
                    .eq(ExtPortalPageBlock::getSiteId, site.getId())
                    .eq(ExtPortalPageBlock::getId, item.getId())
                    .set(ExtPortalPageBlock::getSort, item.getSort()));
        }
        siteAdminService.incrementSiteVersion(tenantId, site.getId());
        cacheService.evictAllLocalAfterCommit();
    }

    /**
     * 物理删除首页区块并同步物理清理 {@code ext_portal_page_block_i18n} 多语从表，刷新缓存版本。
     *
     * @param blockId 待删除区块主键
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteBlock(Long blockId) {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalPageBlock entity = requireOwnBlock(tenantId, blockId);
        Map<String, Object> before = toAuditSnapshot(entity);

        blockI18nMapper.delete(Wrappers.<ExtPortalPageBlockI18n>lambdaQuery()
                .eq(ExtPortalPageBlockI18n::getTenantId, tenantId)
                .eq(ExtPortalPageBlockI18n::getBlockId, entity.getId()));
        blockMapper.deleteById(entity.getId());

        siteAdminService.incrementSiteVersion(tenantId, entity.getSiteId());
        cacheService.evictAllLocalAfterCommit();
        recordBlockAuditDiff(tenantId, entity, OperateTypeEnum.DELETE, before, null);
    }

    /**
     * 签发 10 分钟可重复刷新的高熵只读草稿预览令牌（支持 {@code HOME} 首页整页与 {@code ENTRY} 单条内容/文档）。
     *
     * @param request 预览令牌签发参数
     * @return 预览令牌、过期时间及建议预览路径
     */
    @Transactional(rollbackFor = Exception.class)
    public PortalPreviewTokenVO createPreviewToken(PortalPreviewTokenCreateRequest request) {
        PortalAdminAccessSupport.AdminActor actor = accessSupport.requireAdminActor();
        Long tenantId = actor.effectiveTenantId();
        ExtPortalSite site = siteAdminService.getOrInitSiteEntity(tenantId);

        PortalPreviewTargetTypeEnum targetType = PortalPreviewTargetTypeEnum.fromCode(request.getTargetType());
        if (targetType == null) {
            throw new BusinessException(
                    ExtPortalResultCode.PORTAL_PREVIEW_TOKEN_INVALID,
                    "预览目标类型仅支持 HOME 或 ENTRY"
            );
        }

        Long targetId = null;
        ExtPortalEntry targetEntry = null;
        if (targetType == PortalPreviewTargetTypeEnum.ENTRY) {
            if (request.getTargetId() == null) {
                throw new BusinessException(
                        ExtPortalResultCode.PORTAL_PREVIEW_TOKEN_INVALID,
                        "内容详情预览必须传入 targetId"
                );
            }
            targetEntry = entryMapper.selectOne(Wrappers.<ExtPortalEntry>lambdaQuery()
                    .eq(ExtPortalEntry::getTenantId, tenantId)
                    .eq(ExtPortalEntry::getId, request.getTargetId())
                    .last("LIMIT 1"));
            if (targetEntry == null) {
                throw new BusinessException(ExtPortalResultCode.PORTAL_ENTRY_NOT_FOUND, "预览目标内容不存在");
            }
            targetId = targetEntry.getId();
        }

        PortalPreviewTokenService.IssuedPreviewToken issued = previewTokenService.issueToken(
                tenantId,
                site.getId(),
                targetType,
                targetId,
                actor.userId()
        );

        String locale = StringUtils.hasText(request.getLocale())
                ? PortalUrlAndDomainValidator.validateLocaleCode(request.getLocale())
                : (StringUtils.hasText(site.getDefaultLocale()) ? site.getDefaultLocale() : "zh-CN");
        String suggestedPath = buildSuggestedPreviewPath(locale, targetType, targetEntry, issued.token());

        return PortalPreviewTokenVO.builder()
                .previewToken(issued.token())
                .targetType(targetType.getCode())
                .targetId(targetId)
                .expireAt(issued.expireAt())
                .suggestedPath(suggestedPath)
                .build();
    }

    private List<ValidatedBlockI18n> validateTranslations(
            Long tenantId,
            PortalBlockTypeEnum blockType,
            List<PortalBlockSaveRequest.BlockI18nItem> items
    ) {
        List<ValidatedBlockI18n> result = new ArrayList<>();
        Set<String> seenLocales = new LinkedHashSet<>();
        for (PortalBlockSaveRequest.BlockI18nItem item : items) {
            String locale = PortalUrlAndDomainValidator.validateLocaleCode(item.getLocaleCode());
            if (!seenLocales.add(locale)) {
                continue;
            }
            String contentJson = schemaValidator.validateAndSerializeContent(tenantId, blockType, locale, item.getContent());
            result.add(new ValidatedBlockI18n(
                    locale,
                    trimToNull(item.getTitle()),
                    trimToNull(item.getSubtitle()),
                    contentJson
            ));
        }
        if (result.isEmpty()) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_BLOCK_SCHEMA_INVALID, "请至少提供一种有效语种的区块内容");
        }
        return result;
    }

    private List<ExtPortalPageBlockI18n> insertTranslations(
            Long tenantId,
            Long blockId,
            List<ValidatedBlockI18n> validatedList
    ) {
        List<ExtPortalPageBlockI18n> saved = new ArrayList<>(validatedList.size());
        for (ValidatedBlockI18n item : validatedList) {
            ExtPortalPageBlockI18n row = new ExtPortalPageBlockI18n();
            row.setTenantId(tenantId);
            row.setBlockId(blockId);
            row.setLocaleCode(item.localeCode());
            row.setTitle(item.title());
            row.setSubtitle(item.subtitle());
            row.setContentJson(item.contentJson());
            blockI18nMapper.insert(row);
            saved.add(row);
        }
        return saved;
    }

    private Map<Long, List<ExtPortalPageBlockI18n>> loadI18nMap(Long tenantId, List<Long> blockIds) {
        List<ExtPortalPageBlockI18n> rows = blockI18nMapper.selectList(
                Wrappers.<ExtPortalPageBlockI18n>lambdaQuery()
                        .eq(ExtPortalPageBlockI18n::getTenantId, tenantId)
                        .in(ExtPortalPageBlockI18n::getBlockId, blockIds)
                        .orderByAsc(ExtPortalPageBlockI18n::getId)
        );
        return rows.stream().collect(Collectors.groupingBy(
                ExtPortalPageBlockI18n::getBlockId,
                LinkedHashMap::new,
                Collectors.toList()
        ));
    }

    private ExtPortalPageBlock requireOwnBlock(Long tenantId, Long blockId) {
        ExtPortalPageBlock block = blockMapper.selectOne(
                Wrappers.<ExtPortalPageBlock>lambdaQuery()
                        .eq(ExtPortalPageBlock::getTenantId, tenantId)
                        .eq(ExtPortalPageBlock::getId, blockId)
                        .last("LIMIT 1")
        );
        if (block == null) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_BLOCK_SCHEMA_INVALID, "首页区块不存在");
        }
        return block;
    }

    private void assertBlockCodeUnique(
            Long tenantId,
            Long siteId,
            String pageKey,
            String blockCode,
            Long excludeId
    ) {
        Long count = blockMapper.selectCount(
                Wrappers.<ExtPortalPageBlock>lambdaQuery()
                        .eq(ExtPortalPageBlock::getTenantId, tenantId)
                        .eq(ExtPortalPageBlock::getSiteId, siteId)
                        .eq(ExtPortalPageBlock::getPageKey, pageKey)
                        .eq(ExtPortalPageBlock::getBlockCode, blockCode)
                        .ne(excludeId != null, ExtPortalPageBlock::getId, excludeId)
        );
        if (count != null && count > 0L) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_BLOCK_SCHEMA_INVALID, "区块编码已存在: " + blockCode);
        }
    }

    private PortalBlockAdminVO toAdminVO(ExtPortalPageBlock block, List<ExtPortalPageBlockI18n> i18nRows) {
        List<PortalBlockI18nVO> translations = i18nRows.stream()
                .map(row -> PortalBlockI18nVO.builder()
                        .localeCode(row.getLocaleCode())
                        .title(row.getTitle())
                        .subtitle(row.getSubtitle())
                        .content(PortalJsonHelper.parseObjectMap(objectMapper, row.getContentJson()))
                        .build())
                .toList();
        return PortalBlockAdminVO.builder()
                .id(block.getId())
                .siteId(block.getSiteId())
                .pageKey(block.getPageKey())
                .blockType(block.getBlockType())
                .blockCode(block.getBlockCode())
                .status(block.getStatus())
                .enabled(block.getEnabled())
                .sort(block.getSort())
                .config(PortalJsonHelper.parseObjectMap(objectMapper, block.getConfigJson()))
                .translations(translations)
                .createTime(block.getCreateTime())
                .updateTime(block.getUpdateTime())
                .build();
    }

    private void recordBlockAuditDiff(
            Long tenantId,
            ExtPortalPageBlock entity,
            OperateTypeEnum operateType,
            Map<String, Object> before,
            Map<String, Object> after
    ) {
        AuditDiffService auditDiff = auditDiffServiceProvider != null ? auditDiffServiceProvider.getIfAvailable() : null;
        if (auditDiff == null || !auditDiff.isEnabled()) {
            return;
        }
        cacheService.runAfterCommit(() -> {
            try {
                auditDiff.recordObjectDiff(
                        AUDIT_BIZ_TYPE_BLOCK,
                        "门户首页区块",
                        String.valueOf(entity.getId()),
                        entity.getBlockCode(),
                        operateType,
                        before,
                        after,
                        Collections.singletonMap("tenantIdOverride", tenantId)
                );
            } catch (RuntimeException ex) {
                log.warn("记录门户区块字段变更审计失败（已忽略保留主事务）: blockId={}, msg={}", entity.getId(), ex.getMessage());
            }
        });
    }

    private static Map<String, Object> toAuditSnapshot(ExtPortalPageBlock entity) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("pageKey", entity.getPageKey());
        map.put("blockType", entity.getBlockType());
        map.put("blockCode", entity.getBlockCode());
        map.put("status", entity.getStatus());
        map.put("enabled", entity.getEnabled());
        map.put("sort", entity.getSort());
        return map;
    }

    private static String buildSuggestedPreviewPath(
            String locale,
            PortalPreviewTargetTypeEnum targetType,
            ExtPortalEntry entry,
            String token
    ) {
        if (targetType == PortalPreviewTargetTypeEnum.HOME || entry == null) {
            return "/" + locale + "?previewToken=" + token;
        }
        PortalEntryTypeEnum type = PortalEntryTypeEnum.fromCode(entry.getEntryType());
        String segment = switch (type != null ? type : PortalEntryTypeEnum.PAGE) {
            case PAGE -> "pages";
            case PRODUCT -> "products";
            case CASE -> "cases";
            case NEWS, NOTICE -> "news";
            case DOC -> "docs";
        };
        return "/" + locale + "/" + segment + "/" + entry.getSlug() + "?previewToken=" + token;
    }

    private static String normalizePageKey(String raw) {
        if (!StringUtils.hasText(raw)) {
            return DEFAULT_PAGE_KEY;
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (!PAGE_KEY_PATTERN.matcher(upper).matches()) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_BLOCK_SCHEMA_INVALID, "页面标识格式不合法: " + raw);
        }
        return upper;
    }

    private static String validateBlockCode(String raw) {
        if (!StringUtils.hasText(raw)) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_BLOCK_SCHEMA_INVALID, "区块编码不能为空");
        }
        String lower = raw.trim().toLowerCase(Locale.ROOT);
        if (!CODE_PATTERN.matcher(lower).matches()) {
            throw new BusinessException(
                    ExtPortalResultCode.PORTAL_BLOCK_SCHEMA_INVALID,
                    "区块编码须由 2~64 位小写字母、数字、下划线或连字符组成"
            );
        }
        return lower;
    }

    private static int normalizeZeroOne(Integer value, Integer fallback) {
        if (value == null) {
            return fallback != null ? fallback : 1;
        }
        if (value != 0 && value != 1) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_BLOCK_SCHEMA_INVALID, "显隐状态仅支持 0 或 1");
        }
        return value;
    }

    private static String trimToNull(String raw) {
        return StringUtils.hasText(raw) ? raw.trim() : null;
    }

    private record ValidatedBlockI18n(String localeCode, String title, String subtitle, String contentJson) {
    }
}
