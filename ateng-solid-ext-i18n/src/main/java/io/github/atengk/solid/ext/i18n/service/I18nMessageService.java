package io.github.atengk.solid.ext.i18n.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.ext.i18n.entity.ExtI18nLanguage;
import io.github.atengk.solid.ext.i18n.entity.ExtI18nMessage;
import io.github.atengk.solid.ext.i18n.enums.ExtI18nResultCode;
import io.github.atengk.solid.ext.i18n.enums.I18nExcelExportMode;
import io.github.atengk.solid.ext.i18n.enums.I18nMessageCategory;
import io.github.atengk.solid.ext.i18n.enums.I18nMessageSource;
import io.github.atengk.solid.ext.i18n.excel.I18nMessageExcelRow;
import io.github.atengk.solid.ext.i18n.mapper.ExtI18nLanguageMapper;
import io.github.atengk.solid.ext.i18n.mapper.ExtI18nMessageMapper;
import io.github.atengk.solid.ext.i18n.request.I18nMessageCreateRequest;
import io.github.atengk.solid.ext.i18n.request.I18nMessageExportQuery;
import io.github.atengk.solid.ext.i18n.request.I18nMessagePageQuery;
import io.github.atengk.solid.ext.i18n.request.I18nMessageUpdateRequest;
import io.github.atengk.solid.ext.i18n.request.I18nMessageUpsertRequest;
import io.github.atengk.solid.ext.i18n.runtime.properties.SolidExtI18nProperties;
import io.github.atengk.solid.ext.i18n.support.I18nCacheSyncSupport;
import io.github.atengk.solid.ext.i18n.support.I18nLocaleSupport;
import io.github.atengk.solid.ext.i18n.support.I18nMessageKeyValidator;
import io.github.atengk.solid.ext.i18n.support.I18nOperatorContext;
import io.github.atengk.solid.ext.i18n.vo.I18nMessageDetailVO;
import io.github.atengk.solid.ext.i18n.vo.I18nMessageMergedVO;
import io.github.atengk.solid.ext.i18n.vo.I18nMissingSummaryVO;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 动态多语言词条双视角合并视图、缺失筛查汇总、行内补译与租户物理还原基线核心治理服务。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class I18nMessageService {

    private static final int MAX_DELETE_BATCH_SIZE = 100;

    private final ExtI18nLanguageMapper languageMapper;
    private final ExtI18nMessageMapper messageMapper;
    private final SolidExtI18nProperties properties;
    private final I18nCacheSyncSupport cacheSyncSupport;

    /**
     * 构建词条核心治理服务。
     *
     * @param languageMapper   语种 Mapper
     * @param messageMapper    词条 Mapper
     * @param properties       多语言扩展配置属性
     * @param cacheSyncSupport 缓存同步支撑
     */
    public I18nMessageService(
            ExtI18nLanguageMapper languageMapper,
            ExtI18nMessageMapper messageMapper,
            SolidExtI18nProperties properties,
            I18nCacheSyncSupport cacheSyncSupport
    ) {
        this.languageMapper = languageMapper;
        this.messageMapper = messageMapper;
        this.properties = properties;
        this.cacheSyncSupport = cacheSyncSupport;
    }

    /**
     * 分页查询双视角合并词条视图（平台视角对照基准/目标缺失；租户视角合并基线与租户覆写并标记来源）。
     *
     * @param query    分页与筛选条件
     * @param operator 当前操作人上下文
     * @return 标准分页结果
     */
    public PageResult<I18nMessageMergedVO> pageMergedMessages(
            I18nMessagePageQuery query,
            I18nOperatorContext operator
    ) {
        I18nMessagePageQuery safeQuery = query != null ? query : new I18nMessagePageQuery();
        long current = safeQuery.getCurrent() != null && safeQuery.getCurrent() > 0 ? safeQuery.getCurrent() : 1L;
        long size = safeQuery.getSize() != null && safeQuery.getSize() > 0
                ? Math.min(safeQuery.getSize(), 500L)
                : 20L;

        List<I18nMessageMergedVO> allMatched = buildFilteredMergedList(
                safeQuery.getTargetLocale(),
                safeQuery.getBaseLocale(),
                safeQuery.getCategory(),
                safeQuery.getKeyword(),
                safeQuery.getSource(),
                Boolean.TRUE.equals(safeQuery.getMissingOnly()),
                safeQuery.getStatus(),
                operator
        );
        if (allMatched.isEmpty()) {
            return PageResult.of(Collections.emptyList(), 0L, current, size, 0L);
        }
        long total = allMatched.size();
        long pages = (total + size - 1) / size;
        int fromIndex = (int) Math.min((current - 1) * size, total);
        int toIndex = (int) Math.min(fromIndex + size, total);
        List<I18nMessageMergedVO> pageRecords = fromIndex >= toIndex
                ? Collections.emptyList()
                : allMatched.subList(fromIndex, toIndex);
        return PageResult.of(pageRecords, total, current, size, pages);
    }

    /**
     * 构造用于 Excel 导出的合并视图或待补译缺失模板行列表。
     *
     * @param query    导出筛选条件
     * @param operator 当前操作人上下文
     * @return 有序 Excel 行模型列表
     */
    public List<I18nMessageExcelRow> listExcelExportRows(
            I18nMessageExportQuery query,
            I18nOperatorContext operator
    ) {
        I18nMessageExportQuery safeQuery = query != null ? query : new I18nMessageExportQuery();
        I18nExcelExportMode mode = I18nExcelExportMode.parseOrDefault(safeQuery.getMode());
        boolean missingOnly = mode == I18nExcelExportMode.MISSING_TEMPLATE;

        List<I18nMessageMergedVO> rows = buildFilteredMergedList(
                safeQuery.getTargetLocale(),
                safeQuery.getBaseLocale(),
                safeQuery.getCategory(),
                safeQuery.getKeyword(),
                safeQuery.getSource(),
                missingOnly,
                null,
                operator
        );
        if (rows.isEmpty()) {
            return Collections.emptyList();
        }
        List<I18nMessageExcelRow> excelRows = new ArrayList<>(rows.size());
        for (I18nMessageMergedVO item : rows) {
            String valueForCell = missingOnly ? "" : item.getEffectiveValue();
            String statusLabel = CommonStatusEnum.DISABLED.getCode().equals(item.getStatus()) ? "停用" : "正常";
            excelRows.add(I18nMessageExcelRow.builder()
                    .localeCode(item.getLocaleCode())
                    .category(item.getCategory())
                    .messageKey(item.getMessageKey())
                    .baselineValue(item.getBaselineValue())
                    .messageValue(valueForCell)
                    .statusLabel(statusLabel)
                    .remark(item.getRemark())
                    .build());
        }
        return excelRows;
    }

    /**
     * 按目标语种与分类统计缺失译文数量（驱动多语言管理 Tab 徽标）。
     *
     * @param rawTargetLocale 目标语种标签（为空取平台默认语种）
     * @param rawBaseLocale   基准语种标签（为空取平台默认语种）
     * @param operator        当前操作人上下文
     * @return 缺失统计摘要
     */
    public I18nMissingSummaryVO getMissingSummary(
            String rawTargetLocale,
            String rawBaseLocale,
            I18nOperatorContext operator
    ) {
        ResolvedLocalePair pair = resolveLocalePair(rawTargetLocale, rawBaseLocale);
        List<I18nMessageMergedVO> merged = buildMergedList(pair.targetLocale(), pair.baseLocale(), operator);

        Map<String, Long> byCategory = new LinkedHashMap<>();
        for (I18nMessageCategory cat : I18nMessageCategory.values()) {
            byCategory.put(cat.name(), 0L);
        }
        long totalMissing = 0L;
        for (I18nMessageMergedVO item : merged) {
            if (item.isMissing()) {
                totalMissing++;
                byCategory.computeIfPresent(item.getCategory(), (k, old) -> old + 1L);
            }
        }
        return I18nMissingSummaryVO.builder()
                .targetLocale(pair.targetLocale())
                .baseLocale(pair.baseLocale())
                .totalMissing(totalMissing)
                .byCategory(Collections.unmodifiableMap(byCategory))
                .build();
    }

    /**
     * 查询单条词条物理记录详情（仅允许查看平台基线或当前工作租户自有记录）。
     *
     * @param id       词条主键
     * @param operator 当前操作人上下文
     * @return 词条详情视图对象
     */
    public I18nMessageDetailVO getMessageDetail(Long id, I18nOperatorContext operator) {
        ExtI18nMessage entity = requireVisibleMessage(id, operator);
        return toDetailVO(entity);
    }

    /**
     * 新增多语言词条（平台侧写 {@code tenant_id = 0}，业务租户/观察态写当前生效租户）。
     *
     * @param request  新增载荷
     * @param operator 当前操作人上下文
     * @return 新建词条主键
     */
    @Transactional(rollbackFor = Exception.class)
    public Long createMessage(I18nMessageCreateRequest request, I18nOperatorContext operator) {
        if (request == null) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "新增词条请求不能为空");
        }
        long workTenantId = resolveWorkTenantId(operator);
        String localeCode = requireExistingLanguage(request.getLocaleCode(), true);
        I18nMessageCategory category = I18nMessageCategory.parseStrict(request.getCategory());
        String key = I18nMessageKeyValidator.validateStrict(
                request.getMessageKey(), category, request.getMessageValue(), properties
        );
        int status = validateStatusOrDefault(request.getStatus());

        ExtI18nMessage existing = findByScopeAndKey(workTenantId, localeCode, key);
        if (existing != null) {
            throw new BusinessException(ExtI18nResultCode.MESSAGE_ALREADY_EXISTS);
        }

        ExtI18nMessage entity = new ExtI18nMessage();
        entity.setTenantId(workTenantId);
        entity.setLocaleCode(localeCode);
        entity.setCategory(category.name());
        entity.setMessageKey(key);
        entity.setMessageValue(request.getMessageValue());
        entity.setStatus(status);
        entity.setRemark(trimToNull(request.getRemark()));
        TenantContextHolder.runWithoutTenant(() -> messageMapper.insert(entity));

        String scope = String.valueOf(workTenantId);
        cacheSyncSupport.runAfterCommit(() -> cacheSyncSupport.refreshBucket(scope, localeCode));
        return entity.getId();
    }

    /**
     * 修改指定物理词条行（严禁普通租户与跨租户观察态修改平台 {@code tenant_id = 0} 基线行）。
     *
     * @param id       词条主键
     * @param request  修改载荷
     * @param operator 当前操作人上下文
     */
    @Transactional(rollbackFor = Exception.class)
    public void updateMessage(Long id, I18nMessageUpdateRequest request, I18nOperatorContext operator) {
        if (request == null) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "修改词条请求不能为空");
        }
        ExtI18nMessage existing = requireWritableMessage(id, operator);
        I18nMessageKeyValidator.ValidationDiagnostic valDiag = I18nMessageKeyValidator.validateValueDiagnostic(
                request.getMessageValue(), properties
        );
        if (valDiag != null) {
            throw new BusinessException(valDiag.resultCode(), valDiag.message());
        }
        int status = request.getStatus() != null
                ? validateStatusOrDefault(request.getStatus())
                : (existing.getStatus() != null ? existing.getStatus() : CommonStatusEnum.NORMAL.getCode());

        existing.setMessageValue(request.getMessageValue());
        existing.setStatus(status);
        existing.setRemark(trimToNull(request.getRemark()));
        TenantContextHolder.runWithoutTenant(() -> messageMapper.updateById(existing));

        String scope = String.valueOf(existing.getTenantId());
        String localeCode = existing.getLocaleCode();
        cacheSyncSupport.runAfterCommit(() -> cacheSyncSupport.refreshBucket(scope, localeCode));
    }

    /**
     * 缺失行内补译 / 租户一键覆写幂等 Upsert：存在当前作用域记录则更新，否则新增当前作用域记录。
     *
     * @param request  Upsert 请求载荷
     * @param operator 当前操作人上下文
     * @return 当前作用域词条记录主键
     */
    @Transactional(rollbackFor = Exception.class)
    public Long upsertMessage(I18nMessageUpsertRequest request, I18nOperatorContext operator) {
        if (request == null) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "补译或覆写请求不能为空");
        }
        long workTenantId = resolveWorkTenantId(operator);
        String localeCode = requireExistingLanguage(request.getLocaleCode(), true);
        I18nMessageCategory category = I18nMessageCategory.parseStrict(request.getCategory());
        String key = I18nMessageKeyValidator.validateStrict(
                request.getMessageKey(), category, request.getMessageValue(), properties
        );
        int status = validateStatusOrDefault(request.getStatus());

        ExtI18nMessage existing = findByScopeAndKey(workTenantId, localeCode, key);
        Long targetId;
        if (existing != null) {
            existing.setCategory(category.name());
            existing.setMessageValue(request.getMessageValue());
            existing.setStatus(status);
            if (request.getRemark() != null) {
                existing.setRemark(trimToNull(request.getRemark()));
            }
            TenantContextHolder.runWithoutTenant(() -> messageMapper.updateById(existing));
            targetId = existing.getId();
        } else {
            ExtI18nMessage inserted = new ExtI18nMessage();
            inserted.setTenantId(workTenantId);
            inserted.setLocaleCode(localeCode);
            inserted.setCategory(category.name());
            inserted.setMessageKey(key);
            inserted.setMessageValue(request.getMessageValue());
            inserted.setStatus(status);
            inserted.setRemark(trimToNull(request.getRemark()));
            TenantContextHolder.runWithoutTenant(() -> messageMapper.insert(inserted));
            targetId = inserted.getId();
        }

        String scope = String.valueOf(workTenantId);
        cacheSyncSupport.runAfterCommit(() -> cacheSyncSupport.refreshBucket(scope, localeCode));
        return targetId;
    }

    /**
     * 批量物理删除当前作用域词条（业务租户删除自身覆写行即一键还原平台基线；严禁删平台基线或他租户词条）。
     *
     * @param rawIds   逗号分隔的词条主键串（单批上限 100 条）
     * @param operator 当前操作人上下文
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteMessages(String rawIds, I18nOperatorContext operator) {
        List<Long> ids = parseBatchIds(rawIds);
        List<ExtI18nMessage> targets = TenantContextHolder.runWithoutTenant(() -> messageMapper.selectBatchIds(ids));
        if (CollectionUtils.isEmpty(targets) || targets.size() != ids.size()) {
            throw new BusinessException(ExtI18nResultCode.MESSAGE_NOT_FOUND);
        }

        long workTenantId = resolveWorkTenantId(operator);
        boolean platformNonObserving = operator != null && operator.isPlatformNonObserving();
        Set<ScopeLocaleKey> affectedBuckets = new LinkedHashSet<>();

        for (ExtI18nMessage msg : targets) {
            if (msg == null || msg.getTenantId() == null) {
                throw new BusinessException(ExtI18nResultCode.MESSAGE_NOT_FOUND);
            }
            if (SolidConstants.PLATFORM_TENANT_ID.equals(msg.getTenantId())) {
                if (!platformNonObserving) {
                    throw new BusinessException(ExtI18nResultCode.PLATFORM_MESSAGE_PROTECTED);
                }
            } else if (!Objects.equals(msg.getTenantId(), workTenantId)) {
                throw new BusinessException(ExtI18nResultCode.MESSAGE_NOT_FOUND);
            }
            affectedBuckets.add(new ScopeLocaleKey(String.valueOf(msg.getTenantId()), msg.getLocaleCode()));
        }

        TenantContextHolder.runWithoutTenant(() -> messageMapper.deletePhysicallyBatchByIds(ids));

        List<ScopeLocaleKey> syncTargets = List.copyOf(affectedBuckets);
        cacheSyncSupport.runAfterCommit(() -> {
            for (ScopeLocaleKey target : syncTargets) {
                cacheSyncSupport.refreshBucket(target.scope(), target.localeCode());
            }
        });
    }

    /**
     * 校验目标语种是否存在于 {@code ext_i18n_language}，按需检查是否启用并返回归一化 {@code localeCode}。
     *
     * @param rawLocaleCode 原始语种标签
     * @param requireEnabled 是否要求必须处于启用状态
     * @return 归一化后的语种标签
     */
    public String requireExistingLanguage(String rawLocaleCode, boolean requireEnabled) {
        String normalized = I18nLocaleSupport.normalizeStrict(rawLocaleCode);
        ExtI18nLanguage lang = TenantContextHolder.runWithoutTenant(() -> languageMapper.selectOne(
                Wrappers.<ExtI18nLanguage>lambdaQuery().eq(ExtI18nLanguage::getLocaleCode, normalized)
        ));
        if (lang == null) {
            throw new BusinessException(ExtI18nResultCode.LANGUAGE_NOT_FOUND);
        }
        if (requireEnabled && !CommonStatusEnum.NORMAL.getCode().equals(lang.getStatus())) {
            throw new BusinessException(ExtI18nResultCode.LANGUAGE_DISABLED);
        }
        return lang.getLocaleCode();
    }

    private List<I18nMessageMergedVO> buildFilteredMergedList(
            String rawTargetLocale,
            String rawBaseLocale,
            String rawCategory,
            String rawKeyword,
            String rawSource,
            boolean missingOnly,
            Integer statusFilter,
            I18nOperatorContext operator
    ) {
        ResolvedLocalePair pair = resolveLocalePair(rawTargetLocale, rawBaseLocale);
        I18nMessageCategory categoryFilter = StringUtils.hasText(rawCategory)
                ? I18nMessageCategory.parseStrict(rawCategory)
                : null;
        I18nMessageSource sourceFilter = I18nMessageSource.parseOptional(rawSource);
        String keywordLower = StringUtils.hasText(rawKeyword) ? rawKeyword.trim().toLowerCase(Locale.ROOT) : null;

        List<I18nMessageMergedVO> allRows = buildMergedList(pair.targetLocale(), pair.baseLocale(), operator);
        if (allRows.isEmpty()) {
            return Collections.emptyList();
        }
        List<I18nMessageMergedVO> filtered = new ArrayList<>();
        for (I18nMessageMergedVO row : allRows) {
            if (categoryFilter != null && !categoryFilter.name().equals(row.getCategory())) {
                continue;
            }
            if (sourceFilter != null && !sourceFilter.name().equals(row.getSource())) {
                continue;
            }
            if (missingOnly && !row.isMissing()) {
                continue;
            }
            if (statusFilter != null && !Objects.equals(statusFilter, row.getStatus())) {
                continue;
            }
            if (keywordLower != null && !matchesKeyword(row, keywordLower)) {
                continue;
            }
            filtered.add(row);
        }
        return filtered;
    }

    private List<I18nMessageMergedVO> buildMergedList(
            String targetLocale,
            String baseLocale,
            I18nOperatorContext operator
    ) {
        long workTenantId = resolveWorkTenantId(operator);
        boolean platformNonObserving = operator != null && operator.isPlatformNonObserving();
        boolean platformView = SolidConstants.PLATFORM_TENANT_ID.equals(workTenantId);

        Set<String> queryLocales = new LinkedHashSet<>();
        queryLocales.add(targetLocale);
        queryLocales.add(baseLocale);
        Set<Long> queryTenants = new LinkedHashSet<>();
        queryTenants.add(SolidConstants.PLATFORM_TENANT_ID);
        queryTenants.add(workTenantId);

        List<ExtI18nMessage> rawRows = TenantContextHolder.runWithoutTenant(() -> messageMapper.selectList(
                Wrappers.<ExtI18nMessage>lambdaQuery()
                        .in(ExtI18nMessage::getTenantId, queryTenants)
                        .in(ExtI18nMessage::getLocaleCode, queryLocales)
        ));
        if (CollectionUtils.isEmpty(rawRows)) {
            return Collections.emptyList();
        }

        // 1. 按 key 归并：基准语种基线（合并平台与本租户）、目标语种平台基线、目标语种租户覆写
        Map<String, ExtI18nMessage> baseByKey = new HashMap<>();
        Map<String, ExtI18nMessage> targetPlatformByKey = new HashMap<>();
        Map<String, ExtI18nMessage> targetOverrideByKey = new HashMap<>();
        Map<String, String> categoryByKey = new HashMap<>();
        Set<String> allKeys = new LinkedHashSet<>();

        for (ExtI18nMessage row : rawRows) {
            if (row == null || !StringUtils.hasText(row.getMessageKey())) {
                continue;
            }
            String key = row.getMessageKey();
            boolean isPlatformRow = SolidConstants.PLATFORM_TENANT_ID.equals(row.getTenantId());
            if (baseLocale.equals(row.getLocaleCode())) {
                ExtI18nMessage prev = baseByKey.get(key);
                if (prev == null || !isPlatformRow) {
                    baseByKey.put(key, row);
                }
                categoryByKey.putIfAbsent(key, row.getCategory());
                allKeys.add(key);
            }
            if (targetLocale.equals(row.getLocaleCode())) {
                if (isPlatformRow) {
                    targetPlatformByKey.put(key, row);
                } else if (Objects.equals(workTenantId, row.getTenantId())) {
                    targetOverrideByKey.put(key, row);
                }
                categoryByKey.put(key, row.getCategory());
                allKeys.add(key);
            }
        }

        // 2. 构建双视角合并视图项
        List<I18nMessageMergedVO> result = new ArrayList<>(allKeys.size());
        for (String key : allKeys) {
            ExtI18nMessage baseMsg = baseByKey.get(key);
            ExtI18nMessage platformMsg = targetPlatformByKey.get(key);
            ExtI18nMessage overrideMsg = platformView ? null : targetOverrideByKey.get(key);

            String baselineValue = baseMsg != null ? baseMsg.getMessageValue() : null;
            String platformValue = platformMsg != null ? platformMsg.getMessageValue() : null;
            String overrideValue = overrideMsg != null ? overrideMsg.getMessageValue() : null;
            ExtI18nMessage effectiveMsg = overrideMsg != null ? overrideMsg : platformMsg;

            I18nMessageSource source;
            if (overrideMsg != null && platformMsg != null) {
                source = I18nMessageSource.OVERRIDE;
            } else if (overrideMsg != null) {
                source = I18nMessageSource.TENANT_ONLY;
            } else if (!platformView && platformMsg == null && baseMsg != null
                    && !SolidConstants.PLATFORM_TENANT_ID.equals(baseMsg.getTenantId())) {
                source = I18nMessageSource.TENANT_ONLY;
            } else {
                source = I18nMessageSource.PLATFORM;
            }

            String effectiveValue = effectiveMsg != null ? effectiveMsg.getMessageValue() : null;
            boolean missing = !StringUtils.hasText(effectiveValue);
            String category = effectiveMsg != null
                    ? effectiveMsg.getCategory()
                    : categoryByKey.getOrDefault(key, I18nMessageCategory.UI.name());
            Integer status = effectiveMsg != null ? effectiveMsg.getStatus() : CommonStatusEnum.NORMAL.getCode();
            LocalDateTime updateTime = effectiveMsg != null ? effectiveMsg.getUpdateTime() : null;

            result.add(I18nMessageMergedVO.builder()
                    .id(effectiveMsg != null ? effectiveMsg.getId() : null)
                    .tenantId(effectiveMsg != null ? effectiveMsg.getTenantId() : workTenantId)
                    .platformMessageId(platformMsg != null ? platformMsg.getId() : null)
                    .overrideMessageId(overrideMsg != null ? overrideMsg.getId() : null)
                    .localeCode(targetLocale)
                    .baseLocale(baseLocale)
                    .category(category)
                    .messageKey(key)
                    .source(source.name())
                    .baselineValue(baselineValue)
                    .platformValue(platformValue)
                    .overrideValue(overrideValue)
                    .effectiveValue(effectiveValue)
                    .missing(missing)
                    .status(status)
                    .remark(effectiveMsg != null ? effectiveMsg.getRemark() : null)
                    .canEdit(platformNonObserving || !platformView)
                    .canRestoreBaseline(!platformView && overrideMsg != null && platformMsg != null)
                    .updateTime(updateTime)
                    .build());
        }
        result.sort(Comparator.comparing(I18nMessageMergedVO::getCategory)
                .thenComparing(I18nMessageMergedVO::getMessageKey));
        return result;
    }

    private ResolvedLocalePair resolveLocalePair(String rawTargetLocale, String rawBaseLocale) {
        List<ExtI18nLanguage> enabledLanguages = TenantContextHolder.runWithoutTenant(() -> languageMapper.selectList(
                Wrappers.<ExtI18nLanguage>lambdaQuery()
                        .eq(ExtI18nLanguage::getStatus, CommonStatusEnum.NORMAL.getCode())
                        .orderByAsc(ExtI18nLanguage::getSort)
                        .orderByAsc(ExtI18nLanguage::getId)
        ));
        String defaultLocale = I18nLocaleSupport.resolvePlatformDefaultLocale(
                enabledLanguages,
                properties != null ? properties.resolveNormalizedDefaultLocale() : SolidExtI18nProperties.DEFAULT_LOCALE
        );
        String targetLocale = StringUtils.hasText(rawTargetLocale)
                ? requireExistingLanguage(rawTargetLocale, false)
                : defaultLocale;
        String baseLocale = StringUtils.hasText(rawBaseLocale)
                ? requireExistingLanguage(rawBaseLocale, false)
                : defaultLocale;
        return new ResolvedLocalePair(targetLocale, baseLocale);
    }

    private ExtI18nMessage requireVisibleMessage(Long id, I18nOperatorContext operator) {
        if (id == null || id <= 0L) {
            throw new BusinessException(ExtI18nResultCode.MESSAGE_NOT_FOUND);
        }
        ExtI18nMessage entity = TenantContextHolder.runWithoutTenant(() -> messageMapper.selectById(id));
        if (entity == null) {
            throw new BusinessException(ExtI18nResultCode.MESSAGE_NOT_FOUND);
        }
        long workTenantId = resolveWorkTenantId(operator);
        if (!SolidConstants.PLATFORM_TENANT_ID.equals(entity.getTenantId())
                && !Objects.equals(workTenantId, entity.getTenantId())) {
            throw new BusinessException(ExtI18nResultCode.MESSAGE_NOT_FOUND);
        }
        return entity;
    }

    private ExtI18nMessage requireWritableMessage(Long id, I18nOperatorContext operator) {
        ExtI18nMessage existing = requireVisibleMessage(id, operator);
        long workTenantId = resolveWorkTenantId(operator);
        boolean platformNonObserving = operator != null && operator.isPlatformNonObserving();
        if (SolidConstants.PLATFORM_TENANT_ID.equals(existing.getTenantId())) {
            if (!platformNonObserving) {
                throw new BusinessException(ExtI18nResultCode.PLATFORM_MESSAGE_PROTECTED);
            }
            return existing;
        }
        if (!Objects.equals(workTenantId, existing.getTenantId())) {
            throw new BusinessException(ExtI18nResultCode.MESSAGE_NOT_FOUND);
        }
        return existing;
    }

    private ExtI18nMessage findByScopeAndKey(long tenantId, String localeCode, String messageKey) {
        return TenantContextHolder.runWithoutTenant(() -> messageMapper.selectOne(
                Wrappers.<ExtI18nMessage>lambdaQuery()
                        .eq(ExtI18nMessage::getTenantId, tenantId)
                        .eq(ExtI18nMessage::getLocaleCode, localeCode)
                        .eq(ExtI18nMessage::getMessageKey, messageKey)
        ));
    }

    private static boolean matchesKeyword(I18nMessageMergedVO row, String keywordLower) {
        return containsIgnoreCase(row.getMessageKey(), keywordLower)
                || containsIgnoreCase(row.getBaselineValue(), keywordLower)
                || containsIgnoreCase(row.getPlatformValue(), keywordLower)
                || containsIgnoreCase(row.getOverrideValue(), keywordLower)
                || containsIgnoreCase(row.getEffectiveValue(), keywordLower);
    }

    private static boolean containsIgnoreCase(String value, String needleLower) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(needleLower);
    }

    private static long resolveWorkTenantId(I18nOperatorContext operator) {
        return operator != null && operator.effectiveTenantId() != null
                ? operator.effectiveTenantId()
                : SolidConstants.PLATFORM_TENANT_ID;
    }

    private static int validateStatusOrDefault(Integer status) {
        if (status == null) {
            return CommonStatusEnum.NORMAL.getCode();
        }
        if (!CommonStatusEnum.NORMAL.getCode().equals(status)
                && !CommonStatusEnum.DISABLED.getCode().equals(status)) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "词条状态仅允许 0（启用）或 1（停用）");
        }
        return status;
    }

    private static List<Long> parseBatchIds(String rawIds) {
        if (!StringUtils.hasText(rawIds)) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "待删除词条主键不能为空");
        }
        Set<Long> uniqueIds = new LinkedHashSet<>();
        for (String segment : rawIds.split(",")) {
            String trimmed = segment.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            try {
                long parsed = Long.parseLong(trimmed);
                if (parsed <= 0L) {
                    throw new BusinessException(CommonResultCode.BAD_REQUEST, "非法的词条主键: " + trimmed);
                }
                uniqueIds.add(parsed);
            } catch (NumberFormatException ex) {
                throw new BusinessException(CommonResultCode.BAD_REQUEST, "非法的词条主键: " + trimmed, ex);
            }
        }
        if (uniqueIds.isEmpty()) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "待删除词条主键不能为空");
        }
        if (uniqueIds.size() > MAX_DELETE_BATCH_SIZE) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "单次最多批量删除 100 条词条");
        }
        return new ArrayList<>(uniqueIds);
    }

    private static I18nMessageDetailVO toDetailVO(ExtI18nMessage entity) {
        return I18nMessageDetailVO.builder()
                .id(entity.getId())
                .tenantId(entity.getTenantId())
                .localeCode(entity.getLocaleCode())
                .category(entity.getCategory())
                .messageKey(entity.getMessageKey())
                .messageValue(entity.getMessageValue())
                .status(entity.getStatus())
                .remark(entity.getRemark())
                .createBy(entity.getCreateBy())
                .createTime(entity.getCreateTime())
                .updateBy(entity.getUpdateBy())
                .updateTime(entity.getUpdateTime())
                .build();
    }

    private static String trimToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private record ResolvedLocalePair(String targetLocale, String baseLocale) {
    }

    private record ScopeLocaleKey(String scope, String localeCode) {
    }
}
