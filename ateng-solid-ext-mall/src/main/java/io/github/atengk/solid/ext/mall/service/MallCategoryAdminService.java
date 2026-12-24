package io.github.atengk.solid.ext.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.ext.mall.entity.ExtMallCategory;
import io.github.atengk.solid.ext.mall.entity.ExtMallSpu;
import io.github.atengk.solid.ext.mall.enums.ExtMallResultCode;
import io.github.atengk.solid.ext.mall.mapper.ExtMallCategoryMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallSpuMapper;
import io.github.atengk.solid.ext.mall.request.MallCategorySaveRequest;
import io.github.atengk.solid.ext.mall.request.MallStatusUpdateRequest;
import io.github.atengk.solid.ext.mall.support.MallMediaStorageHelper;
import io.github.atengk.solid.ext.mall.support.MallMediaUrlResolver;
import io.github.atengk.solid.ext.mall.support.MallTenantGuardSupport;
import io.github.atengk.solid.ext.mall.vo.MallCategoryTreeVO;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.util.CollectionUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 后台两级商品分类管理服务（严控最多两级、同父级名称唯一及有子/有商品禁删护栏）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@RequiredArgsConstructor
public class MallCategoryAdminService {

    /**
     * 一级分类父节点 ID
     */
    public static final long ROOT_PARENT_ID = 0L;

    private final ExtMallCategoryMapper categoryMapper;
    private final ExtMallSpuMapper spuMapper;
    private final MallTenantGuardSupport tenantGuardSupport;
    private final MallMediaStorageHelper mediaStorageHelper;
    private final MallMediaUrlResolver mediaUrlResolver;

    /**
     * 查询当前租户两级商品分类树。
     *
     * @param status 可选状态筛选（0启用 1停用）
     * @return 分类树列表
     */
    public List<MallCategoryTreeVO> listCategoryTree(Integer status) {
        long tenantId = tenantGuardSupport.resolveAdminTenantId();
        LambdaQueryWrapper<ExtMallCategory> wrapper = Wrappers.<ExtMallCategory>lambdaQuery()
                .eq(ExtMallCategory::getTenantId, tenantId)
                .orderByAsc(ExtMallCategory::getSort)
                .orderByAsc(ExtMallCategory::getId);
        if (status != null) {
            wrapper.eq(ExtMallCategory::getStatus, status);
        }
        List<ExtMallCategory> rows = TenantContextHolder.runWithTenant(
                tenantId,
                () -> categoryMapper.selectList(wrapper)
        );
        if (CollectionUtils.isEmpty(rows)) {
            return Collections.emptyList();
        }
        Map<Long, MallCategoryTreeVO> nodeMap = new LinkedHashMap<>(rows.size());
        for (ExtMallCategory row : rows) {
            nodeMap.put(row.getId(), toTreeVO(row));
        }
        List<MallCategoryTreeVO> roots = new ArrayList<>();
        for (MallCategoryTreeVO node : nodeMap.values()) {
            Long parentId = node.getParentId() != null ? node.getParentId() : ROOT_PARENT_ID;
            if (parentId == ROOT_PARENT_ID) {
                roots.add(node);
            } else {
                MallCategoryTreeVO parent = nodeMap.get(parentId);
                if (parent != null) {
                    parent.getChildren().add(node);
                } else {
                    roots.add(node);
                }
            }
        }
        return roots;
    }

