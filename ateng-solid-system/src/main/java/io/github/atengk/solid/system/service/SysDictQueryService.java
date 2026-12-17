package io.github.atengk.solid.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.mybatisplus.util.PageUtil;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.spi.i18n.NoopSolidI18nTranslator;
import io.github.atengk.solid.common.spi.i18n.SolidI18nTranslator;
import io.github.atengk.solid.system.api.result.SystemResultCode;
import io.github.atengk.solid.system.entity.SysDictData;
import io.github.atengk.solid.system.entity.SysDictType;
import io.github.atengk.solid.system.mapper.SysDictDataMapper;
import io.github.atengk.solid.system.mapper.SysDictTypeMapper;
import io.github.atengk.solid.system.request.DictDataQueryRequest;
import io.github.atengk.solid.system.request.DictTypeQueryRequest;
import io.github.atengk.solid.system.support.DictDataCache;
import io.github.atengk.solid.system.support.DictValidationSupport;
import io.github.atengk.solid.system.support.SystemContextSupport;
import io.github.atengk.solid.system.vo.DictDataVO;
import io.github.atengk.solid.system.vo.DictTypeOptionVO;
import io.github.atengk.solid.system.vo.DictTypeVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 动态数据字典查询与缓存消费服务：管理端类型/明细分页与详情严格锁定平台租户 {@code 0}，
 * {@link #listActiveDataByType(String)} 面向全租户登录态提供带穿透防护的只读字典选项缓存消费。
 *
 * @author Ateng
 * @since 2026-11-25
 */
@Service
public class SysDictQueryService {

    private static final String DICT_LABEL_KEY_PREFIX = "dict.";

    private final SystemContextSupport contextSupport;
    private final SysDictTypeMapper sysDictTypeMapper;
    private final SysDictDataMapper sysDictDataMapper;
    private final DictDataCache dictDataCache;
    private final SolidI18nTranslator solidI18nTranslator;

    /**
     * 完整依赖构造器（未提供翻译口时兜底使用空操作降级实现）。
     *
     * @param contextSupport      系统上下文支撑
     * @param sysDictTypeMapper   字典类型 Mapper
     * @param sysDictDataMapper   字典明细 Mapper
     * @param dictDataCache       字典明细缓存
     * @param solidI18nTranslator 动态翻译口 SPI（为空时自动回退 {@link NoopSolidI18nTranslator}）
     */
    @Autowired
    public SysDictQueryService(
            SystemContextSupport contextSupport,
            SysDictTypeMapper sysDictTypeMapper,
            SysDictDataMapper sysDictDataMapper,
            DictDataCache dictDataCache,
            SolidI18nTranslator solidI18nTranslator
    ) {
        this.contextSupport = contextSupport;
        this.sysDictTypeMapper = sysDictTypeMapper;
        this.sysDictDataMapper = sysDictDataMapper;
        this.dictDataCache = dictDataCache;
        this.solidI18nTranslator = solidI18nTranslator != null
                ? solidI18nTranslator
                : new NoopSolidI18nTranslator();
    }

    /**
     * 向下兼容的 4 参构造器（缺省禁用动态翻译）。
     *
     * @param contextSupport    系统上下文支撑
     * @param sysDictTypeMapper 字典类型 Mapper
     * @param sysDictDataMapper 字典明细 Mapper
     * @param dictDataCache     字典明细缓存
     */
    public SysDictQueryService(
            SystemContextSupport contextSupport,
            SysDictTypeMapper sysDictTypeMapper,
            SysDictDataMapper sysDictDataMapper,
            DictDataCache dictDataCache
    ) {
        this(contextSupport, sysDictTypeMapper, sysDictDataMapper, dictDataCache, new NoopSolidI18nTranslator());
    }

    /**
     * 分页查询动态字典类型列表（仅限平台默认租户 0 维护检索）。
     *
     * @param query 分页与筛选条件
     * @return 字典类型分页结果
     */
    public PageResult<DictTypeVO> pageDictTypes(DictTypeQueryRequest query) {
        contextSupport.requirePlatformTenantId();
        DictTypeQueryRequest safeQuery = query != null ? query : new DictTypeQueryRequest();
        Page<SysDictType> pageRequest = PageUtil.toPage(
                safeQuery, SysDictType.class, true, SystemContextSupport.DEFAULT_MAX_PAGE_SIZE
        );

        LambdaQueryWrapper<SysDictType> wrapper = Wrappers.<SysDictType>lambdaQuery()
                .eq(safeQuery.getStatus() != null, SysDictType::getStatus, safeQuery.getStatus());
        SystemContextSupport.applyContainsLike(wrapper, SysDictType::getDictName, safeQuery.getDictName());
        SystemContextSupport.applyContainsLike(wrapper, SysDictType::getDictType, safeQuery.getDictType());
        if (CollectionUtils.isEmpty(pageRequest.orders())) {
            wrapper.orderByAsc(SysDictType::getId);
        }

        Page<SysDictType> result = TenantContextHolder.runWithoutTenant(
                () -> sysDictTypeMapper.selectPage(pageRequest, wrapper)
        );
        return SystemContextSupport.toPageResult(result, SysDictQueryService::toDictTypeVO);
    }

    /**
     * 获取正常启用状态的动态字典类型下拉选项（仅限平台默认租户 0）。
     *
     * @return 启用中的字典类型选项列表
     */
    public List<DictTypeOptionVO> listActiveTypeOptions() {
        contextSupport.requirePlatformTenantId();
        List<SysDictType> types = TenantContextHolder.runWithoutTenant(() -> sysDictTypeMapper.selectList(
                Wrappers.<SysDictType>lambdaQuery()
                        .eq(SysDictType::getStatus, CommonStatusEnum.NORMAL.getCode())
                        .orderByAsc(SysDictType::getId)
        ));
        if (CollectionUtils.isEmpty(types)) {
            return Collections.emptyList();
        }
        return types.stream()
                .map(type -> DictTypeOptionVO.builder()
                        .id(type.getId())
                        .dictName(type.getDictName())
                        .dictType(type.getDictType())
                        .status(type.getStatus())
                        .build())
                .toList();
    }

    /**
     * 查询指定字典类型详情（仅限平台默认租户 0）。
     *
     * @param id 字典类型主键
     * @return 字典类型详情
     */
    public DictTypeVO getDictTypeDetail(Long id) {
        contextSupport.requirePlatformTenantId();
        if (id == null || id <= 0L) {
            throw new BusinessException(SystemResultCode.RECORD_NOT_FOUND, "字典类型不存在");
        }
        SysDictType type = TenantContextHolder.runWithoutTenant(() -> sysDictTypeMapper.selectById(id));
        if (type == null) {
            throw new BusinessException(SystemResultCode.RECORD_NOT_FOUND, "字典类型不存在");
        }
        return toDictTypeVO(type);
    }

    /**
     * 分页查询动态字典数据明细（仅限平台默认租户 0）。
     *
     * @param query 分页与筛选条件
     * @return 字典数据分页结果
     */
    public PageResult<DictDataVO> pageDictData(DictDataQueryRequest query) {
        contextSupport.requirePlatformTenantId();
        DictDataQueryRequest safeQuery = query != null ? query : new DictDataQueryRequest();
        Page<SysDictData> pageRequest = PageUtil.toPage(
                safeQuery, SysDictData.class, true, SystemContextSupport.DEFAULT_MAX_PAGE_SIZE
        );

        String dictType = SystemContextSupport.trimToNull(safeQuery.getDictType());
        LambdaQueryWrapper<SysDictData> wrapper = Wrappers.<SysDictData>lambdaQuery()
                .eq(dictType != null, SysDictData::getDictType, dictType)
                .eq(safeQuery.getStatus() != null, SysDictData::getStatus, safeQuery.getStatus());
        SystemContextSupport.applyContainsLike(wrapper, SysDictData::getDictLabel, safeQuery.getDictLabel());
        if (CollectionUtils.isEmpty(pageRequest.orders())) {
            wrapper.orderByAsc(SysDictData::getSort).orderByAsc(SysDictData::getId);
        }

        Page<SysDictData> result = TenantContextHolder.runWithoutTenant(
                () -> sysDictDataMapper.selectPage(pageRequest, wrapper)
        );
        return SystemContextSupport.toPageResult(result, SysDictQueryService::toDictDataVO);
    }

    /**
     * 查询单条动态字典数据明细详情（仅限平台默认租户 0）。
     *
     * @param id 字典数据主键
     * @return 字典数据详情
     */
    public DictDataVO getDictDataDetail(Long id) {
        contextSupport.requirePlatformTenantId();
        if (id == null || id <= 0L) {
            throw new BusinessException(SystemResultCode.RECORD_NOT_FOUND, "字典数据不存在");
        }
        SysDictData data = TenantContextHolder.runWithoutTenant(() -> sysDictDataMapper.selectById(id));
        if (data == null) {
            throw new BusinessException(SystemResultCode.RECORD_NOT_FOUND, "字典数据不存在");
        }
        return toDictDataVO(data);
    }

    /**
     * 按字典类型编码只读拉取启用中的动态字典明细（全租户登录态开放，消费 {@link DictDataCache} 30m 缓存；
     * 若字典类型不存在或已停用则返回并缓存空集合 {@code []}）。
     *
     * @param dictType 字典类型编码
     * @return 启用中的字典明细列表
     */
    public List<DictDataVO> listActiveDataByType(String dictType) {
        String normalizedType = SystemContextSupport.trimToNull(dictType);
        if (!DictValidationSupport.isValidDictTypeFormat(normalizedType)) {
            return Collections.emptyList();
        }
        List<DictDataVO> cached = dictDataCache.getOrLoad(normalizedType, this::loadActiveDataFromDb);
        return translateDictData(normalizedType, cached);
    }

    /**
     * 在读侧边缘将无语种缓存列表按单次批量译文映射为全新拷贝列表，严禁原地修改缓存共享实例。
     */
    private List<DictDataVO> translateDictData(String normalizedType, List<DictDataVO> cached) {
        if (CollectionUtils.isEmpty(cached)) {
            return Collections.emptyList();
        }
        if (!solidI18nTranslator.isEnabled()) {
            return cached;
        }
        Set<String> keys = new LinkedHashSet<>(cached.size());
        for (DictDataVO item : cached) {
            if (item != null && StringUtils.hasText(item.getDictValue())) {
                keys.add(buildDictLabelKey(normalizedType, item.getDictValue()));
            }
        }
        if (keys.isEmpty()) {
            return cached;
        }
        Map<String, String> translations = solidI18nTranslator.translateBatch(keys);
        if (CollectionUtils.isEmpty(translations)) {
            return cached;
        }
        List<DictDataVO> copies = new ArrayList<>(cached.size());
        for (DictDataVO item : cached) {
            if (item == null) {
                continue;
            }
            String translated = StringUtils.hasText(item.getDictValue())
                    ? translations.get(buildDictLabelKey(normalizedType, item.getDictValue()))
                    : null;
            String effectiveLabel = StringUtils.hasText(translated) ? translated : item.getDictLabel();
            copies.add(DictDataVO.builder()
                    .id(item.getId())
                    .dictType(item.getDictType())
                    .dictLabel(effectiveLabel)
                    .dictValue(item.getDictValue())
                    .tagType(item.getTagType())
                    .cssClass(item.getCssClass())
                    .sort(item.getSort())
                    .isDefault(item.getIsDefault())
                    .status(item.getStatus())
                    .remark(item.getRemark())
                    .createTime(item.getCreateTime())
                    .build());
        }
        return copies;
    }

    private static String buildDictLabelKey(String normalizedType, String dictValue) {
        return DICT_LABEL_KEY_PREFIX + normalizedType + "." + dictValue.trim();
    }

    private List<DictDataVO> loadActiveDataFromDb(String dictType) {
        return TenantContextHolder.runWithoutTenant(() -> {
            SysDictType type = sysDictTypeMapper.selectOne(
                    Wrappers.<SysDictType>lambdaQuery()
                            .eq(SysDictType::getDictType, dictType)
                            .eq(SysDictType::getStatus, CommonStatusEnum.NORMAL.getCode())
            );
            if (type == null) {
                return Collections.emptyList();
            }
            List<SysDictData> dataList = sysDictDataMapper.selectList(
                    Wrappers.<SysDictData>lambdaQuery()
                            .eq(SysDictData::getDictType, dictType)
                            .eq(SysDictData::getStatus, CommonStatusEnum.NORMAL.getCode())
                            .orderByAsc(SysDictData::getSort)
                            .orderByAsc(SysDictData::getId)
            );
            if (CollectionUtils.isEmpty(dataList)) {
                return Collections.emptyList();
            }
            return dataList.stream().map(SysDictQueryService::toDictDataVO).toList();
        });
    }

    private static DictTypeVO toDictTypeVO(SysDictType entity) {
        return DictTypeVO.builder()
                .id(entity.getId())
                .dictName(entity.getDictName())
                .dictType(entity.getDictType())
                .status(entity.getStatus())
                .remark(entity.getRemark())
                .createTime(entity.getCreateTime())
                .build();
    }

    private static DictDataVO toDictDataVO(SysDictData entity) {
        return DictDataVO.builder()
                .id(entity.getId())
                .dictType(entity.getDictType())
                .dictLabel(entity.getDictLabel())
                .dictValue(entity.getDictValue())
                .tagType(entity.getTagType() != null ? entity.getTagType() : "")
                .cssClass(entity.getCssClass())
                .sort(entity.getSort())
                .isDefault(entity.getIsDefault())
                .status(entity.getStatus())
                .remark(entity.getRemark())
                .createTime(entity.getCreateTime())
                .build();
    }
}
