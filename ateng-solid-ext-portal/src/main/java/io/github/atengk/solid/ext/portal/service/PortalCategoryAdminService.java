package io.github.atengk.solid.ext.portal.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.portal.cache.PortalSiteCacheService;
import io.github.atengk.solid.ext.portal.entity.ExtPortalCategory;
import io.github.atengk.solid.ext.portal.entity.ExtPortalDownload;
import io.github.atengk.solid.ext.portal.entity.ExtPortalEntry;
import io.github.atengk.solid.ext.portal.entity.ExtPortalSite;
import io.github.atengk.solid.ext.portal.enums.ExtPortalResultCode;
import io.github.atengk.solid.ext.portal.enums.PortalCategoryTypeEnum;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalCategoryMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalDownloadMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalEntryMapper;
import io.github.atengk.solid.ext.portal.request.PortalCategorySaveRequest;
import io.github.atengk.solid.ext.portal.support.PortalAdminAccessSupport;
import io.github.atengk.solid.ext.portal.support.PortalJsonHelper;
import io.github.atengk.solid.ext.portal.support.PortalUrlAndDomainValidator;
import io.github.atengk.solid.ext.portal.vo.PortalCategoryVO;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 门户内容分类与多级帮助文档目录树治理服务（支持多级树防环检测与删除前子分类/条目/下载三项引用校验）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@RequiredArgsConstructor
public class PortalCategoryAdminService {