    /**
     * 新增商品分类（严格限制最多两级与同级名称唯一）。
     *
     * @param request 新增参数
     * @return 新增节点视图
     */
    public MallCategoryTreeVO createCategory(MallCategorySaveRequest request) {
        long tenantId = tenantGuardSupport.resolveAdminTenantId();
        long parentId = normalizeParentId(request.getParentId());
        validateParentLevel(tenantId, null, parentId);
        String name = request.getCategoryName().trim();
        assertNameUnique(tenantId, parentId, name, null);
        String iconKey = mediaStorageHelper.validatePersistablePublicMediaKey(
                tenantId, request.getIconUrl(), false, "分类图标"
        );
        ExtMallCategory entity = new ExtMallCategory();
        entity.setTenantId(tenantId);
        entity.setParentId(parentId);
        entity.setCategoryName(name);
        entity.setIconUrl(iconKey);
        entity.setSort(request.getSort() != null ? request.getSort() : 0);
        entity.setStatus(request.getStatus() != null ? request.getStatus() : CommonStatusEnum.NORMAL.getCode());
        try {
            TenantContextHolder.runWithTenant(tenantId, () -> categoryMapper.insert(entity));
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(ExtMallResultCode.CATEGORY_NAME_DUPLICATE);
        }
        return toTreeVO(entity);
    }

    /**
     * 编辑商品分类（禁止形成三级结构与同级重名）。
     *
     * @param id      分类主键
     * @param request 编辑参数
     * @return 更新后节点视图
     */
    public MallCategoryTreeVO updateCategory(Long id, MallCategorySaveRequest request) {
        long tenantId = tenantGuardSupport.resolveAdminTenantId();
        ExtMallCategory entity = requireCategory(tenantId, id);
        long parentId = normalizeParentId(request.getParentId());
        validateParentLevel(tenantId, id, parentId);
        String name = request.getCategoryName().trim();
        assertNameUnique(tenantId, parentId, name, id);
        String iconKey = mediaStorageHelper.validatePersistablePublicMediaKey(
                tenantId, request.getIconUrl(), false, "分类图标"
        );
        entity.setParentId(parentId);
        entity.setCategoryName(name);
        entity.setIconUrl(iconKey);
        if (request.getSort() != null) {
            entity.setSort(request.getSort());
        }
        if (request.getStatus() != null) {
            entity.setStatus(request.getStatus());
        }
        try {
            TenantContextHolder.runWithTenant(tenantId, () -> categoryMapper.updateById(entity));
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(ExtMallResultCode.CATEGORY_NAME_DUPLICATE);
        }
        return toTreeVO(entity);
    }

    /**
     * 切换分类启停状态。
     *
     * @param id      分类主键
     * @param request 状态参数
     * @return 更新后节点视图
     */
    public MallCategoryTreeVO updateCategoryStatus(Long id, MallStatusUpdateRequest request) {
        long tenantId = tenantGuardSupport.resolveAdminTenantId();
        ExtMallCategory entity = requireCategory(tenantId, id);
        entity.setStatus(request.getStatus());
        TenantContextHolder.runWithTenant(tenantId, () -> categoryMapper.updateById(entity));
        return toTreeVO(entity);
    }

    /**
     * 逻辑删除商品分类（存在未删子分类或任意未删 SPU 时禁删并抛 {@code 128007}）。
     *
     * @param id 分类主键
     */
    public void deleteCategory(Long id) {
        long tenantId = tenantGuardSupport.resolveAdminTenantId();
        ExtMallCategory entity = requireCategory(tenantId, id);
        Long childCount = TenantContextHolder.runWithTenant(tenantId, () -> categoryMapper.selectCount(
                Wrappers.<ExtMallCategory>lambdaQuery()
                        .eq(ExtMallCategory::getTenantId, tenantId)
                        .eq(ExtMallCategory::getParentId, entity.getId())
        ));
        if (childCount != null && childCount > 0) {
            throw new BusinessException(ExtMallResultCode.CATEGORY_HAS_CHILDREN_OR_PRODUCTS);
        }
        Long spuCount = TenantContextHolder.runWithTenant(tenantId, () -> spuMapper.selectCount(
                Wrappers.<ExtMallSpu>lambdaQuery()
                        .eq(ExtMallSpu::getTenantId, tenantId)
                        .eq(ExtMallSpu::getCategoryId, entity.getId())
        ));
        if (spuCount != null && spuCount > 0) {
            throw new BusinessException(ExtMallResultCode.CATEGORY_HAS_CHILDREN_OR_PRODUCTS);
        }
        TenantContextHolder.runWithTenant(tenantId, () -> categoryMapper.deleteById(entity.getId()));
    }

