package io.github.atengk.solid.ext.i18n.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.ext.i18n.entity.ExtI18nLanguage;
import io.github.atengk.solid.ext.i18n.entity.ExtI18nMessage;
import io.github.atengk.solid.ext.i18n.enums.ExtI18nResultCode;
import io.github.atengk.solid.ext.i18n.mapper.ExtI18nLanguageMapper;
import io.github.atengk.solid.ext.i18n.mapper.ExtI18nMessageMapper;
import io.github.atengk.solid.ext.i18n.request.I18nLanguageCreateRequest;
import io.github.atengk.solid.ext.i18n.request.I18nLanguageStatusRequest;
import io.github.atengk.solid.ext.i18n.request.I18nLanguageUpdateRequest;
import io.github.atengk.solid.ext.i18n.support.I18nCacheSyncSupport;
import io.github.atengk.solid.ext.i18n.support.I18nLocaleSupport;
import io.github.atengk.solid.ext.i18n.support.I18nOperatorContext;
import io.github.atengk.solid.ext.i18n.vo.I18nLanguageVO;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.List;

/**
 * 平台全局语种生命周期管理服务。
 *
 * <p>所有写操作在 {@code ext:i18n:lang-manage} 权限之上强校验 {@code ownerTenantId == 0 && effectiveTenantId == 0}，
 * 保障唯一启用默认语种、最后启用语种保护及被词条引用语种禁删不变量，并在事务提交后同步 L2 与广播失效。</p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class I18nLanguageService {

    private static final String PLATFORM_SCOPE = String.valueOf(SolidConstants.PLATFORM_TENANT_ID);

    private final ExtI18nLanguageMapper languageMapper;
    private final ExtI18nMessageMapper messageMapper;
    private final I18nCacheSyncSupport cacheSyncSupport;

    /**
     * 构建语种管理服务。
     *
     * @param languageMapper   语种 Mapper
     * @param messageMapper    词条 Mapper
     * @param cacheSyncSupport 缓存同步支撑
     */
    public I18nLanguageService(
            ExtI18nLanguageMapper languageMapper,
            ExtI18nMessageMapper messageMapper,
            I18nCacheSyncSupport cacheSyncSupport
    ) {
        this.languageMapper = languageMapper;
        this.messageMapper = messageMapper;
        this.cacheSyncSupport = cacheSyncSupport;
    }

    /**
     * 查询全部平台语种列表（含停用与默认标识，按排序号与主键升序）。
     *
     * @return 语种列表（无记录时返回空集合）
     */
    public List<I18nLanguageVO> listAllLanguages() {
        List<ExtI18nLanguage> rows = TenantContextHolder.runWithoutTenant(() -> languageMapper.selectList(
                Wrappers.<ExtI18nLanguage>lambdaQuery()
                        .orderByAsc(ExtI18nLanguage::getSort)
                        .orderByAsc(ExtI18nLanguage::getId)
        ));
        if (CollectionUtils.isEmpty(rows)) {
            return Collections.emptyList();
        }
        return rows.stream().map(I18nLanguageService::toVO).toList();
    }

    /**
     * 查询指定语种详情。
     *
     * @param id 语种主键
     * @return 语种视图对象
     */
    public I18nLanguageVO getLanguageDetail(Long id) {
        ExtI18nLanguage entity = requireLanguageById(id);
        return toVO(entity);
    }

    /**
     * 新增平台全局语种（仅平台默认租户非观察态可操作）。
     *
     * @param request  新增载荷
     * @param operator 操作人上下文
     * @return 新建语种主键
     */
    @Transactional(rollbackFor = Exception.class)
    public Long createLanguage(I18nLanguageCreateRequest request, I18nOperatorContext operator) {
        requirePlatformNonObserving(operator);
        if (request == null) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "新增语种请求不能为空");
        }
        String normalizedLocale = I18nLocaleSupport.normalizeStrict(request.getLocaleCode());
        int status = request.getStatus() != null ? request.getStatus() : CommonStatusEnum.NORMAL.getCode();
        validateStatusFlag(status);
        boolean asDefault = Boolean.TRUE.equals(request.getIsDefault());
        if (asDefault && !CommonStatusEnum.NORMAL.getCode().equals(status)) {
            throw new BusinessException(ExtI18nResultCode.DISABLED_LANGUAGE_CANNOT_BE_DEFAULT);
        }

        // 1. 校验归一化语种标签全局唯一
        Long exists = TenantContextHolder.runWithoutTenant(() -> languageMapper.selectCount(
                Wrappers.<ExtI18nLanguage>lambdaQuery().eq(ExtI18nLanguage::getLocaleCode, normalizedLocale)
        ));
        if (exists != null && exists > 0L) {
            throw new BusinessException(ExtI18nResultCode.LANGUAGE_ALREADY_EXISTS);
        }

        // 2. 若设为默认语种，同事务内先清除原默认标识再插入新记录
        if (asDefault) {
            clearExistingDefaultFlag();
        }
        ExtI18nLanguage entity = new ExtI18nLanguage();
        entity.setLocaleCode(normalizedLocale);
        entity.setDisplayName(request.getDisplayName().trim());
        entity.setEnglishName(trimToNull(request.getEnglishName()));
        entity.setIsDefault(asDefault ? 1 : 0);
        entity.setSort(request.getSort() != null ? request.getSort() : 0);
        entity.setStatus(status);
        entity.setRemark(trimToNull(request.getRemark()));
        TenantContextHolder.runWithoutTenant(() -> languageMapper.insert(entity));

        // 3. 事务提交后刷新平台基线桶或驱逐缓存并广播集群失效
        cacheSyncSupport.runAfterCommit(() -> {
            if (CommonStatusEnum.NORMAL.getCode().equals(status)) {
                cacheSyncSupport.refreshBucket(PLATFORM_SCOPE, normalizedLocale);
            } else {
                cacheSyncSupport.evictLocale(normalizedLocale);
            }
        });
        return entity.getId();
    }

    /**
     * 修改语种名称、排序与备注（{@code localeCode} 创建后不可修改）。
     *
     * @param id       语种主键
     * @param request  修改载荷
     * @param operator 操作人上下文
     */
    @Transactional(rollbackFor = Exception.class)
    public void updateLanguage(Long id, I18nLanguageUpdateRequest request, I18nOperatorContext operator) {
        requirePlatformNonObserving(operator);
        if (request == null) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "修改语种请求不能为空");
        }
        ExtI18nLanguage existing = requireLanguageById(id);
        existing.setDisplayName(request.getDisplayName().trim());
        existing.setEnglishName(trimToNull(request.getEnglishName()));
        existing.setSort(request.getSort() != null ? request.getSort() : 0);
        existing.setRemark(trimToNull(request.getRemark()));
        TenantContextHolder.runWithoutTenant(() -> languageMapper.updateById(existing));
    }

    /**
     * 切换语种启停状态（保护默认语种与最后一条启用语种）。
     *
     * @param id       语种主键
     * @param request  状态载荷
     * @param operator 操作人上下文
     */
    @Transactional(rollbackFor = Exception.class)
    public void updateStatus(Long id, I18nLanguageStatusRequest request, I18nOperatorContext operator) {
        requirePlatformNonObserving(operator);
        if (request == null || request.getStatus() == null) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "目标状态不能为空");
        }
        int targetStatus = request.getStatus();
        validateStatusFlag(targetStatus);
        ExtI18nLanguage existing = requireLanguageById(id);
        if (Integer.valueOf(targetStatus).equals(existing.getStatus())) {
            return;
        }

        // 1. 停用前校验默认语种保护与最后启用语种保护
        if (CommonStatusEnum.DISABLED.getCode().equals(targetStatus)) {
            if (Integer.valueOf(1).equals(existing.getIsDefault())) {
                throw new BusinessException(ExtI18nResultCode.DEFAULT_LANGUAGE_PROTECTED);
            }
            Long enabledCount = TenantContextHolder.runWithoutTenant(() -> languageMapper.selectCount(
                    Wrappers.<ExtI18nLanguage>lambdaQuery()
                            .eq(ExtI18nLanguage::getStatus, CommonStatusEnum.NORMAL.getCode())
            ));
            if (enabledCount == null || enabledCount <= 1L) {
                throw new BusinessException(ExtI18nResultCode.LAST_ENABLED_LANGUAGE_PROTECTED);
            }
        }

        existing.setStatus(targetStatus);
        TenantContextHolder.runWithoutTenant(() -> languageMapper.updateById(existing));

        // 2. 事务提交后启用则预热刷新，停用则驱逐该语种全部 L2 桶并广播失效
        String localeCode = existing.getLocaleCode();
        cacheSyncSupport.runAfterCommit(() -> {
            if (CommonStatusEnum.NORMAL.getCode().equals(targetStatus)) {
                cacheSyncSupport.refreshBucket(PLATFORM_SCOPE, localeCode);
            } else {
                cacheSyncSupport.evictLocale(localeCode);
            }
        });
    }

    /**
     * 切换系统唯一启用默认语种。
     *
     * @param id       目标语种主键
     * @param operator 操作人上下文
     */
    @Transactional(rollbackFor = Exception.class)
    public void setDefaultLanguage(Long id, I18nOperatorContext operator) {
        requirePlatformNonObserving(operator);
        ExtI18nLanguage target = requireLanguageById(id);
        if (!CommonStatusEnum.NORMAL.getCode().equals(target.getStatus())) {
            throw new BusinessException(ExtI18nResultCode.DISABLED_LANGUAGE_CANNOT_BE_DEFAULT);
        }
        if (Integer.valueOf(1).equals(target.getIsDefault())) {
            return;
        }
        clearExistingDefaultFlag();
        target.setIsDefault(1);
        TenantContextHolder.runWithoutTenant(() -> languageMapper.updateById(target));

        String localeCode = target.getLocaleCode();
        cacheSyncSupport.runAfterCommit(() -> cacheSyncSupport.refreshBucket(PLATFORM_SCOPE, localeCode));
    }

    /**
     * 物理删除无词条引用的非默认语种（删除后可同名重建）。
     *
     * @param id       语种主键
     * @param operator 操作人上下文
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteLanguage(Long id, I18nOperatorContext operator) {
        requirePlatformNonObserving(operator);
        ExtI18nLanguage target = requireLanguageById(id);
        if (Integer.valueOf(1).equals(target.getIsDefault())) {
            throw new BusinessException(ExtI18nResultCode.DEFAULT_LANGUAGE_PROTECTED);
        }
        Long referenceCount = TenantContextHolder.runWithoutTenant(() -> messageMapper.selectCount(
                Wrappers.<ExtI18nMessage>lambdaQuery().eq(ExtI18nMessage::getLocaleCode, target.getLocaleCode())
        ));
        if (referenceCount != null && referenceCount > 0L) {
            throw new BusinessException(ExtI18nResultCode.LANGUAGE_IN_USE);
        }
        TenantContextHolder.runWithoutTenant(() -> languageMapper.deleteById(id));

        String localeCode = target.getLocaleCode();
        cacheSyncSupport.runAfterCommit(() -> cacheSyncSupport.evictLocale(localeCode));
    }

    /**
     * 校验语种存在于 {@code ext_i18n_language} 并返回实体。
     *
     * @param id 语种主键
     * @return 语种实体
     */
    public ExtI18nLanguage requireLanguageById(Long id) {
        if (id == null || id <= 0L) {
            throw new BusinessException(ExtI18nResultCode.LANGUAGE_NOT_FOUND);
        }
        ExtI18nLanguage entity = TenantContextHolder.runWithoutTenant(() -> languageMapper.selectById(id));
        if (entity == null) {
            throw new BusinessException(ExtI18nResultCode.LANGUAGE_NOT_FOUND);
        }
        return entity;
    }

    /**
     * 将实体转换为对外语种视图对象。
     *
     * @param entity 语种实体
     * @return {@link I18nLanguageVO}
     */
    public static I18nLanguageVO toVO(ExtI18nLanguage entity) {
        return I18nLanguageVO.builder()
                .id(entity.getId())
                .localeCode(entity.getLocaleCode())
                .displayName(entity.getDisplayName())
                .englishName(entity.getEnglishName())
                .isDefault(Integer.valueOf(1).equals(entity.getIsDefault()))
                .sort(entity.getSort())
                .status(entity.getStatus())
                .remark(entity.getRemark())
                .createTime(entity.getCreateTime())
                .updateTime(entity.getUpdateTime())
                .build();
    }

    private void clearExistingDefaultFlag() {
        TenantContextHolder.runWithoutTenant(() -> languageMapper.update(
                null,
                Wrappers.<ExtI18nLanguage>lambdaUpdate()
                        .eq(ExtI18nLanguage::getIsDefault, 1)
                        .set(ExtI18nLanguage::getIsDefault, 0)
        ));
    }

    private static void requirePlatformNonObserving(I18nOperatorContext operator) {
        if (operator == null || !operator.isPlatformNonObserving()) {
            throw new BusinessException(ExtI18nResultCode.PLATFORM_LANGUAGE_ONLY);
        }
    }

    private static void validateStatusFlag(int status) {
        if (!CommonStatusEnum.NORMAL.getCode().equals(status)
                && !CommonStatusEnum.DISABLED.getCode().equals(status)) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "语种状态仅允许 0（启用）或 1（停用）");
        }
    }

    private static String trimToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }
}
