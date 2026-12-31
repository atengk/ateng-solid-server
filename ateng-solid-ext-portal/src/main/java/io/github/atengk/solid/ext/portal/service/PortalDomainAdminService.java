package io.github.atengk.solid.ext.portal.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.spi.audit.AuditDiffService;
import io.github.atengk.solid.ext.portal.cache.PortalSiteCacheService;
import io.github.atengk.solid.ext.portal.entity.ExtPortalSite;
import io.github.atengk.solid.ext.portal.entity.ExtPortalSiteDomain;
import io.github.atengk.solid.ext.portal.enums.ExtPortalResultCode;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalSiteDomainMapper;
import io.github.atengk.solid.ext.portal.properties.SolidExtPortalProperties;
import io.github.atengk.solid.ext.portal.request.PortalDomainCreateRequest;
import io.github.atengk.solid.ext.portal.support.PortalAdminAccessSupport;
import io.github.atengk.solid.ext.portal.support.PortalUrlAndDomainValidator;
import io.github.atengk.solid.ext.portal.vo.PortalDomainVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 门户独立域名治理核心服务（物理删除即时解绑重绑、主域名原子切换、存在他域禁删主域不变量与集群缓存驱逐）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Slf4j
@RequiredArgsConstructor
public class PortalDomainAdminService {

    /**
     * 字段变更审计业务类型：门户域名管理
     */
    public static final String AUDIT_BIZ_TYPE_DOMAIN = "PORTAL_DOMAIN";

    private final ExtPortalSiteDomainMapper domainMapper;
    private final PortalSiteAdminService siteAdminService;
    private final PortalAdminAccessSupport accessSupport;
    private final PortalSiteCacheService cacheService;
    private final SolidExtPortalProperties properties;
    private final ObjectProvider<AuditDiffService> auditDiffServiceProvider;

    /**
     * 查询当前工作租户门户站点的全部绑定域名（主域名优先排序）。
     *
     * @return 域名视图列表
     */
    @Transactional(rollbackFor = Exception.class)
    public List<PortalDomainVO> listDomains() {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalSite site = siteAdminService.getOrInitSiteEntity(tenantId);
        List<ExtPortalSiteDomain> records = domainMapper.selectList(
                Wrappers.<ExtPortalSiteDomain>lambdaQuery()
                        .eq(ExtPortalSiteDomain::getTenantId, tenantId)
                        .eq(ExtPortalSiteDomain::getSiteId, site.getId())
                        .orderByDesc(ExtPortalSiteDomain::getIsPrimary)
                        .orderByAsc(ExtPortalSiteDomain::getId)
        );
        return records.stream().map(PortalDomainAdminService::toVO).toList();
    }