    private static final Pattern CODE_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9_-]{0,63}$");

    private final ExtPortalCategoryMapper categoryMapper;
    private final ExtPortalEntryMapper entryMapper;
    private final ExtPortalDownloadMapper downloadMapper;
    private final PortalSiteAdminService siteAdminService;
    private final PortalAdminAccessSupport accessSupport;
    private final PortalSiteCacheService cacheService;
    private final ObjectMapper objectMapper;

    /**
     * 查询当前工作租户指定归属域的分类列表或递归树结构。
     *
     * @param rawEntryType 可选归属域类型（{@code PRODUCT}/{@code CASE}/{@code NEWS}/{@code NOTICE}/{@code DOC}/{@code DOWNLOAD}）
     * @param tree         是否组装为递归树
     * @return 分类视图列表
     */
    @Transactional(rollbackFor = Exception.class)
    public List<PortalCategoryVO> listCategories(String rawEntryType, boolean tree) {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalSite site = siteAdminService.getOrInitSiteEntity(tenantId);
        String defaultLocale = StringUtils.hasText(site.getDefaultLocale()) ? site.getDefaultLocale() : "zh-CN";

        PortalCategoryTypeEnum typeEnum = null;
        if (StringUtils.hasText(rawEntryType)) {
            typeEnum = requireCategoryType(rawEntryType);
        }

        List<ExtPortalCategory> rows = categoryMapper.selectList(
                Wrappers.<ExtPortalCategory>lambdaQuery()
                        .eq(ExtPortalCategory::getTenantId, tenantId)
                        .eq(typeEnum != null, ExtPortalCategory::getEntryType, typeEnum != null ? typeEnum.getCode() : null)
                        .orderByAsc(ExtPortalCategory::getSort)
                        .orderByAsc(ExtPortalCategory::getId)
        );
        if (CollectionUtils.isEmpty(rows)) {
            return Collections.emptyList();
        }
        if (!tree) {
            return rows.stream().map(row -> toVO(row, defaultLocale, Collections.emptyList())).toList();
        }
        return buildCategoryTree(rows, defaultLocale);
    }

    /**
     * 新增内容分类或帮助文档目录节点。
     *
     * @param request 分类保存参数
     * @return 新增后的分类视图
     */
    @Transactional(rollbackFor = Exception.class)
    public PortalCategoryVO createCategory(PortalCategorySaveRequest request) {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalSite site = siteAdminService.getOrInitSiteEntity(tenantId);

        PortalCategoryTypeEnum typeEnum = requireCategoryType(request.getEntryType());
        Long parentId = validateParentId(tenantId, typeEnum, request.getParentId(), null);
        String code = validateCategoryCode(request.getCode());
        assertCategoryCodeUnique(tenantId, typeEnum.getCode(), code, null);

        Map<String, String> nameI18n = normalizeI18nMap(request.getNameI18n(), true, "分类名称");
        Map<String, String> descI18n = normalizeI18nMap(request.getDescI18n(), false, "分类简介");

        ExtPortalCategory entity = new ExtPortalCategory();
        entity.setTenantId(tenantId);
        entity.setEntryType(typeEnum.getCode());
        entity.setParentId(parentId);
        entity.setCode(code);
        entity.setNameI18nJson(PortalJsonHelper.toJson(objectMapper, nameI18n));
        entity.setDescI18nJson(descI18n.isEmpty() ? null : PortalJsonHelper.toJson(objectMapper, descI18n));
        entity.setSort(request.getSort() != null ? request.getSort() : 0);
        entity.setStatus(normalizeStatus(request.getStatus()));

        try {
            categoryMapper.insert(entity);
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_CATEGORY_IN_USE, "同类型下已存在相同分类编码: " + code);
        }

        siteAdminService.incrementSiteVersion(tenantId, site.getId());
        cacheService.evictAllLocalAfterCommit();
        return toVO(entity, site.getDefaultLocale(), Collections.emptyList());
    }

    /**
     * 更新内容分类或帮助文档目录节点（含多级目录树防循环父级校验）。
     *
     * @param categoryId 分类主键
     * @param request    更新参数
     * @return 更新后的分类视图
     */
    @Transactional(rollbackFor = Exception.class)
    public PortalCategoryVO updateCategory(Long categoryId, PortalCategorySaveRequest request) {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalSite site = siteAdminService.getOrInitSiteEntity(tenantId);
        ExtPortalCategory entity = requireOwnCategory(tenantId, categoryId);

        PortalCategoryTypeEnum typeEnum = requireCategoryType(request.getEntryType());
        if (!typeEnum.getCode().equals(entity.getEntryType())) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_CATEGORY_IN_USE, "不支持变更既有分类的所属域类型");
        }
        Long parentId = validateParentId(tenantId, typeEnum, request.getParentId(), entity.getId());
        String code = validateCategoryCode(request.getCode());
        if (!code.equals(entity.getCode())) {
            assertCategoryCodeUnique(tenantId, typeEnum.getCode(), code, entity.getId());
        }

        Map<String, String> nameI18n = normalizeI18nMap(request.getNameI18n(), true, "分类名称");
        Map<String, String> descI18n = normalizeI18nMap(request.getDescI18n(), false, "分类简介");

        entity.setParentId(parentId);
        entity.setCode(code);
        entity.setNameI18nJson(PortalJsonHelper.toJson(objectMapper, nameI18n));
        entity.setDescI18nJson(descI18n.isEmpty() ? null : PortalJsonHelper.toJson(objectMapper, descI18n));
        if (request.getSort() != null) {
            entity.setSort(request.getSort());
        }
        entity.setStatus(normalizeStatus(request.getStatus()));
        categoryMapper.updateById(entity);

        siteAdminService.incrementSiteVersion(tenantId, site.getId());
        cacheService.evictAllLocalAfterCommit();
        return toVO(entity, site.getDefaultLocale(), Collections.emptyList());
    }

    /**
     * 逻辑删除分类；若存在未删子分类、未删内容条目或未删公开资料引用则硬拦截抛 {@code 131008}。
     *
     * @param categoryId 待删除分类主键
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteCategory(Long categoryId) {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalSite site = siteAdminService.getOrInitSiteEntity(tenantId);
        ExtPortalCategory entity = requireOwnCategory(tenantId, categoryId);

        // 1. 校验是否存在未删子分类
        Long childCount = categoryMapper.selectCount(
                Wrappers.<ExtPortalCategory>lambdaQuery()
                        .eq(ExtPortalCategory::getTenantId, tenantId)
                        .eq(ExtPortalCategory::getParentId, entity.getId())
        );
        if (childCount != null && childCount > 0L) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_CATEGORY_IN_USE, "分类下存在子分类，请先清空子分类后再删除");
        }

        // 2. 校验是否存在关联未删内容条目
        Long entryCount = entryMapper.selectCount(
                Wrappers.<ExtPortalEntry>lambdaQuery()
                        .eq(ExtPortalEntry::getTenantId, tenantId)
                        .eq(ExtPortalEntry::getCategoryId, entity.getId())
        );
        if (entryCount != null && entryCount > 0L) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_CATEGORY_IN_USE, "分类下存在关联内容条目，禁止删除");
        }

        // 3. 校验是否存在关联未删公开资料下载
        Long downloadCount = downloadMapper.selectCount(
                Wrappers.<ExtPortalDownload>lambdaQuery()
                        .eq(ExtPortalDownload::getTenantId, tenantId)
                        .eq(ExtPortalDownload::getCategoryId, entity.getId())
        );
        if (downloadCount != null && downloadCount > 0L) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_CATEGORY_IN_USE, "分类下存在关联下载资料，禁止删除");
        }

        categoryMapper.deleteById(entity.getId());
        siteAdminService.incrementSiteVersion(tenantId, site.getId());
        cacheService.evictAllLocalAfterCommit();
    }

    private Long validateParentId(Long tenantId, PortalCategoryTypeEnum typeEnum, Long rawParentId, Long selfId) {
        long parentId = rawParentId != null && rawParentId > 0L ? rawParentId : 0L;
        if (parentId == 0L) {
            return 0L;
        }
        if (!typeEnum.isMultiLevelSupported()) {
            throw new BusinessException(
                    ExtPortalResultCode.PORTAL_CATEGORY_IN_USE,
                    "仅帮助文档（DOC）分类支持多级目录树，其他分类须挂在顶层"
            );
        }
        if (selfId != null && Objects.equals(selfId, parentId)) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_CATEGORY_IN_USE, "父分类不能指向自身");
        }
        ExtPortalCategory parent = requireOwnCategory(tenantId, parentId);
        if (!typeEnum.getCode().equals(parent.getEntryType())) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_CATEGORY_IN_USE, "父分类与当前分类所属域不一致");
        }
        // 更新时沿祖先链防循环嵌套检测
        if (selfId != null) {
            Set<Long> visited = new HashSet<>();
            visited.add(selfId);
            Long cursor = parent.getParentId();
            while (cursor != null && cursor > 0L) {
                if (!visited.add(cursor)) {
                    throw new BusinessException(ExtPortalResultCode.PORTAL_CATEGORY_IN_USE, "父分类层级存在循环引用");
                }
                ExtPortalCategory ancestor = categoryMapper.selectOne(
                        Wrappers.<ExtPortalCategory>lambdaQuery()
                                .eq(ExtPortalCategory::getTenantId, tenantId)
                                .eq(ExtPortalCategory::getId, cursor)
                                .last("LIMIT 1")
                );
                cursor = ancestor != null ? ancestor.getParentId() : null;
            }
        }
        return parentId;
    }

    private void assertCategoryCodeUnique(Long tenantId, String entryType, String code, Long excludeId) {
        Long count = categoryMapper.selectCount(
                Wrappers.<ExtPortalCategory>lambdaQuery()
                        .eq(ExtPortalCategory::getTenantId, tenantId)
                        .eq(ExtPortalCategory::getEntryType, entryType)
                        .eq(ExtPortalCategory::getCode, code)
                        .ne(excludeId != null, ExtPortalCategory::getId, excludeId)
        );
        if (count != null && count > 0L) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_CATEGORY_IN_USE, "同域下已存在相同的分类编码: " + code);
        }
    }

    private ExtPortalCategory requireOwnCategory(Long tenantId, Long categoryId) {
        ExtPortalCategory category = categoryMapper.selectOne(
                Wrappers.<ExtPortalCategory>lambdaQuery()
                        .eq(ExtPortalCategory::getTenantId, tenantId)
                        .eq(ExtPortalCategory::getId, categoryId)
                        .last("LIMIT 1")
        );
        if (category == null) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_CATEGORY_IN_USE, "分类不存在");
        }
        return category;
    }

    private List<PortalCategoryVO> buildCategoryTree(List<ExtPortalCategory> rows, String defaultLocale) {
        Map<Long, List<ExtPortalCategory>> childrenMap = new HashMap<>();
        List<ExtPortalCategory> roots = new ArrayList<>();
        Set<Long> idSet = new HashSet<>();
        for (ExtPortalCategory row : rows) {
            idSet.add(row.getId());
        }
        for (ExtPortalCategory row : rows) {
            Long parentId = row.getParentId() != null ? row.getParentId() : 0L;
            if (parentId == 0L || !idSet.contains(parentId)) {
                roots.add(row);
            } else {
                childrenMap.computeIfAbsent(parentId, k -> new ArrayList<>()).add(row);
            }
        }
        List<PortalCategoryVO> result = new ArrayList<>(roots.size());
        for (ExtPortalCategory root : roots) {
            result.add(buildSubtree(root, childrenMap, defaultLocale, new HashSet<>()));
        }
        return result;
    }

    private PortalCategoryVO buildSubtree(
            ExtPortalCategory node,
            Map<Long, List<ExtPortalCategory>> childrenMap,
            String defaultLocale,
            Set<Long> visited
    ) {
        if (!visited.add(node.getId())) {
            return toVO(node, defaultLocale, Collections.emptyList());
        }
        List<ExtPortalCategory> rawChildren = childrenMap.getOrDefault(node.getId(), Collections.emptyList());
        List<PortalCategoryVO> childVos = new ArrayList<>(rawChildren.size());
        for (ExtPortalCategory child : rawChildren) {
            childVos.add(buildSubtree(child, childrenMap, defaultLocale, visited));
        }
        return toVO(node, defaultLocale, childVos);
    }

    private PortalCategoryVO toVO(ExtPortalCategory entity, String defaultLocale, List<PortalCategoryVO> children) {
        Map<String, String> nameI18n = PortalJsonHelper.parseI18nMap(objectMapper, entity.getNameI18nJson());
        Map<String, String> descI18n = PortalJsonHelper.parseI18nMap(objectMapper, entity.getDescI18nJson());
        return PortalCategoryVO.builder()
                .id(entity.getId())
                .entryType(entity.getEntryType())
                .parentId(entity.getParentId())
                .code(entity.getCode())
                .name(PortalJsonHelper.resolveI18nText(nameI18n, defaultLocale, defaultLocale))
                .nameI18n(nameI18n)
                .descI18n(descI18n)
                .sort(entity.getSort())
                .status(entity.getStatus())
                .children(children)
                .updateTime(entity.getUpdateTime())
                .build();
    }

    private static PortalCategoryTypeEnum requireCategoryType(String raw) {
        PortalCategoryTypeEnum type = PortalCategoryTypeEnum.fromCode(raw);
        if (type == null) {
            throw new BusinessException(
                    ExtPortalResultCode.PORTAL_CATEGORY_IN_USE,
                    "不支持的分类域类型: " + raw
            );
        }
        return type;
    }

    private static String validateCategoryCode(String raw) {
        if (!StringUtils.hasText(raw)) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_CATEGORY_IN_USE, "分类编码不能为空");
        }
        String lower = raw.trim().toLowerCase(Locale.ROOT);
        if (!CODE_PATTERN.matcher(lower).matches()) {
            throw new BusinessException(
                    ExtPortalResultCode.PORTAL_CATEGORY_IN_USE,
                    "分类编码须由 1~64 位小写字母、数字、下划线或连字符组成"
            );
        }
        return lower;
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
            throw new BusinessException(ExtPortalResultCode.PORTAL_CATEGORY_IN_USE, label + "至少需填写一种语种文案");
        }
        return result;
    }

    private static int normalizeStatus(Integer status) {
        if (status == null) {
            return 1;
        }
        if (status != 0 && status != 1) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_CATEGORY_IN_USE, "分类状态仅支持 1(启用) 或 0(停用)");
        }
        return status;
    }
}
