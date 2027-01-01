package io.github.atengk.solid.ext.portal.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.solid.ext.portal.cache.PortalSiteCacheService;
import io.github.atengk.solid.ext.portal.entity.ExtPortalCategory;
import io.github.atengk.solid.ext.portal.entity.ExtPortalDownload;
import io.github.atengk.solid.ext.portal.entity.ExtPortalSite;
import io.github.atengk.solid.ext.portal.enums.ExtPortalResultCode;
import io.github.atengk.solid.ext.portal.enums.PortalCategoryTypeEnum;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalCategoryMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalDownloadMapper;
import io.github.atengk.solid.ext.portal.request.PortalDownloadSaveRequest;
import io.github.atengk.solid.ext.portal.support.PortalAdminAccessSupport;
import io.github.atengk.solid.ext.portal.support.PortalJsonHelper;
import io.github.atengk.solid.ext.portal.support.PortalMediaStorageHelper;
import io.github.atengk.solid.ext.portal.support.PortalUrlAndDomainValidator;
import io.github.atengk.solid.ext.portal.vo.PortalDownloadAdminVO;
import io.github.atengk.solid.ext.portal.vo.PortalDownloadUploadVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.io.InputStream;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

/**
 * 门户公开资料管理端服务（50MB 原始二进制流直传、台账 CRUD、上下线切换及替换/软删后事务提交异步清理旧物理对象）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Slf4j
@RequiredArgsConstructor
public class PortalDownloadAdminService {

    private final ExtPortalDownloadMapper downloadMapper;
    private final ExtPortalCategoryMapper categoryMapper;
    private final PortalSiteAdminService siteAdminService;
    private final PortalAdminAccessSupport accessSupport;
    private final PortalMediaStorageHelper mediaStorageHelper;
    private final PortalSiteCacheService cacheService;
    private final ObjectMapper objectMapper;

    /**
     * 以原始二进制流方式直传公开资料文件（上限 50MB，零放大宿主机全局 5MB Multipart 红线）。
     *
     * @param fileName      原始文件名
     * @param rawStream     原始输入流
     * @param contentLength 声明的字节长度（未知可传 -1）
     * @return 上传结果（相对对象键、规范文件名、扩展名、大小与预览下载地址）
     */
    public PortalDownloadUploadVO uploadDownloadStream(String fileName, InputStream rawStream, Long contentLength) {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        return mediaStorageHelper.uploadPublicDownloadStream(tenantId, fileName, rawStream, contentLength);
    }

    /**
     * 分页查询当前工作租户公开资料台账。
     *
     * @param categoryId 可选分类主键
     * @param status     可选状态（1已发布 0下线）
     * @param keyword    可选标题/文件名模糊词
     * @param current    当前页码
     * @param size       每页条数
     * @return 分页资料台账视图
     */
    @Transactional(rollbackFor = Exception.class)
    public PageResult<PortalDownloadAdminVO> pageDownloads(
            Long categoryId,
            Integer status,
            String keyword,
            long current,
            long size
    ) {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalSite site = siteAdminService.getOrInitSiteEntity(tenantId);
        String defaultLocale = StringUtils.hasText(site.getDefaultLocale()) ? site.getDefaultLocale() : "zh-CN";
        long safeCurrent = Math.max(1L, current);
        long safeSize = Math.min(100L, Math.max(1L, size));

        String trimmedKeyword = StringUtils.hasText(keyword) ? keyword.trim() : null;
        LambdaQueryWrapper<ExtPortalDownload> wrapper = Wrappers.<ExtPortalDownload>lambdaQuery()
                .eq(ExtPortalDownload::getTenantId, tenantId)
                .eq(categoryId != null, ExtPortalDownload::getCategoryId, categoryId)
                .eq(status != null, ExtPortalDownload::getStatus, status)
                .and(trimmedKeyword != null, w -> w
                        .like(ExtPortalDownload::getTitleI18nJson, trimmedKeyword)
                        .or()
                        .like(ExtPortalDownload::getFileName, trimmedKeyword)
                        .or()
                        .like(ExtPortalDownload::getVersionLabel, trimmedKeyword))
                .orderByAsc(ExtPortalDownload::getSort)
                .orderByDesc(ExtPortalDownload::getUpdateTime)
                .orderByDesc(ExtPortalDownload::getId);

        Page<ExtPortalDownload> page = downloadMapper.selectPage(new Page<>(safeCurrent, safeSize), wrapper);
        if (page == null || CollectionUtils.isEmpty(page.getRecords())) {
            return PageResult.empty(safeCurrent, safeSize);
        }

        Map<Long, String> categoryNameMap = loadCategoryNames(tenantId, page.getRecords(), defaultLocale);
        List<PortalDownloadAdminVO> records = page.getRecords().stream()
                .map(row -> toAdminVO(row, row.getCategoryId() != null ? categoryNameMap.get(row.getCategoryId()) : null, defaultLocale))
                .toList();
        return PageResult.of(records, page.getTotal(), page.getCurrent(), page.getSize(), page.getPages());
    }

    /**
     * 查询单条公开资料台账详情。
     *
     * @param id 资料主键
     * @return 资料详情视图
     */
    public PortalDownloadAdminVO getDownloadDetail(Long id) {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalSite site = siteAdminService.getOrInitSiteEntity(tenantId);
        String defaultLocale = StringUtils.hasText(site.getDefaultLocale()) ? site.getDefaultLocale() : "zh-CN";
        ExtPortalDownload entity = requireOwnDownload(tenantId, id);
        Map<Long, String> categoryNameMap = loadCategoryNames(tenantId, List.of(entity), defaultLocale);
        return toAdminVO(entity, entity.getCategoryId() != null ? categoryNameMap.get(entity.getCategoryId()) : null, defaultLocale);
    }

    /**
     * 新增公开资料台账记录。
     *
     * @param request 新增参数
     * @return 新增后的资料视图
     */
    @Transactional(rollbackFor = Exception.class)
    public PortalDownloadAdminVO createDownload(PortalDownloadSaveRequest request) {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalSite site = siteAdminService.getOrInitSiteEntity(tenantId);
        String defaultLocale = StringUtils.hasText(site.getDefaultLocale()) ? site.getDefaultLocale() : "zh-CN";

        Long categoryId = validateDownloadCategoryIfPresent(tenantId, request.getCategoryId());
        Map<String, String> titleI18n = normalizeI18nMap(request.getTitleI18n(), true, "资料标题");
        Map<String, String> summaryI18n = normalizeI18nMap(request.getSummaryI18n(), false, "资料简介");
        String coverKey = mediaStorageHelper.validatePersistablePublicImageKey(tenantId, request.getCoverKey(), false, "资料封面图");
        String fileKey = mediaStorageHelper.validatePersistablePublicDownloadKey(tenantId, request.getFileKey(), "资料文件键");
        String fileExt = PortalMediaStorageHelper.validateDownloadExtension(request.getFileExt());

        ExtPortalDownload entity = new ExtPortalDownload();
        entity.setTenantId(tenantId);
        entity.setCategoryId(categoryId);
        entity.setTitleI18nJson(PortalJsonHelper.toJson(objectMapper, titleI18n));
        entity.setSummaryI18nJson(summaryI18n.isEmpty() ? null : PortalJsonHelper.toJson(objectMapper, summaryI18n));
        entity.setCoverKey(coverKey);
        entity.setFileKey(fileKey);
        entity.setFileName(request.getFileName().trim());
        entity.setFileExt(fileExt);
        entity.setFileSize(request.getFileSize() != null && request.getFileSize() >= 0L ? request.getFileSize() : 0L);
        entity.setVersionLabel(trimToNull(request.getVersionLabel()));
        entity.setStatus(normalizeStatus(request.getStatus(), 1));
        entity.setSort(request.getSort() != null ? request.getSort() : 0);
        entity.setDownloadCount(0L);

        downloadMapper.insert(entity);
        siteAdminService.incrementSiteVersion(tenantId, site.getId());
        cacheService.evictAllLocalAfterCommit();
        Map<Long, String> categoryNameMap = loadCategoryNames(tenantId, List.of(entity), defaultLocale);
        return toAdminVO(entity, entity.getCategoryId() != null ? categoryNameMap.get(entity.getCategoryId()) : null, defaultLocale);
    }

    /**
     * 更新公开资料台账；若替换了本租户托管的 {@code fileKey}，事务提交后异步清理不再被引用的旧物理对象。
     *
     * @param id      资料主键
     * @param request 更新参数
     * @return 更新后的资料视图
     */
    @Transactional(rollbackFor = Exception.class)
    public PortalDownloadAdminVO updateDownload(Long id, PortalDownloadSaveRequest request) {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalSite site = siteAdminService.getOrInitSiteEntity(tenantId);
        String defaultLocale = StringUtils.hasText(site.getDefaultLocale()) ? site.getDefaultLocale() : "zh-CN";
        ExtPortalDownload entity = requireOwnDownload(tenantId, id);

        String oldFileKey = entity.getFileKey();
        Long categoryId = validateDownloadCategoryIfPresent(tenantId, request.getCategoryId());
        Map<String, String> titleI18n = normalizeI18nMap(request.getTitleI18n(), true, "资料标题");
        Map<String, String> summaryI18n = normalizeI18nMap(request.getSummaryI18n(), false, "资料简介");
        String coverKey = mediaStorageHelper.validatePersistablePublicImageKey(tenantId, request.getCoverKey(), false, "资料封面图");
        String newFileKey = mediaStorageHelper.validatePersistablePublicDownloadKey(tenantId, request.getFileKey(), "资料文件键");
        String fileExt = PortalMediaStorageHelper.validateDownloadExtension(request.getFileExt());

        entity.setCategoryId(categoryId);
        entity.setTitleI18nJson(PortalJsonHelper.toJson(objectMapper, titleI18n));
        entity.setSummaryI18nJson(summaryI18n.isEmpty() ? null : PortalJsonHelper.toJson(objectMapper, summaryI18n));
        entity.setCoverKey(coverKey);
        entity.setFileKey(newFileKey);
        entity.setFileName(request.getFileName().trim());
        entity.setFileExt(fileExt);
        if (request.getFileSize() != null && request.getFileSize() >= 0L) {
            entity.setFileSize(request.getFileSize());
        }
        entity.setVersionLabel(trimToNull(request.getVersionLabel()));
        entity.setStatus(normalizeStatus(request.getStatus(), entity.getStatus()));
        if (request.getSort() != null) {
            entity.setSort(request.getSort());
        }

        downloadMapper.updateById(entity);
        siteAdminService.incrementSiteVersion(tenantId, site.getId());
        cacheService.evictAllLocalAfterCommit();

        if (!Objects.equals(oldFileKey, newFileKey) && mediaStorageHelper.isManagedTenantDownloadKey(tenantId, oldFileKey)) {
            scheduleCleanupUnreferencedFilesAfterCommit(tenantId, Set.of(oldFileKey));
        }

        Map<Long, String> categoryNameMap = loadCategoryNames(tenantId, List.of(entity), defaultLocale);
        return toAdminVO(entity, entity.getCategoryId() != null ? categoryNameMap.get(entity.getCategoryId()) : null, defaultLocale);
    }

    /**
     * 切换公开资料上下线状态（1已发布 0下线）。
     *
     * @param id     资料主键
     * @param status 目标状态
     * @return 更新后的资料视图
     */
    @Transactional(rollbackFor = Exception.class)
    public PortalDownloadAdminVO updateDownloadStatus(Long id, Integer status) {
        int normalizedStatus = normalizeStatus(status, -1);
        if (normalizedStatus != 0 && normalizedStatus != 1) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_DOWNLOAD_NOT_FOUND, "资料状态仅支持 1(已发布) 或 0(下线)");
        }
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalSite site = siteAdminService.getOrInitSiteEntity(tenantId);
        ExtPortalDownload entity = requireOwnDownload(tenantId, id);

        entity.setStatus(normalizedStatus);
        downloadMapper.updateById(entity);
        siteAdminService.incrementSiteVersion(tenantId, site.getId());
        cacheService.evictAllLocalAfterCommit();
        return getDownloadDetail(entity.getId());
    }

    /**
     * 批量逻辑删除公开资料台账，并在事务提交后异步回收不再被引用的本租户旧物理对象。
     *
     * @param ids 待删除资料主键列表
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteDownloads(List<Long> ids) {
        if (CollectionUtils.isEmpty(ids)) {
            return;
        }
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalSite site = siteAdminService.getOrInitSiteEntity(tenantId);
        Set<String> candidateCleanupKeys = new LinkedHashSet<>();

        for (Long id : ids) {
            if (id == null) {
                continue;
            }
            ExtPortalDownload entity = requireOwnDownload(tenantId, id);
            if (mediaStorageHelper.isManagedTenantDownloadKey(tenantId, entity.getFileKey())) {
                candidateCleanupKeys.add(entity.getFileKey());
            }
            downloadMapper.deleteById(entity.getId());
        }

        siteAdminService.incrementSiteVersion(tenantId, site.getId());
        cacheService.evictAllLocalAfterCommit();
        if (!candidateCleanupKeys.isEmpty()) {
            scheduleCleanupUnreferencedFilesAfterCommit(tenantId, candidateCleanupKeys);
        }
    }

    /**
     * 在事务提交后异步检查并删除本租户不再被任何未删台账引用的物理对象（零阻断主事务）。
     */
    private void scheduleCleanupUnreferencedFilesAfterCommit(Long tenantId, Set<String> candidateKeys) {
        cacheService.runAfterCommit(() -> CompletableFuture.runAsync(() -> cleanupUnreferencedFiles(tenantId, candidateKeys)));
    }

    private void cleanupUnreferencedFiles(Long tenantId, Set<String> candidateKeys) {
        TenantContextHolder.runWithTenant(String.valueOf(tenantId), () -> {
            for (String key : candidateKeys) {
                try {
                    Long remainingRefs = downloadMapper.selectCount(
                            Wrappers.<ExtPortalDownload>lambdaQuery()
                                    .eq(ExtPortalDownload::getTenantId, tenantId)
                                    .eq(ExtPortalDownload::getFileKey, key)
                    );
                    if (remainingRefs == null || remainingRefs == 0L) {
                        mediaStorageHelper.deleteQuietly(key);
                    }
                } catch (RuntimeException ex) {
                    log.warn("门户旧资料物理对象异步清理检查异常（已忽略）: tenantId={}, key={}, msg={}", tenantId, key, ex.getMessage());
                }
            }
        });
    }

    private ExtPortalDownload requireOwnDownload(Long tenantId, Long id) {
        ExtPortalDownload entity = downloadMapper.selectOne(
                Wrappers.<ExtPortalDownload>lambdaQuery()
                        .eq(ExtPortalDownload::getTenantId, tenantId)
                        .eq(ExtPortalDownload::getId, id)
                        .last("LIMIT 1")
        );
        if (entity == null) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_DOWNLOAD_NOT_FOUND);
        }
        return entity;
    }

    private Long validateDownloadCategoryIfPresent(Long tenantId, Long categoryId) {
        if (categoryId == null || categoryId <= 0L) {
            return null;
        }
        ExtPortalCategory category = categoryMapper.selectOne(
                Wrappers.<ExtPortalCategory>lambdaQuery()
                        .eq(ExtPortalCategory::getTenantId, tenantId)
                        .eq(ExtPortalCategory::getId, categoryId)
                        .last("LIMIT 1")
        );
        if (category == null || !PortalCategoryTypeEnum.DOWNLOAD.getCode().equals(category.getEntryType())) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_CATEGORY_IN_USE, "所选资料分类不存在或归属域不匹配");
        }
        return category.getId();
    }

    private Map<Long, String> loadCategoryNames(Long tenantId, List<ExtPortalDownload> rows, String defaultLocale) {
        Set<Long> categoryIds = rows.stream()
                .map(ExtPortalDownload::getCategoryId)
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
        Map<Long, String> map = new HashMap<>();
        for (ExtPortalCategory cat : categories) {
            Map<String, String> nameMap = PortalJsonHelper.parseI18nMap(objectMapper, cat.getNameI18nJson());
            map.put(cat.getId(), PortalJsonHelper.resolveI18nText(nameMap, defaultLocale, defaultLocale));
        }
        return map;
    }

    private PortalDownloadAdminVO toAdminVO(ExtPortalDownload entity, String categoryName, String defaultLocale) {
        Map<String, String> titleI18n = PortalJsonHelper.parseI18nMap(objectMapper, entity.getTitleI18nJson());
        Map<String, String> summaryI18n = PortalJsonHelper.parseI18nMap(objectMapper, entity.getSummaryI18nJson());
        return PortalDownloadAdminVO.builder()
                .id(entity.getId())
                .categoryId(entity.getCategoryId())
                .categoryName(categoryName)
                .defaultTitle(PortalJsonHelper.resolveI18nText(titleI18n, defaultLocale, defaultLocale))
                .titleI18n(titleI18n)
                .summaryI18n(summaryI18n)
                .coverKey(entity.getCoverKey())
                .coverUrl(mediaStorageHelper.resolvePublicImageUrl(entity.getCoverKey()))
                .fileKey(entity.getFileKey())
                .fileName(entity.getFileName())
                .fileExt(entity.getFileExt())
                .fileSize(entity.getFileSize())
                .versionLabel(entity.getVersionLabel())
                .status(entity.getStatus())
                .sort(entity.getSort())
                .downloadCount(entity.getDownloadCount() != null ? entity.getDownloadCount() : 0L)
                .createTime(entity.getCreateTime())
                .updateTime(entity.getUpdateTime())
                .build();
    }

    private static Map<String, String> normalizeI18nMap(Map<String, String> rawMap, boolean required, String label) {
        Map<String, String> result = new LinkedHashMap<>();
        if (!CollectionUtils.isEmpty(rawMap)) {
            for (Map.Entry<String, String> entry : rawMap.entrySet()) {
                if (!StringUtils.hasText(entry.getKey()) || !StringUtils.hasText(entry.getValue())) {
                    continue;
                }
                String locale = PortalUrlAndDomainValidator.validateLocaleCode(entry.getKey());
                result.put(locale, entry.getValue().trim());
            }
        }
        if (required && result.isEmpty()) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_DOWNLOAD_NOT_FOUND, label + "至少填写一种语种文案");
        }
        return result;
    }

    private static int normalizeStatus(Integer value, Integer fallback) {
        if (value == null) {
            return fallback != null ? fallback : 1;
        }
        if (value != 0 && value != 1) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_DOWNLOAD_NOT_FOUND, "资料状态仅支持 1(已发布) 或 0(下线)");
        }
        return value;
    }

    private static String trimToNull(String raw) {
        return StringUtils.hasText(raw) ? raw.trim() : null;
    }
}
