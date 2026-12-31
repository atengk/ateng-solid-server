package io.github.atengk.solid.ext.portal.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.portal.entity.ExtPortalNav;
import io.github.atengk.solid.ext.portal.entity.ExtPortalSite;
import io.github.atengk.solid.ext.portal.enums.ExtPortalResultCode;
import io.github.atengk.solid.ext.portal.enums.PortalNavLinkTypeEnum;
import io.github.atengk.solid.ext.portal.enums.PortalNavPositionEnum;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalNavMapper;
import io.github.atengk.solid.ext.portal.request.PortalNavReorderRequest;
import io.github.atengk.solid.ext.portal.request.PortalNavSaveRequest;
import io.github.atengk.solid.ext.portal.support.PortalAdminAccessSupport;
import io.github.atengk.solid.ext.portal.support.PortalJsonHelper;
import io.github.atengk.solid.ext.portal.support.PortalUrlAndDomainValidator;
import io.github.atengk.solid.ext.portal.vo.PortalNavVO;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 门户页头与页脚两级导航树管理核心服务（物理删除防残影、限最多 2 级层级与全站 URL 安全协议校验）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@RequiredArgsConstructor
public class PortalNavAdminService {

    private final ExtPortalNavMapper navMapper;
    private final PortalSiteAdminService siteAdminService;
    private final PortalAdminAccessSupport accessSupport;
    private final ObjectMapper objectMapper;

    /**
     * 查询当前工作租户门户站点的导航树（按位置过滤或返回全部位置的两级树）。
     *
     * @param position 可选导航位置（{@code HEADER} / {@code FOOTER}，为空返回全部）
     * @return 两级导航树视图列表
     */
    @Transactional(rollbackFor = Exception.class)
    public List<PortalNavVO> listNavTree(String position) {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalSite site = siteAdminService.getOrInitSiteEntity(tenantId);

        String normalizedPos = null;
        if (StringUtils.hasText(position)) {
            PortalNavPositionEnum parsedPos = PortalNavPositionEnum.fromCode(position);
            if (parsedPos == null) {
                throw new BusinessException(ExtPortalResultCode.PORTAL_NAV_CONSTRAINT_VIOLATED, "导航位置仅支持 HEADER 或 FOOTER");
            }
            normalizedPos = parsedPos.getCode();
        }

        List<ExtPortalNav> rows = navMapper.selectList(
                Wrappers.<ExtPortalNav>lambdaQuery()
                        .eq(ExtPortalNav::getTenantId, tenantId)
                        .eq(ExtPortalNav::getSiteId, site.getId())
                        .eq(normalizedPos != null, ExtPortalNav::getPosition, normalizedPos)
                        .orderByAsc(ExtPortalNav::getSort)
                        .orderByAsc(ExtPortalNav::getId)
        );
        String defaultLocale = StringUtils.hasText(site.getDefaultLocale()) ? site.getDefaultLocale() : "zh-CN";
        return buildTwoLevelTree(rows, defaultLocale, defaultLocale, true);
    }

    /**
     * 新增导航节点并递增站点版本号。
     *
     * @param request 导航保存参数
     * @return 新增后的导航节点视图
     */
    @Transactional(rollbackFor = Exception.class)
    public PortalNavVO createNav(PortalNavSaveRequest request) {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalSite site = siteAdminService.getOrInitSiteEntity(tenantId);

        ValidatedNav validated = validateNavRequest(tenantId, site.getId(), null, request);
        ExtPortalNav entity = new ExtPortalNav();
        entity.setTenantId(tenantId);
        entity.setSiteId(site.getId());
        applyValidatedFields(entity, validated);
        navMapper.insert(entity);

        siteAdminService.incrementSiteVersion(tenantId, site.getId());
        String defaultLocale = StringUtils.hasText(site.getDefaultLocale()) ? site.getDefaultLocale() : "zh-CN";
        return toSingleVO(entity, defaultLocale, defaultLocale, true, Collections.emptyList());
    }