    private ExtMallCategory requireCategory(long tenantId, Long id) {
        ExtMallCategory entity = TenantContextHolder.runWithTenant(tenantId, () -> categoryMapper.selectOne(
                Wrappers.<ExtMallCategory>lambdaQuery()
                        .eq(ExtMallCategory::getTenantId, tenantId)
                        .eq(ExtMallCategory::getId, id)
        ));
        if (entity == null) {
            throw new BusinessException(ExtMallResultCode.CATEGORY_NOT_FOUND);
        }
        return entity;
    }

    private void validateParentLevel(long tenantId, Long selfId, long parentId) {
        if (parentId == ROOT_PARENT_ID) {
            return;
        }
        if (Objects.equals(selfId, parentId)) {
            throw new BusinessException(ExtMallResultCode.CATEGORY_LEVEL_EXCEEDED);
        }
        ExtMallCategory parent = TenantContextHolder.runWithTenant(tenantId, () -> categoryMapper.selectOne(
                Wrappers.<ExtMallCategory>lambdaQuery()
                        .eq(ExtMallCategory::getTenantId, tenantId)
                        .eq(ExtMallCategory::getId, parentId)
        ));
        if (parent == null) {
            throw new BusinessException(ExtMallResultCode.CATEGORY_NOT_FOUND);
        }
        Long grandParentId = parent.getParentId() != null ? parent.getParentId() : ROOT_PARENT_ID;
        if (grandParentId != ROOT_PARENT_ID) {
            throw new BusinessException(ExtMallResultCode.CATEGORY_LEVEL_EXCEEDED);
        }
        if (selfId != null) {
            Long childCount = TenantContextHolder.runWithTenant(tenantId, () -> categoryMapper.selectCount(
                    Wrappers.<ExtMallCategory>lambdaQuery()
                            .eq(ExtMallCategory::getTenantId, tenantId)
                            .eq(ExtMallCategory::getParentId, selfId)
            ));
            if (childCount != null && childCount > 0) {
                throw new BusinessException(ExtMallResultCode.CATEGORY_LEVEL_EXCEEDED);
            }
        }
    }

    private void assertNameUnique(long tenantId, long parentId, String name, Long excludeId) {
        LambdaQueryWrapper<ExtMallCategory> wrapper = Wrappers.<ExtMallCategory>lambdaQuery()
                .eq(ExtMallCategory::getTenantId, tenantId)
                .eq(ExtMallCategory::getParentId, parentId)
                .eq(ExtMallCategory::getCategoryName, name);
        if (excludeId != null) {
            wrapper.ne(ExtMallCategory::getId, excludeId);
        }
        Long count = TenantContextHolder.runWithTenant(tenantId, () -> categoryMapper.selectCount(wrapper));
        if (count != null && count > 0) {
            throw new BusinessException(ExtMallResultCode.CATEGORY_NAME_DUPLICATE);
        }
    }

    private static long normalizeParentId(Long parentId) {
        return parentId != null && parentId > 0 ? parentId : ROOT_PARENT_ID;
    }

    private MallCategoryTreeVO toTreeVO(ExtMallCategory entity) {
        return MallCategoryTreeVO.builder()
                .id(entity.getId())
                .parentId(entity.getParentId() != null ? entity.getParentId() : ROOT_PARENT_ID)
                .categoryName(entity.getCategoryName())
                .iconKey(entity.getIconUrl())
                .iconUrl(mediaUrlResolver.resolvePublicUrl(entity.getIconUrl()))
                .sort(entity.getSort())
                .status(entity.getStatus())
                .children(new ArrayList<>())
                .build();
    }
}