    /**
     * 为当前工作租户站点绑定新域名（首个绑定域名自动设为主域名；显式设为主域时单事务原子翻转原主域）。
     *
     * @param request 新增域名请求
     * @return 新建域名视图
     */
    @Transactional(rollbackFor = Exception.class)
    public PortalDomainVO bindDomain(PortalDomainCreateRequest request) {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalSite site = siteAdminService.getOrInitSiteEntity(tenantId);

        boolean allowLocalTest = properties != null && properties.isAllowLocalTestDomains();
        String normalizedDomain = PortalUrlAndDomainValidator.validateBindableDomain(request.getDomain(), allowLocalTest);

        // 1. 跨租户校验全局域名唯一性（防跨租户抢占同一域名）
        Long occupied = TenantContextHolder.runWithoutTenant(() ->
                domainMapper.selectCount(Wrappers.<ExtPortalSiteDomain>lambdaQuery()
                        .eq(ExtPortalSiteDomain::getDomain, normalizedDomain))
        );
        if (occupied != null && occupied > 0L) {
            throw new BusinessException(
                    ExtPortalResultCode.PORTAL_DOMAIN_INVALID_OR_OCCUPIED,
                    "域名已被绑定，请勿重复添加: " + normalizedDomain
            );
        }

        // 2. 判定是否设为主域名：站点首个域名强制自动为主域名
        Long currentSiteDomainCount = domainMapper.selectCount(
                Wrappers.<ExtPortalSiteDomain>lambdaQuery()
                        .eq(ExtPortalSiteDomain::getTenantId, tenantId)
                        .eq(ExtPortalSiteDomain::getSiteId, site.getId())
        );
        boolean setPrimary = (currentSiteDomainCount == null || currentSiteDomainCount == 0L)
                || Boolean.TRUE.equals(request.getPrimary());
        if (setPrimary) {
            clearExistingPrimaryFlag(tenantId, site.getId());
        }

        ExtPortalSiteDomain entity = new ExtPortalSiteDomain();
        entity.setTenantId(tenantId);
        entity.setSiteId(site.getId());
        entity.setDomain(normalizedDomain);
        entity.setIsPrimary(setPrimary ? 1 : 0);
        entity.setStatus(1);
        entity.setRemark(StringUtils.hasText(request.getRemark()) ? request.getRemark().trim() : null);

        try {
            domainMapper.insert(entity);
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(
                    ExtPortalResultCode.PORTAL_DOMAIN_INVALID_OR_OCCUPIED,
                    "域名已被其他站点绑定: " + normalizedDomain
            );
        }

        if (setPrimary) {
            siteAdminService.syncPrimaryDomainAndBumpVersion(tenantId, site.getId(), normalizedDomain);
        } else {
            siteAdminService.incrementSiteVersion(tenantId, site.getId());
        }
        cacheService.evictDomainAfterCommit(normalizedDomain);
        recordDomainAuditDiff(tenantId, entity, OperateTypeEnum.INSERT, null, toAuditSnapshot(entity));
        return toVO(entity);
    }

