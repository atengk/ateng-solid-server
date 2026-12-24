package io.github.atengk.solid.system.service.remote;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.system.api.dto.TenantAuthDTO;
import io.github.atengk.solid.system.api.dto.TenantSummaryDTO;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import io.github.atengk.solid.system.entity.SysTenant;
import io.github.atengk.solid.system.mapper.SysTenantMapper;
import io.github.atengk.solid.system.support.TenantStatusCache;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * 系统管理域租户查询与可用性校验远程服务实现。
 *
 * @author Ateng
 * @since 2026-11-25
 */
@Service
@RequiredArgsConstructor
public class RemoteTenantServiceImpl implements RemoteTenantService {

    private final SysTenantMapper sysTenantMapper;
    private final TenantStatusCache tenantStatusCache;

    @Override
    public TenantAuthDTO getTenantByCode(String tenantCode) {
        if (!StringUtils.hasText(tenantCode)) {
            return null;
        }
        String normalizedCode = tenantCode.trim();
        SysTenant entity = TenantContextHolder.runWithoutTenant(() -> sysTenantMapper.selectOne(
                Wrappers.<SysTenant>lambdaQuery().eq(SysTenant::getTenantCode, normalizedCode)
        ));
        return toAuthDTO(entity);
    }

    @Override
    public TenantAuthDTO getTenantById(Long tenantId) {
        if (tenantId == null) {
            return null;
        }
        return tenantStatusCache.getOrLoad(tenantId, this::loadTenantByIdFromDb);
    }

    @Override
    public boolean isTenantAvailable(Long tenantId) {
        TenantAuthDTO tenant = getTenantById(tenantId);
        return tenant != null && tenant.isAvailableAt(LocalDateTime.now());
    }

    @Override
    public List<Long> listAvailableTenantIds() {
        LocalDateTime now = LocalDateTime.now();
        List<SysTenant> activeTenants = TenantContextHolder.runWithoutTenant(() -> sysTenantMapper.selectList(
                Wrappers.<SysTenant>lambdaQuery()
                        .select(SysTenant::getId)
                        .eq(SysTenant::getStatus, CommonStatusEnum.NORMAL.getCode())
                        .and(w -> w.isNull(SysTenant::getExpireTime).or().gt(SysTenant::getExpireTime, now))
                        .orderByAsc(SysTenant::getId)
        ));
        if (CollectionUtils.isEmpty(activeTenants)) {
            return Collections.emptyList();
        }
        List<Long> tenantIds = activeTenants.stream()
                .map(SysTenant::getId)
                .filter(Objects::nonNull)
                .toList();
        return tenantIds.isEmpty() ? Collections.emptyList() : tenantIds;
    }

    @Override
    public List<TenantSummaryDTO> listAvailableTenants() {
        LocalDateTime now = LocalDateTime.now();
        List<SysTenant> activeTenants = TenantContextHolder.runWithoutTenant(() -> sysTenantMapper.selectList(
                Wrappers.<SysTenant>lambdaQuery()
                        .select(SysTenant::getId, SysTenant::getTenantCode, SysTenant::getTenantName)
                        .eq(SysTenant::getStatus, CommonStatusEnum.NORMAL.getCode())
                        .and(w -> w.isNull(SysTenant::getExpireTime).or().gt(SysTenant::getExpireTime, now))
                        .orderByAsc(SysTenant::getId)
        ));
        if (CollectionUtils.isEmpty(activeTenants)) {
            return Collections.emptyList();
        }
        List<TenantSummaryDTO> summaries = activeTenants.stream()
                .filter(Objects::nonNull)
                .filter(tenant -> tenant.getId() != null)
                .map(tenant -> new TenantSummaryDTO(tenant.getId(), tenant.getTenantCode(), tenant.getTenantName()))
                .toList();
        return summaries.isEmpty() ? Collections.emptyList() : summaries;
    }

    private TenantAuthDTO loadTenantByIdFromDb(Long tenantId) {
        SysTenant entity = TenantContextHolder.runWithoutTenant(() -> sysTenantMapper.selectById(tenantId));
        return toAuthDTO(entity);
    }

    private static TenantAuthDTO toAuthDTO(SysTenant entity) {
        if (entity == null) {
            return null;
        }
        return TenantAuthDTO.builder()
                .tenantId(entity.getId())
                .tenantCode(entity.getTenantCode())
                .tenantName(entity.getTenantName())
                .packageId(entity.getPackageId())
                .expireTime(entity.getExpireTime())
                .status(entity.getStatus())
                .build();
    }
}
