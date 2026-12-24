package io.github.atengk.solid.ext.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.ext.mall.entity.ExtMallBanner;
import io.github.atengk.solid.ext.mall.entity.ExtMallCategory;
import io.github.atengk.solid.ext.mall.entity.ExtMallSpu;
import io.github.atengk.solid.ext.mall.enums.ExtMallResultCode;
import io.github.atengk.solid.ext.mall.enums.MallBannerLinkType;
import io.github.atengk.solid.ext.mall.mapper.ExtMallBannerMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallCategoryMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallSpuMapper;
import io.github.atengk.solid.ext.mall.request.MallBannerPageQuery;
import io.github.atengk.solid.ext.mall.request.MallBannerSaveRequest;
import io.github.atengk.solid.ext.mall.request.MallStatusUpdateRequest;
import io.github.atengk.solid.ext.mall.support.MallMediaStorageHelper;
import io.github.atengk.solid.ext.mall.support.MallMediaUrlResolver;
import io.github.atengk.solid.ext.mall.support.MallTenantGuardSupport;
import io.github.atengk.solid.ext.mall.vo.MallBannerVO;
import lombok.RequiredArgsConstructor;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.List;

/**
 * 后台首页轮播配置管理服务（强制站内白名单跳转目标归属与零预签名 URL 落盘校验）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@RequiredArgsConstructor
public class MallBannerAdminService {

    private final ExtMallBannerMapper bannerMapper;
    private final ExtMallSpuMapper spuMapper;
    private final ExtMallCategoryMapper categoryMapper;
    private final MallTenantGuardSupport tenantGuardSupport;
    private final MallMediaStorageHelper mediaStorageHelper;
    private final MallMediaUrlResolver mediaUrlResolver;

    /**
     * 分页查询当前租户首页轮播配置。
     *
     * @param query 分页与筛选参数
     * @return 标准分页结果
     */
    public PageResult<MallBannerVO> pageBanners(MallBannerPageQuery query) {
        long tenantId = tenantGuardSupport.resolveAdminTenantId();
        LambdaQueryWrapper<ExtMallBanner> wrapper = Wrappers.<ExtMallBanner>lambdaQuery()
                .eq(ExtMallBanner::getTenantId, tenantId)
                .orderByAsc(ExtMallBanner::getSort)
                .orderByDesc(ExtMallBanner::getId);
        if (query != null) {
            if (StringUtils.hasText(query.getTitle())) {
                wrapper.like(ExtMallBanner::getTitle, query.getTitle().trim());
            }
            if (StringUtils.hasText(query.getLinkType())) {
                MallBannerLinkType linkType = MallBannerLinkType.fromCode(query.getLinkType());
                if (linkType != null) {
                    wrapper.eq(ExtMallBanner::getLinkType, linkType.getCode());
                } else {
                    wrapper.eq(ExtMallBanner::getLinkType, query.getLinkType().trim());
                }
            }
            if (query.getStatus() != null) {
                wrapper.eq(ExtMallBanner::getStatus, query.getStatus());
            }
        }
        long pageNum = query != null ? query.safeCurrent() : 1L;
        long pageSize = query != null ? query.safeSize() : 10L;
        Page<ExtMallBanner> page = TenantContextHolder.runWithTenant(
                tenantId,
                () -> bannerMapper.selectPage(new Page<>(pageNum, pageSize), wrapper)
        );
        List<MallBannerVO> records = CollectionUtils.isEmpty(page.getRecords())
                ? Collections.emptyList()
                : page.getRecords().stream().map(this::toVO).toList();
        return PageResult.of(records, page.getTotal(), pageNum, pageSize);
    }

    /**
     * 新增首页轮播配置。
     *
     * @param request 新增参数
     * @return 新增后的视图
     */
    public MallBannerVO createBanner(MallBannerSaveRequest request) {
        long tenantId = tenantGuardSupport.resolveAdminTenantId();
        String imageKey = mediaStorageHelper.validatePersistablePublicMediaKey(
                tenantId, request.getImageUrl(), true, "轮播图片"
        );
        ValidatedTarget target = validateLinkTarget(tenantId, request.getLinkType(), request.getLinkTarget());
        ExtMallBanner entity = new ExtMallBanner();
        entity.setTenantId(tenantId);
        entity.setTitle(request.getTitle().trim());
        entity.setImageUrl(imageKey);
        entity.setLinkType(target.linkType().getCode());
        entity.setLinkTarget(target.linkTarget());
        entity.setSort(request.getSort() != null ? request.getSort() : 0);
        entity.setStatus(request.getStatus() != null ? request.getStatus() : CommonStatusEnum.NORMAL.getCode());
        TenantContextHolder.runWithTenant(tenantId, () -> bannerMapper.insert(entity));
        return toVO(entity);
    }

    /**
     * 编辑首页轮播配置。
     *
     * @param id      轮播主键
     * @param request 编辑参数
     * @return 更新后的视图
     */
    public MallBannerVO updateBanner(Long id, MallBannerSaveRequest request) {
        long tenantId = tenantGuardSupport.resolveAdminTenantId();
        ExtMallBanner entity = requireBanner(tenantId, id);
        String imageKey = mediaStorageHelper.validatePersistablePublicMediaKey(
                tenantId, request.getImageUrl(), true, "轮播图片"
        );
        ValidatedTarget target = validateLinkTarget(tenantId, request.getLinkType(), request.getLinkTarget());
        entity.setTitle(request.getTitle().trim());
        entity.setImageUrl(imageKey);
        entity.setLinkType(target.linkType().getCode());
        entity.setLinkTarget(target.linkTarget());
        if (request.getSort() != null) {
            entity.setSort(request.getSort());
        }
        if (request.getStatus() != null) {
            entity.setStatus(request.getStatus());
        }
        TenantContextHolder.runWithTenant(tenantId, () -> bannerMapper.updateById(entity));
        return toVO(entity);
    }

    /**
     * 切换首页轮播启停状态。
     *
     * @param id      轮播主键
     * @param request 状态更新请求
     * @return 更新后的视图
     */
    public MallBannerVO updateBannerStatus(Long id, MallStatusUpdateRequest request) {
        long tenantId = tenantGuardSupport.resolveAdminTenantId();
        ExtMallBanner entity = requireBanner(tenantId, id);
        entity.setStatus(request.getStatus());
        TenantContextHolder.runWithTenant(tenantId, () -> bannerMapper.updateById(entity));
        return toVO(entity);
    }

    /**
     * 逻辑删除首页轮播配置。
     *
     * @param id 轮播主键
     */
    public void deleteBanner(Long id) {
        long tenantId = tenantGuardSupport.resolveAdminTenantId();
        ExtMallBanner entity = requireBanner(tenantId, id);
        TenantContextHolder.runWithTenant(tenantId, () -> bannerMapper.deleteById(entity.getId()));
    }

    private ExtMallBanner requireBanner(long tenantId, Long id) {
        ExtMallBanner entity = TenantContextHolder.runWithTenant(tenantId, () -> bannerMapper.selectOne(
                Wrappers.<ExtMallBanner>lambdaQuery()
                        .eq(ExtMallBanner::getTenantId, tenantId)
                        .eq(ExtMallBanner::getId, id)
        ));
        if (entity == null) {
            throw new BusinessException(ExtMallResultCode.BANNER_NOT_FOUND);
        }
        return entity;
    }

    private ValidatedTarget validateLinkTarget(long tenantId, String rawLinkType, String rawLinkTarget) {
        MallBannerLinkType linkType = MallBannerLinkType.fromCode(rawLinkType);
        if (linkType == null) {
            throw new BusinessException(ExtMallResultCode.BANNER_TARGET_INVALID);
        }
        if (linkType == MallBannerLinkType.NONE) {
            return new ValidatedTarget(MallBannerLinkType.NONE, null);
        }
        if (!StringUtils.hasText(rawLinkTarget)) {
            throw new BusinessException(ExtMallResultCode.BANNER_TARGET_INVALID);
        }
        long targetId;
        try {
            targetId = Long.parseLong(rawLinkTarget.trim());
        } catch (NumberFormatException ex) {
            throw new BusinessException(ExtMallResultCode.BANNER_TARGET_INVALID);
        }
        if (linkType == MallBannerLinkType.PRODUCT) {
            Long count = TenantContextHolder.runWithTenant(tenantId, () -> spuMapper.selectCount(
                    Wrappers.<ExtMallSpu>lambdaQuery()
                            .eq(ExtMallSpu::getTenantId, tenantId)
                            .eq(ExtMallSpu::getId, targetId)
            ));
            if (count == null || count <= 0) {
                throw new BusinessException(ExtMallResultCode.BANNER_TARGET_INVALID);
            }
            return new ValidatedTarget(MallBannerLinkType.PRODUCT, String.valueOf(targetId));
        }
        Long count = TenantContextHolder.runWithTenant(tenantId, () -> categoryMapper.selectCount(
                Wrappers.<ExtMallCategory>lambdaQuery()
                        .eq(ExtMallCategory::getTenantId, tenantId)
                        .eq(ExtMallCategory::getId, targetId)
        ));
        if (count == null || count <= 0) {
            throw new BusinessException(ExtMallResultCode.BANNER_TARGET_INVALID);
        }
        return new ValidatedTarget(MallBannerLinkType.CATEGORY, String.valueOf(targetId));
    }

    private MallBannerVO toVO(ExtMallBanner entity) {
        return MallBannerVO.builder()
                .id(entity.getId())
                .title(entity.getTitle())
                .imageKey(entity.getImageUrl())
                .imageUrl(mediaUrlResolver.resolvePublicUrl(entity.getImageUrl()))
                .linkType(entity.getLinkType())
                .linkTarget(entity.getLinkTarget())
                .sort(entity.getSort())
                .status(entity.getStatus())
                .createTime(entity.getCreateTime())
                .updateTime(entity.getUpdateTime())
                .build();
    }

    private record ValidatedTarget(MallBannerLinkType linkType, String linkTarget) {
    }
}