    /**
     * 原子切换指定域名为站点权威主域名，同步回写 {@code ext_portal_site.primary_domain} 并递增站点版本号。
     *
     * @param domainId 目标域名主键
     * @return 切换后的域名视图
     */
    @Transactional(rollbackFor = Exception.class)
    public PortalDomainVO setPrimaryDomain(Long domainId) {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalSiteDomain target = requireOwnDomain(tenantId, domainId);
        if (!Integer.valueOf(1).equals(target.getStatus())) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_DOMAIN_INVALID_OR_OCCUPIED, "停用状态的域名不可设为主域名");
        }
        Map<String, Object> before = toAuditSnapshot(target);

        clearExistingPrimaryFlag(tenantId, target.getSiteId());
        target.setIsPrimary(1);
        domainMapper.updateById(target);

        siteAdminService.syncPrimaryDomainAndBumpVersion(tenantId, target.getSiteId(), target.getDomain());
        cacheService.evictDomainAfterCommit(target.getDomain());
        recordDomainAuditDiff(tenantId, target, OperateTypeEnum.UPDATE, before, toAuditSnapshot(target));
        return toVO(target);
    }

    /**
     * 启停指定独立域名（权威主域名不允许在存在其他启用域名时停用或需由运营按需启停并即时驱逐缓存）。
     *
     * @param domainId 目标域名主键
     * @param status   目标状态（1启用 0停用）
     * @return 更新后的域名视图
     */
    @Transactional(rollbackFor = Exception.class)
    public PortalDomainVO updateDomainStatus(Long domainId, Integer status) {
        if (!Integer.valueOf(0).equals(status) && !Integer.valueOf(1).equals(status)) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_DOMAIN_INVALID_OR_OCCUPIED, "域名状态仅支持 1(启用) 或 0(停用)");
        }
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalSiteDomain target = requireOwnDomain(tenantId, domainId);
        Map<String, Object> before = toAuditSnapshot(target);

        target.setStatus(status);
        domainMapper.updateById(target);
        siteAdminService.incrementSiteVersion(tenantId, target.getSiteId());
        cacheService.evictDomainAfterCommit(target.getDomain());
        recordDomainAuditDiff(tenantId, target, OperateTypeEnum.UPDATE, before, toAuditSnapshot(target));
        return toVO(target);
    }

    /**
     * 物理删除独立域名；若删除目标为当前主域名且站点仍存在其他域名则拒绝并抛 {@code 131006}。
     *
     * @param domainId 待解绑域名主键
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteDomain(Long domainId) {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalSiteDomain target = requireOwnDomain(tenantId, domainId);

        if (Integer.valueOf(1).equals(target.getIsPrimary())) {
            Long otherCount = domainMapper.selectCount(
                    Wrappers.<ExtPortalSiteDomain>lambdaQuery()
                            .eq(ExtPortalSiteDomain::getTenantId, tenantId)
                            .eq(ExtPortalSiteDomain::getSiteId, target.getSiteId())
                            .ne(ExtPortalSiteDomain::getId, target.getId())
            );
            if (otherCount != null && otherCount > 0L) {
                throw new BusinessException(ExtPortalResultCode.PORTAL_PRIMARY_DOMAIN_DELETE_FORBIDDEN);
            }
        }

        Map<String, Object> before = toAuditSnapshot(target);
        domainMapper.deleteById(target.getId());

        if (Integer.valueOf(1).equals(target.getIsPrimary())) {
            siteAdminService.syncPrimaryDomainAndBumpVersion(tenantId, target.getSiteId(), null);
        } else {
            siteAdminService.incrementSiteVersion(tenantId, target.getSiteId());
        }
        cacheService.evictDomainAfterCommit(target.getDomain());
        recordDomainAuditDiff(tenantId, target, OperateTypeEnum.DELETE, before, null);
    }

    private void clearExistingPrimaryFlag(Long tenantId, Long siteId) {
        domainMapper.update(null, Wrappers.<ExtPortalSiteDomain>lambdaUpdate()
                .eq(ExtPortalSiteDomain::getTenantId, tenantId)
                .eq(ExtPortalSiteDomain::getSiteId, siteId)
                .eq(ExtPortalSiteDomain::getIsPrimary, 1)
                .set(ExtPortalSiteDomain::getIsPrimary, 0));
    }

    private ExtPortalSiteDomain requireOwnDomain(Long tenantId, Long domainId) {
        ExtPortalSiteDomain entity = domainMapper.selectOne(
                Wrappers.<ExtPortalSiteDomain>lambdaQuery()
                        .eq(ExtPortalSiteDomain::getTenantId, tenantId)
                        .eq(ExtPortalSiteDomain::getId, domainId)
                        .last("LIMIT 1")
        );
        if (entity == null) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_DOMAIN_INVALID_OR_OCCUPIED, "域名绑定记录不存在");
        }
        return entity;
    }

    private void recordDomainAuditDiff(
            Long tenantId,
            ExtPortalSiteDomain entity,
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
                        AUDIT_BIZ_TYPE_DOMAIN,
                        "门户域名绑定",
                        String.valueOf(entity.getId()),
                        entity.getDomain(),
                        operateType,
                        before,
                        after,
                        Collections.singletonMap("tenantIdOverride", tenantId)
                );
            } catch (RuntimeException ex) {
                log.warn("记录门户域名字段变更审计失败（已忽略保留主事务）: domain={}, msg={}", entity.getDomain(), ex.getMessage());
            }
        });
    }

    private static Map<String, Object> toAuditSnapshot(ExtPortalSiteDomain entity) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("domain", entity.getDomain());
        map.put("isPrimary", entity.getIsPrimary());
        map.put("status", entity.getStatus());
        map.put("remark", entity.getRemark());
        return map;
    }

    private static PortalDomainVO toVO(ExtPortalSiteDomain entity) {
        return PortalDomainVO.builder()
                .id(entity.getId())
                .siteId(entity.getSiteId())
                .domain(entity.getDomain())
                .primary(Integer.valueOf(1).equals(entity.getIsPrimary()))
                .status(entity.getStatus())
                .remark(entity.getRemark())
                .createTime(entity.getCreateTime())
                .updateTime(entity.getUpdateTime())
                .build();
    }
}