    /**
     * 编辑既有导航节点（若自身已有子节点则禁止降级为二级节点或切换位置）并递增站点版本号。
     *
     * @param navId   导航主键
     * @param request 导航保存参数
     * @return 更新后的导航节点视图
     */
    @Transactional(rollbackFor = Exception.class)
    public PortalNavVO updateNav(Long navId, PortalNavSaveRequest request) {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalNav existing = requireOwnNav(tenantId, navId);
        ExtPortalSite site = siteAdminService.getOrInitSiteEntity(tenantId);

        ValidatedNav validated = validateNavRequest(tenantId, existing.getSiteId(), existing, request);
        applyValidatedFields(existing, validated);
        navMapper.updateById(existing);

        siteAdminService.incrementSiteVersion(tenantId, existing.getSiteId());
        String defaultLocale = StringUtils.hasText(site.getDefaultLocale()) ? site.getDefaultLocale() : "zh-CN";
        return toSingleVO(existing, defaultLocale, defaultLocale, true, Collections.emptyList());
    }

    /**
     * 批量调整当前租户导航排序号并递增站点版本号。
     *
     * @param request 批量排序请求
     */
    @Transactional(rollbackFor = Exception.class)
    public void reorderNavs(PortalNavReorderRequest request) {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalSite site = siteAdminService.getOrInitSiteEntity(tenantId);

        List<Long> ids = request.getItems().stream()
                .map(PortalNavReorderRequest.ReorderItem::getId)
                .distinct()
                .toList();
        List<ExtPortalNav> existingList = navMapper.selectList(
                Wrappers.<ExtPortalNav>lambdaQuery()
                        .eq(ExtPortalNav::getTenantId, tenantId)
                        .eq(ExtPortalNav::getSiteId, site.getId())
                        .in(ExtPortalNav::getId, ids)
        );
        if (existingList.size() != ids.size()) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_NAV_CONSTRAINT_VIOLATED, "包含不存在或非本租户的导航节点");
        }
        Map<Long, Integer> sortById = new LinkedHashMap<>();
        for (PortalNavReorderRequest.ReorderItem item : request.getItems()) {
            sortById.put(item.getId(), item.getSort());
        }
        for (ExtPortalNav nav : existingList) {
            Integer newSort = sortById.get(nav.getId());
            if (newSort != null && !Objects.equals(nav.getSort(), newSort)) {
                nav.setSort(newSort);
                navMapper.updateById(nav);
            }
        }
        siteAdminService.incrementSiteVersion(tenantId, site.getId());
    }

    /**
     * 物理删除导航节点；若该节点下仍存在子节点则拦截并抛 {@code 131023}。
     *
     * @param navId 待删除导航主键
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteNav(Long navId) {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalNav target = requireOwnNav(tenantId, navId);

        Long childCount = navMapper.selectCount(
                Wrappers.<ExtPortalNav>lambdaQuery()
                        .eq(ExtPortalNav::getTenantId, tenantId)
                        .eq(ExtPortalNav::getSiteId, target.getSiteId())
                        .eq(ExtPortalNav::getParentId, target.getId())
        );
        if (childCount != null && childCount > 0L) {
            throw new BusinessException(
                    ExtPortalResultCode.PORTAL_NAV_CONSTRAINT_VIOLATED,
                    "导航节点下仍存在子节点，请先删除全部子节点"
            );
        }
        navMapper.deleteById(target.getId());
        siteAdminService.incrementSiteVersion(tenantId, target.getSiteId());
    }

    /**
     * 将同站点平铺导航列表装配为两级树结构（供管理端与公开引导接口复用，零 N+1 查询）。
     *
     * @param rows            已按 {@code sort ASC, id ASC} 排序的导航平铺集合
     * @param targetLocale    当前目标语种
     * @param defaultLocale   站点默认语种
     * @param includeFullI18n 是否附带完整 {@code titleI18n} 字典（管理端为 {@code true}，公开端为 {@code false}）
     * @return 两级导航树
     */
    public List<PortalNavVO> buildTwoLevelTree(
            List<ExtPortalNav> rows,
            String targetLocale,
            String defaultLocale,
            boolean includeFullI18n
    ) {
        if (CollectionUtils.isEmpty(rows)) {
            return Collections.emptyList();
        }
        Map<Long, List<ExtPortalNav>> childrenByParent = new LinkedHashMap<>();
        List<ExtPortalNav> roots = new ArrayList<>();
        for (ExtPortalNav row : rows) {
            long pid = row.getParentId() != null ? row.getParentId() : 0L;
            if (pid == 0L) {
                roots.add(row);
            } else {
                childrenByParent.computeIfAbsent(pid, k -> new ArrayList<>()).add(row);
            }
        }
        List<PortalNavVO> tree = new ArrayList<>(roots.size());
        for (ExtPortalNav root : roots) {
            List<ExtPortalNav> subRows = childrenByParent.getOrDefault(root.getId(), Collections.emptyList());
            List<PortalNavVO> children = subRows.stream()
                    .map(child -> toSingleVO(child, targetLocale, defaultLocale, includeFullI18n, Collections.emptyList()))
                    .toList();
            tree.add(toSingleVO(root, targetLocale, defaultLocale, includeFullI18n, children));
        }
        return tree;
    }

    private ValidatedNav validateNavRequest(
            Long tenantId,
            Long siteId,
            ExtPortalNav existing,
            PortalNavSaveRequest request
    ) {
        PortalNavPositionEnum position = PortalNavPositionEnum.fromCode(request.getPosition());
        if (position == null) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_NAV_CONSTRAINT_VIOLATED, "导航位置仅支持 HEADER 或 FOOTER");
        }
        PortalNavLinkTypeEnum linkType = PortalNavLinkTypeEnum.fromCode(request.getLinkType());
        if (linkType == null) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_NAV_CONSTRAINT_VIOLATED, "链接类型仅支持 INTERNAL、EXTERNAL 或 GROUP");
        }

        long parentId = request.getParentId() != null && request.getParentId() > 0L ? request.getParentId() : 0L;
        if (existing != null && parentId == existing.getId()) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_NAV_CONSTRAINT_VIOLATED, "导航节点不能将自身设为父节点");
        }
        if (existing != null) {
            Long childCount = navMapper.selectCount(
                    Wrappers.<ExtPortalNav>lambdaQuery()
                            .eq(ExtPortalNav::getTenantId, tenantId)
                            .eq(ExtPortalNav::getSiteId, siteId)
                            .eq(ExtPortalNav::getParentId, existing.getId())
            );
            if (childCount != null && childCount > 0L) {
                if (parentId > 0L) {
                    throw new BusinessException(
                            ExtPortalResultCode.PORTAL_NAV_CONSTRAINT_VIOLATED,
                            "已包含子节点的导航不可降级为二级节点（导航最多支持两级）"
                    );
                }
                if (!position.getCode().equals(existing.getPosition())) {
                    throw new BusinessException(
                            ExtPortalResultCode.PORTAL_NAV_CONSTRAINT_VIOLATED,
                            "已包含子节点的导航不可直接切换导航位置"
                    );
                }
            }
        }
        if (parentId > 0L) {
            ExtPortalNav parent = navMapper.selectOne(
                    Wrappers.<ExtPortalNav>lambdaQuery()
                            .eq(ExtPortalNav::getTenantId, tenantId)
                            .eq(ExtPortalNav::getSiteId, siteId)
                            .eq(ExtPortalNav::getId, parentId)
                            .last("LIMIT 1")
            );
            if (parent == null) {
                throw new BusinessException(ExtPortalResultCode.PORTAL_NAV_CONSTRAINT_VIOLATED, "所选父导航节点不存在");
            }
            if (!position.getCode().equals(parent.getPosition())) {
                throw new BusinessException(ExtPortalResultCode.PORTAL_NAV_CONSTRAINT_VIOLATED, "子导航位置必须与父导航保持一致");
            }
            if (parent.getParentId() != null && parent.getParentId() > 0L) {
                throw new BusinessException(ExtPortalResultCode.PORTAL_NAV_CONSTRAINT_VIOLATED, "门户导航最多仅支持两级层级");
            }
        }

        // 校验并规范化多语标题字典
        Map<String, String> cleanTitles = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : request.getTitleI18n().entrySet()) {
            if (StringUtils.hasText(entry.getKey()) && StringUtils.hasText(entry.getValue())) {
                String locale = PortalUrlAndDomainValidator.validateLocaleCode(entry.getKey());
                cleanTitles.put(locale, entry.getValue().trim());
            }
        }
        if (cleanTitles.isEmpty()) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_NAV_CONSTRAINT_VIOLATED, "至少须提供一个非空语种的导航标题");
        }

        // 按链接类型执行全站 URL 安全协议白名单校验
        String safeUrl = switch (linkType) {
            case GROUP -> null;
            case INTERNAL -> {
                String url = PortalUrlAndDomainValidator.validateSafeLinkUrl(request.getLinkUrl(), true, true, "站内导航链接");
                if (!url.startsWith("/")) {
                    throw new BusinessException(ExtPortalResultCode.PORTAL_URL_POLICY_VIOLATED, "INTERNAL 类型导航必须以 '/' 开头");
                }
                yield url;
            }
            case EXTERNAL -> PortalUrlAndDomainValidator.validateSafeLinkUrl(request.getLinkUrl(), false, true, "外部导航链接");
        };

        return new ValidatedNav(
                position.getCode(),
                parentId,
                PortalJsonHelper.toJson(objectMapper, cleanTitles),
                linkType.getCode(),
                safeUrl,
                Boolean.TRUE.equals(request.getOpenNewTab()) ? 1 : 0,
                request.getSort() != null ? request.getSort() : 0,
                request.getVisible() == null || request.getVisible() ? 1 : 0
        );
    }

    private static void applyValidatedFields(ExtPortalNav entity, ValidatedNav validated) {
        entity.setPosition(validated.position());
        entity.setParentId(validated.parentId());
        entity.setTitleI18nJson(validated.titleI18nJson());
        entity.setLinkType(validated.linkType());
        entity.setLinkUrl(validated.linkUrl());
        entity.setOpenNewTab(validated.openNewTab());
        entity.setSort(validated.sort());
        entity.setVisible(validated.visible());
    }

    private ExtPortalNav requireOwnNav(Long tenantId, Long navId) {
        ExtPortalNav nav = navMapper.selectOne(
                Wrappers.<ExtPortalNav>lambdaQuery()
                        .eq(ExtPortalNav::getTenantId, tenantId)
                        .eq(ExtPortalNav::getId, navId)
                        .last("LIMIT 1")
        );
        if (nav == null) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_NAV_CONSTRAINT_VIOLATED, "导航节点不存在");
        }
        return nav;
    }

    private PortalNavVO toSingleVO(
            ExtPortalNav entity,
            String targetLocale,
            String defaultLocale,
            boolean includeFullI18n,
            List<PortalNavVO> children
    ) {
        Map<String, String> titleMap = PortalJsonHelper.parseI18nMap(objectMapper, entity.getTitleI18nJson());
        return PortalNavVO.builder()
                .id(entity.getId())
                .parentId(entity.getParentId())
                .position(entity.getPosition())
                .title(PortalJsonHelper.resolveI18nText(titleMap, targetLocale, defaultLocale))
                .titleI18n(includeFullI18n ? titleMap : null)
                .linkType(entity.getLinkType())
                .linkUrl(entity.getLinkUrl())
                .openNewTab(Integer.valueOf(1).equals(entity.getOpenNewTab()))
                .sort(entity.getSort())
                .visible(Integer.valueOf(1).equals(entity.getVisible()))
                .children(children)
                .build();
    }

    private record ValidatedNav(
            String position,
            Long parentId,
            String titleI18nJson,
            String linkType,
            String linkUrl,
            Integer openNewTab,
            Integer sort,
            Integer visible
    ) {
    }
}
