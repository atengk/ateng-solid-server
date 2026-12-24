package io.github.atengk.solid.ext.mall.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.mall.entity.ExtMallAddress;
import io.github.atengk.solid.ext.mall.enums.ExtMallResultCode;
import io.github.atengk.solid.ext.mall.mapper.ExtMallAddressMapper;
import io.github.atengk.solid.ext.mall.properties.SolidExtMallProperties;
import io.github.atengk.solid.ext.mall.request.MallAddressSaveRequest;
import io.github.atengk.solid.ext.mall.support.MallPhoneCryptoSupport;
import io.github.atengk.solid.ext.mall.support.MallTenantGuardSupport;
import io.github.atengk.solid.ext.mall.vo.MallAddressVO;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;

/**
 * C 端会员收货地址业务服务（强校归属防 IDOR、上限 20 条、首条自动默认与切换互斥）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@RequiredArgsConstructor
public class MallAddressService {

    private final ExtMallAddressMapper addressMapper;
    private final MallTenantGuardSupport tenantGuardSupport;
    private final SolidExtMallProperties properties;
    private final TransactionTemplate transactionTemplate;

    /**
     * 查询当前会员收货地址列表（本人编辑返回明文手机号）。
     *
     * @param tenantId 所属租户主键
     * @param memberId 当前会员主键
     * @return 地址列表
     */
    public List<MallAddressVO> listAddresses(long tenantId, long memberId) {
        tenantGuardSupport.assertTenantAvailableAndDoublePackageGranted(tenantId);
        List<ExtMallAddress> rows = TenantContextHolder.runWithTenant(tenantId, () -> addressMapper.selectList(
                Wrappers.<ExtMallAddress>lambdaQuery()
                        .eq(ExtMallAddress::getTenantId, tenantId)
                        .eq(ExtMallAddress::getMemberId, memberId)
                        .orderByDesc(ExtMallAddress::getIsDefault)
                        .orderByDesc(ExtMallAddress::getUpdateTime)
                        .orderByDesc(ExtMallAddress::getId)
        ));
        if (CollectionUtils.isEmpty(rows)) {
            return Collections.emptyList();
        }
        return rows.stream().map(this::toVO).toList();
    }

    /**
     * 新增本人收货地址（上限 20 条，首条自动设为默认）。
     *
     * @param tenantId 所属租户主键
     * @param memberId 当前会员主键
     * @param request  新增参数
     * @return 新增后的地址视图
     */
    public MallAddressVO createAddress(long tenantId, long memberId, MallAddressSaveRequest request) {
        tenantGuardSupport.assertTenantAvailableAndDoublePackageGranted(tenantId);
        String phone = MallPhoneCryptoSupport.requireValidPhone(request.getReceiverPhone());
        int maxAddresses = maxAddresses();
        return executeInTransaction(() -> TenantContextHolder.runWithTenant(tenantId, () -> {
            Long existingCount = addressMapper.selectCount(
                    Wrappers.<ExtMallAddress>lambdaQuery()
                            .eq(ExtMallAddress::getTenantId, tenantId)
                            .eq(ExtMallAddress::getMemberId, memberId)
            );
            long count = existingCount != null ? existingCount : 0L;
            if (count >= maxAddresses) {
                throw new BusinessException(ExtMallResultCode.ADDRESS_LIMIT_EXCEEDED);
            }
            int isDefault = (count == 0L || Integer.valueOf(1).equals(request.getIsDefault())) ? 1 : 0;
            if (isDefault == 1 && count > 0L) {
                clearDefaultFlags(tenantId, memberId, null);
            }
            ExtMallAddress entity = new ExtMallAddress();
            entity.setTenantId(tenantId);
            entity.setMemberId(memberId);
            applyFields(entity, request, phone);
            entity.setIsDefault(isDefault);
            addressMapper.insert(entity);
            return toVO(entity);
        }));
    }

    /**
     * 编辑本人收货地址（强校归属防越权）。
     *
     * @param tenantId 所属租户主键
     * @param memberId 当前会员主键
     * @param id       地址主键
     * @param request  编辑参数
     * @return 更新后的地址视图
     */
    public MallAddressVO updateAddress(long tenantId, long memberId, Long id, MallAddressSaveRequest request) {
        tenantGuardSupport.assertTenantAvailableAndDoublePackageGranted(tenantId);
        String phone = MallPhoneCryptoSupport.requireValidPhone(request.getReceiverPhone());
        return executeInTransaction(() -> TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtMallAddress entity = requireOwnAddress(tenantId, memberId, id);
            if (Integer.valueOf(1).equals(request.getIsDefault())) {
                clearDefaultFlags(tenantId, memberId, id);
                entity.setIsDefault(1);
            } else if (Integer.valueOf(0).equals(request.getIsDefault())) {
                entity.setIsDefault(0);
            }
            applyFields(entity, request, phone);
            addressMapper.updateById(entity);
            return toVO(entity);
        }));
    }

    /**
     * 将指定收货地址设为默认（同事务互斥清除其他默认标记）。
     *
     * @param tenantId 所属租户主键
     * @param memberId 当前会员主键
     * @param id       地址主键
     * @return 更新后的地址视图
     */
    public MallAddressVO setDefault(long tenantId, long memberId, Long id) {
        tenantGuardSupport.assertTenantAvailableAndDoublePackageGranted(tenantId);
        return executeInTransaction(() -> TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtMallAddress entity = requireOwnAddress(tenantId, memberId, id);
            clearDefaultFlags(tenantId, memberId, id);
            entity.setIsDefault(1);
            addressMapper.updateById(entity);
            return toVO(entity);
        }));
    }

    /**
     * 逻辑删除本人收货地址（删除默认地址不报错）。
     *
     * @param tenantId 所属租户主键
     * @param memberId 当前会员主键
     * @param id       地址主键
     */
    public void deleteAddress(long tenantId, long memberId, Long id) {
        tenantGuardSupport.assertTenantAvailableAndDoublePackageGranted(tenantId);
        TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtMallAddress entity = requireOwnAddress(tenantId, memberId, id);
            addressMapper.deleteById(entity.getId());
        });
    }

    private ExtMallAddress requireOwnAddress(long tenantId, long memberId, Long id) {
        ExtMallAddress entity = addressMapper.selectOne(
                Wrappers.<ExtMallAddress>lambdaQuery()
                        .eq(ExtMallAddress::getTenantId, tenantId)
                        .eq(ExtMallAddress::getMemberId, memberId)
                        .eq(ExtMallAddress::getId, id)
        );
        if (entity == null) {
            throw new BusinessException(ExtMallResultCode.ADDRESS_NOT_FOUND);
        }
        return entity;
    }

    private void clearDefaultFlags(long tenantId, long memberId, Long excludeId) {
        var wrapper = Wrappers.<ExtMallAddress>lambdaUpdate()
                .eq(ExtMallAddress::getTenantId, tenantId)
                .eq(ExtMallAddress::getMemberId, memberId)
                .eq(ExtMallAddress::getIsDefault, 1)
                .set(ExtMallAddress::getIsDefault, 0);
        if (excludeId != null) {
            wrapper.ne(ExtMallAddress::getId, excludeId);
        }
        addressMapper.update(null, wrapper);
    }

    private static void applyFields(ExtMallAddress entity, MallAddressSaveRequest request, String normalizedPhone) {
        entity.setReceiverName(request.getReceiverName().trim());
        entity.setReceiverPhone(normalizedPhone);
        entity.setProvinceName(request.getProvinceName().trim());
        entity.setProvinceCode(trimToNull(request.getProvinceCode()));
        entity.setCityName(request.getCityName().trim());
        entity.setCityCode(trimToNull(request.getCityCode()));
        entity.setDistrictName(request.getDistrictName().trim());
        entity.setDistrictCode(trimToNull(request.getDistrictCode()));
        entity.setDetailAddress(request.getDetailAddress().trim());
    }

    private MallAddressVO toVO(ExtMallAddress entity) {
        return MallAddressVO.builder()
                .id(entity.getId())
                .receiverName(entity.getReceiverName())
                .receiverPhone(entity.getReceiverPhone())
                .provinceName(entity.getProvinceName())
                .provinceCode(entity.getProvinceCode())
                .cityName(entity.getCityName())
                .cityCode(entity.getCityCode())
                .districtName(entity.getDistrictName())
                .districtCode(entity.getDistrictCode())
                .detailAddress(entity.getDetailAddress())
                .isDefault(entity.getIsDefault())
                .build();
    }

    private <T> T executeInTransaction(Supplier<T> action) {
        if (transactionTemplate == null) {
            return action.get();
        }
        return transactionTemplate.execute(status -> action.get());
    }

    private int maxAddresses() {
        return properties != null && properties.getLimits() != null
                ? properties.getLimits().getMaxAddresses()
                : 20;
    }

    private static String trimToNull(String raw) {
        return StringUtils.hasText(raw) ? raw.trim() : null;
    }
}
