package io.github.atengk.solid.ext.screen.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.ext.screen.entity.ExtScreen;
import io.github.atengk.solid.ext.screen.entity.ExtScreenShare;
import io.github.atengk.solid.ext.screen.enums.ExtScreenResultCode;
import io.github.atengk.solid.ext.screen.enums.ScreenStatusEnum;
import io.github.atengk.solid.ext.screen.mapper.ExtScreenMapper;
import io.github.atengk.solid.ext.screen.mapper.ExtScreenShareMapper;
import io.github.atengk.solid.ext.screen.properties.SolidExtScreenProperties;
import io.github.atengk.solid.ext.screen.request.ScreenCreateRequest;
import io.github.atengk.solid.ext.screen.request.ScreenDraftSaveRequest;
import io.github.atengk.solid.ext.screen.request.ScreenImportRequest;
import io.github.atengk.solid.ext.screen.request.ScreenPageQuery;
import io.github.atengk.solid.ext.screen.request.ScreenUpdateRequest;
import io.github.atengk.solid.ext.screen.schema.ScreenCanvasConfig;
import io.github.atengk.solid.ext.screen.schema.ScreenSchema;
import io.github.atengk.solid.ext.screen.support.ScreenContextSupport;
import io.github.atengk.solid.ext.screen.support.ScreenLifecycleHook;
import io.github.atengk.solid.ext.screen.support.ScreenPresetTemplateFactory;
import io.github.atengk.solid.ext.screen.support.ScreenSchemaValidator;
import io.github.atengk.solid.ext.screen.vo.ScreenDetailVO;
import io.github.atengk.solid.ext.screen.vo.ScreenExportVO;
import io.github.atengk.solid.ext.screen.vo.ScreenPageItemVO;
import io.github.atengk.solid.ext.screen.vo.ScreenRuntimeVO;
import io.github.atengk.solid.ext.screen.vo.ScreenSnapshotVO;
import io.github.atengk.solid.ext.screen.vo.ScreenWidgetMetricResultVO;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * 实时数据大屏全生命周期管理核心服务（CRUD、草稿与发布物理双列隔离、乐观锁冲突、脱敏导入导出与运行态快照）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@RequiredArgsConstructor
public class ScreenManageService {

    private static final String IMPORT_MODE_CREATE = "CREATE";
    private static final String IMPORT_MODE_OVERWRITE_DRAFT = "OVERWRITE_DRAFT";
    private static final String EXPORT_FORMAT = "ateng-solid-screen";
    private static final String ADMIN_WS_PATH = "/admin/ext/screen/ws";

    private final ExtScreenMapper extScreenMapper;
    private final ExtScreenShareMapper extScreenShareMapper;
    private final ScreenSchemaValidator schemaValidator;
    private final ScreenMetricQueryService metricQueryService;
    private final SolidExtScreenProperties properties;
    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;
    private final ObjectProvider<List<ScreenLifecycleHook>> lifecycleHooksProvider;
    private final Clock clock;

    /**
     * 分页查询当前工作租户下的大屏列表（自动聚合未发布改动标记、活跃分享数与实时在线观众数）。
     *
     * @param query 分页与筛选参数
     * @return 标准分页结果
     */
    public PageResult<ScreenPageItemVO> pageScreens(ScreenPageQuery query) {
        Long tenantId = requireEffectiveTenantId();
        ScreenPageQuery safeQuery = query != null ? query : new ScreenPageQuery();
        long current = Math.max(1L, safeQuery.getCurrent());
        long size = Math.min(100L, Math.max(1L, safeQuery.getSize()));

        LambdaQueryWrapper<ExtScreen> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(ExtScreen::getTenantId, tenantId);
        ScreenContextSupport.applyContainsLike(wrapper, ExtScreen::getScreenName, safeQuery.getScreenName());
        ScreenContextSupport.applyContainsLike(wrapper, ExtScreen::getScreenCode, safeQuery.getScreenCode());

        ScreenStatusEnum statusFilter = ScreenStatusEnum.parseNullable(safeQuery.getStatus());
        if (statusFilter != null) {
            wrapper.eq(ExtScreen::getStatus, statusFilter.getCode());
        }
        wrapper.orderByDesc(ExtScreen::getUpdateTime).orderByDesc(ExtScreen::getId);

        Page<ExtScreen> page = extScreenMapper.selectPage(new Page<>(current, size), wrapper);
        List<ExtScreen> records = page.getRecords();
        if (CollectionUtils.isEmpty(records)) {
            return PageResult.empty(current, size);
        }

        // 1. 批量统计活跃分享数，彻底杜绝列表 N+1 查询
        List<Long> screenIds = records.stream().map(ExtScreen::getId).toList();
        Map<Long, Long> shareCountMap = countActiveSharesByScreenIds(tenantId, screenIds);

        return ScreenContextSupport.toPageResult(page, entity -> toPageItemVO(
                entity,
                shareCountMap.getOrDefault(entity.getId(), 0L),
                countOnlineViewersAcrossModes(entity.getTenantId(), entity.getId())
        ));
    }

    /**
     * 查询当前工作租户下单个大屏详情（同时返回草稿与已发布双版本结构）。
     *
     * @param id 大屏主键
     * @return 详情视图
     */
    public ScreenDetailVO getScreenDetail(Long id) {
        Long tenantId = requireEffectiveTenantId();
        ExtScreen entity = requireOwnedScreen(tenantId, id);
        return toDetailVO(entity);
    }

    /**
     * 新建实时数据大屏（初始状态为 {@code DRAFT}，支持套用开箱预设模板或传入自定义草稿）。
     *
     * @param request 新建请求参数
     * @return 新建后的大屏详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public ScreenDetailVO createScreen(ScreenCreateRequest request) {
        Long tenantId = requireEffectiveTenantId();
        String screenName = requireTrimmed(request.getScreenName(), "大屏名称不能为空");
        String screenCode = requireTrimmed(request.getScreenCode(), "大屏编码不能为空");
        assertScreenCodeUnique(tenantId, screenCode);

        ScreenSchema initialSchema;
        if (request.getDraftSchema() != null) {
            initialSchema = schemaValidator.validate(request.getDraftSchema());
        } else if (Boolean.TRUE.equals(request.getApplyDefaultTemplate())) {
            initialSchema = schemaValidator.validate(ScreenPresetTemplateFactory.buildDefaultTemplate());
        } else {
            initialSchema = schemaValidator.validate(
                    ScreenPresetTemplateFactory.buildBlankSchema(
                            request.getCanvasWidth(),
                            request.getCanvasHeight(),
                            request.getThemeCode()
                    )
            );
        }

        ExtScreen entity = new ExtScreen();
        entity.setTenantId(tenantId);
        entity.setScreenName(screenName);
        entity.setScreenCode(screenCode);
        entity.setDescription(ScreenContextSupport.trimToNull(request.getDescription()));
        entity.setStatus(ScreenStatusEnum.DRAFT.getCode());
        syncCanvasMetadata(entity, initialSchema);
        entity.setDraftSchemaJson(schemaValidator.serializeValidated(initialSchema));
        entity.setPublishedSchemaJson(null);
        entity.setDraftVersion(1);
        entity.setPublishedVersion(0);
        entity.setPublishedTime(null);

        try {
            extScreenMapper.insert(entity);
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_CODE_EXISTS, "大屏编码已存在: " + screenCode, ex);
        }

        ExtScreen saved = requireOwnedScreen(tenantId, entity.getId());
        return toDetailVO(saved);
    }

    /**
     * 编辑大屏基础元信息（名称、描述、基准分辨率与主题，同步更新草稿画布几何参数而不改写已发布快照）。
     *
     * @param id      大屏主键
     * @param request 编辑请求
     * @return 更新后的大屏详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public ScreenDetailVO updateScreen(Long id, ScreenUpdateRequest request) {
        Long tenantId = requireEffectiveTenantId();
        ExtScreen entity = requireOwnedScreen(tenantId, id);
        assertExpectedVersion(entity, request.getVersion());

        entity.setScreenName(requireTrimmed(request.getScreenName(), "大屏名称不能为空"));
        entity.setDescription(ScreenContextSupport.trimToNull(request.getDescription()));

        ScreenSchema draftSchema = schemaValidator.parseStoredNullable(entity.getDraftSchemaJson());
        if (draftSchema == null) {
            draftSchema = ScreenPresetTemplateFactory.buildBlankSchema(
                    entity.getCanvasWidth(),
                    entity.getCanvasHeight(),
                    entity.getThemeCode()
            );
        }
        ScreenCanvasConfig canvas = draftSchema.getCanvas();
        if (request.getCanvasWidth() != null) {
            canvas.setWidth(request.getCanvasWidth());
        }
        if (request.getCanvasHeight() != null) {
            canvas.setHeight(request.getCanvasHeight());
        }
        if (StringUtils.hasText(request.getThemeCode())) {
            canvas.setTheme(request.getThemeCode().trim());
        }
        ScreenSchema validatedDraft = schemaValidator.validate(draftSchema);
        syncCanvasMetadata(entity, validatedDraft);
        entity.setDraftSchemaJson(schemaValidator.serializeValidated(validatedDraft));

        updateWithOptimisticLock(entity);
        return toDetailVO(requireOwnedScreen(tenantId, id));
    }

    /**
     * 保存设计器草稿画布至独立 {@code draft_schema_json} 列并递增草稿版本号，绝不覆盖线上已发布快照。
     *
     * @param id      大屏主键
     * @param request 草稿保存请求
     * @return 更新后的大屏详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public ScreenDetailVO saveDraft(Long id, ScreenDraftSaveRequest request) {
        Long tenantId = requireEffectiveTenantId();
        ExtScreen entity = requireOwnedScreen(tenantId, id);
        assertExpectedVersion(entity, request.getVersion());

        ScreenSchema validated = schemaValidator.validate(request.getDraftSchema());
        String serialized = schemaValidator.serializeValidated(validated);

        syncCanvasMetadata(entity, validated);
        entity.setDraftSchemaJson(serialized);
        int currentDraftVersion = entity.getDraftVersion() != null ? entity.getDraftVersion() : 1;
        entity.setDraftVersion(currentDraftVersion + 1);

        updateWithOptimisticLock(entity);
        ExtScreen updated = requireOwnedScreen(tenantId, id);
        runAfterCommit(() -> notifyHooks(hook -> hook.onDraftSaved(updated)));
        return toDetailVO(updated);
    }

    /**
     * 放弃未发布的草稿改动，用当前已发布快照覆盖回退草稿并重置 {@code draftVersion = publishedVersion}。
     *
     * @param id              大屏主键
     * @param expectedVersion 可选乐观锁版本号
     * @return 还原后的大屏详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public ScreenDetailVO discardDraft(Long id, Integer expectedVersion) {
        Long tenantId = requireEffectiveTenantId();
        ExtScreen entity = requireOwnedScreen(tenantId, id);
        assertExpectedVersion(entity, expectedVersion);

        if (!StringUtils.hasText(entity.getPublishedSchemaJson())
                || entity.getPublishedVersion() == null
                || entity.getPublishedVersion() <= 0) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_DRAFT_DISCARD_FORBIDDEN);
        }

        ScreenSchema publishedSchema = schemaValidator.parseAndValidate(
                entity.getPublishedSchemaJson(),
                ExtScreenResultCode.SCREEN_SCHEMA_INVALID
        );
        syncCanvasMetadata(entity, publishedSchema);
        entity.setDraftSchemaJson(schemaValidator.serializeValidated(publishedSchema));
        entity.setDraftVersion(entity.getPublishedVersion());

        updateWithOptimisticLock(entity);
        ExtScreen updated = requireOwnedScreen(tenantId, id);
        runAfterCommit(() -> notifyHooks(hook -> hook.onDraftSaved(updated)));
        return toDetailVO(updated);
    }

    /**
     * 发布或重新发布大屏：强校验草稿后原子拷贝至已发布快照列、同步版本号并通知在线订阅端刷新。
     *
     * @param id              大屏主键
     * @param expectedVersion 可选乐观锁版本号
     * @return 发布后的大屏详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public ScreenDetailVO publishScreen(Long id, Integer expectedVersion) {
        Long tenantId = requireEffectiveTenantId();
        ExtScreen entity = requireOwnedScreen(tenantId, id);
        assertExpectedVersion(entity, expectedVersion);

        ScreenSchema validatedDraft = schemaValidator.parseAndValidate(
                entity.getDraftSchemaJson(),
                ExtScreenResultCode.SCREEN_SCHEMA_INVALID
        );
        String normalizedJson = schemaValidator.serializeValidated(validatedDraft);

        syncCanvasMetadata(entity, validatedDraft);
        entity.setDraftSchemaJson(normalizedJson);
        entity.setPublishedSchemaJson(normalizedJson);
        entity.setPublishedVersion(entity.getDraftVersion() != null ? entity.getDraftVersion() : 1);
        entity.setStatus(ScreenStatusEnum.PUBLISHED.getCode());
        entity.setPublishedTime(LocalDateTime.now(clock));

        updateWithOptimisticLock(entity);
        ExtScreen updated = requireOwnedScreen(tenantId, id);
        runAfterCommit(() -> notifyHooks(hook -> hook.onPublished(updated)));
        return toDetailVO(updated);
    }

    /**
     * 下线大屏：状态置为 {@code OFFLINE}（保留已发布快照与分享配置不删除），事务提交后即时通知清理投屏在线会话。
     *
     * @param id              大屏主键
     * @param expectedVersion 可选乐观锁版本号
     * @return 下线后的大屏详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public ScreenDetailVO offlineScreen(Long id, Integer expectedVersion) {
        Long tenantId = requireEffectiveTenantId();
        ExtScreen entity = requireOwnedScreen(tenantId, id);
        assertExpectedVersion(entity, expectedVersion);

        if (ScreenStatusEnum.DRAFT.getCode().equals(entity.getStatus())
                && !StringUtils.hasText(entity.getPublishedSchemaJson())) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_NOT_PUBLISHED, "草稿大屏尚未发布，无需下线");
        }
        if (ScreenStatusEnum.OFFLINE.getCode().equals(entity.getStatus())) {
            return toDetailVO(entity);
        }

        entity.setStatus(ScreenStatusEnum.OFFLINE.getCode());
        updateWithOptimisticLock(entity);
        ExtScreen updated = requireOwnedScreen(tenantId, id);
        runAfterCommit(() -> notifyHooks(hook -> hook.onOffline(updated)));
        return toDetailVO(updated);
    }

    /**
     * 逻辑删除大屏并在同库事务内级联软删关联分享记录，提交后触发在线会话踢断与群组解散钩子。
     *
     * @param id 大屏主键
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteScreen(Long id) {
        Long tenantId = requireEffectiveTenantId();
        ExtScreen entity = requireOwnedScreen(tenantId, id);

        LambdaQueryWrapper<ExtScreenShare> shareQuery = new LambdaQueryWrapper<>();
        shareQuery.select(ExtScreenShare::getId)
                .eq(ExtScreenShare::getTenantId, tenantId)
                .eq(ExtScreenShare::getScreenId, id);
        List<Long> affectedShareIds = extScreenShareMapper.selectList(shareQuery).stream()
                .map(ExtScreenShare::getId)
                .toList();

        if (!affectedShareIds.isEmpty()) {
            LambdaQueryWrapper<ExtScreenShare> deleteShareWrapper = new LambdaQueryWrapper<>();
            deleteShareWrapper.eq(ExtScreenShare::getTenantId, tenantId)
                    .eq(ExtScreenShare::getScreenId, id);
            extScreenShareMapper.delete(deleteShareWrapper);
        }

        int deleted = extScreenMapper.deleteById(entity);
        if (deleted <= 0) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_VERSION_CONFLICT);
        }

        runAfterCommit(() -> notifyHooks(hook -> hook.onDeleted(entity, affectedShareIds)));
    }

    /**
     * 导入脱敏大屏 JSON 载体（支持新建草稿与覆盖已有大屏草稿）。
     *
     * @param request 导入载体请求
     * @return 导入后的大屏详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public ScreenDetailVO importScreen(ScreenImportRequest request) {
        Long tenantId = requireEffectiveTenantId();
        if (request == null || request.getSchema() == null) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_IMPORT_INVALID, "导入大屏画布结构不能为空");
        }
        String format = ScreenContextSupport.trimToNull(request.getFormat());
        if (format != null && !EXPORT_FORMAT.equals(format)) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_IMPORT_INVALID, "不支持的导入文件格式: " + format);
        }
        if (request.getSchema().getVersion() == null || request.getSchema().getVersion() != 1) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_IMPORT_INVALID, "导入画布版本不受支持");
        }

        String mode = normalizeImportMode(request.getMode());
        ScreenSchema validated = schemaValidator.validate(request.getSchema());
        String serialized = schemaValidator.serializeValidated(validated);

        if (IMPORT_MODE_CREATE.equals(mode)) {
            String screenName = ScreenContextSupport.trimToNull(request.getScreenName());
            String screenCode = ScreenContextSupport.trimToNull(request.getScreenCode());
            if (screenName == null || screenCode == null) {
                throw new BusinessException(ExtScreenResultCode.SCREEN_IMPORT_INVALID, "新建导入必须提供 screenName 与 screenCode");
            }
            assertScreenCodeUnique(tenantId, screenCode);

            ExtScreen entity = new ExtScreen();
            entity.setTenantId(tenantId);
            entity.setScreenName(screenName);
            entity.setScreenCode(screenCode);
            entity.setDescription(ScreenContextSupport.trimToNull(request.getDescription()));
            entity.setStatus(ScreenStatusEnum.DRAFT.getCode());
            syncCanvasMetadata(entity, validated);
            entity.setDraftSchemaJson(serialized);
            entity.setPublishedSchemaJson(null);
            entity.setDraftVersion(1);
            entity.setPublishedVersion(0);

            try {
                extScreenMapper.insert(entity);
            } catch (DuplicateKeyException ex) {
                throw new BusinessException(ExtScreenResultCode.SCREEN_CODE_EXISTS, "大屏编码已存在: " + screenCode, ex);
            }
            return toDetailVO(requireOwnedScreen(tenantId, entity.getId()));
        }

        ExtScreen existing = resolveImportTargetScreen(tenantId, request);
        assertExpectedVersion(existing, request.getVersion());
        if (StringUtils.hasText(request.getScreenName())) {
            existing.setScreenName(request.getScreenName().trim());
        }
        if (request.getDescription() != null) {
            existing.setDescription(ScreenContextSupport.trimToNull(request.getDescription()));
        }
        syncCanvasMetadata(existing, validated);
        existing.setDraftSchemaJson(serialized);
        int currentDraftVersion = existing.getDraftVersion() != null ? existing.getDraftVersion() : 1;
        existing.setDraftVersion(currentDraftVersion + 1);

        updateWithOptimisticLock(existing);
        ExtScreen updated = requireOwnedScreen(tenantId, existing.getId());
        runAfterCommit(() -> notifyHooks(hook -> hook.onDraftSaved(updated)));
        return toDetailVO(updated);
    }

    /**
     * 导出脱敏可移植的大屏 JSON 载体（剥离内部主键、租户 ID 与分享密钥）。
     *
     * @param id 大屏主键
     * @return 脱敏导出视图
     */
    public ScreenExportVO exportScreen(Long id) {
        Long tenantId = requireEffectiveTenantId();
        ExtScreen entity = requireOwnedScreen(tenantId, id);
        ScreenSchema schema = schemaValidator.parseStoredNullable(entity.getDraftSchemaJson());

        ScreenExportVO exportVO = new ScreenExportVO();
        exportVO.setFormat(EXPORT_FORMAT);
        exportVO.setSchemaVersion(1);
        exportVO.setScreenName(entity.getScreenName());
        exportVO.setScreenCode(entity.getScreenCode());
        exportVO.setDescription(entity.getDescription());
        exportVO.setExportedAt(DateTimeFormatter.ISO_INSTANT.format(clock.instant()));
        exportVO.setSchema(schema);
        return exportVO;
    }

    /**
     * 获取管理端运行态元信息与画布结构（支持 {@code published} 与 {@code draft} 双运行模式）。
     *
     * @param id   大屏主键
     * @param mode 运行模式（默认 {@code published}，设计态预览传入 {@code draft}）
     * @return 运行态响应视图
     */
    public ScreenRuntimeVO getRuntime(Long id, String mode) {
        Long tenantId = requireEffectiveTenantId();
        ExtScreen entity = requireOwnedScreen(tenantId, id);
        ResolvedModeSchema resolved = resolveRuntimeSchema(entity, mode);

        ScreenRuntimeVO runtime = new ScreenRuntimeVO();
        runtime.setScreenId(entity.getId());
        runtime.setScreenName(entity.getScreenName());
        runtime.setStatus(entity.getStatus());
        runtime.setMode(resolved.mode());
        runtime.setVersion(resolved.version());
        runtime.setGroupId(ScreenContextSupport.buildGroupId(entity.getTenantId(), entity.getId(), resolved.mode()));
        runtime.setSchema(resolved.schema());
        runtime.setRealtimeEnabled(properties.isRealtimeEnabled());
        runtime.setWsPath(ADMIN_WS_PATH);
        return runtime;
    }

    /**
     * 采集管理端运行态全屏卡片首帧或轮询降级指标快照。
     *
     * @param id   大屏主键
     * @param mode 运行模式（{@code published} 或 {@code draft}）
     * @return 整屏指标快照视图
     */
    public ScreenSnapshotVO snapshot(Long id, String mode) {
        Long tenantId = requireEffectiveTenantId();
        ExtScreen entity = requireOwnedScreen(tenantId, id);
        ResolvedModeSchema resolved = resolveRuntimeSchema(entity, mode);

        List<ScreenWidgetMetricResultVO> items = metricQueryService.snapshotWidgets(
                entity.getTenantId(),
                resolved.schema().getWidgets()
        );

        ScreenSnapshotVO snapshotVO = new ScreenSnapshotVO();
        snapshotVO.setScreenId(entity.getId());
        snapshotVO.setMode(resolved.mode());
        snapshotVO.setVersion(resolved.version());
        snapshotVO.setSampledAt(DateTimeFormatter.ISO_INSTANT.format(clock.instant()));
        snapshotVO.setItems(items);
        return snapshotVO;
    }

    private ResolvedModeSchema resolveRuntimeSchema(ExtScreen entity, String rawMode) {
        String mode = normalizeRuntimeMode(rawMode);
        if ("draft".equals(mode)) {
            ScreenSchema draftSchema = schemaValidator.parseAndValidate(
                    entity.getDraftSchemaJson(),
                    ExtScreenResultCode.SCREEN_SCHEMA_INVALID
            );
            return new ResolvedModeSchema("draft", entity.getDraftVersion(), draftSchema);
        }

        if (!StringUtils.hasText(entity.getPublishedSchemaJson())
                || ScreenStatusEnum.DRAFT.getCode().equals(entity.getStatus())) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_NOT_PUBLISHED);
        }
        if (ScreenStatusEnum.OFFLINE.getCode().equals(entity.getStatus())) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_OFFLINE);
        }
        ScreenSchema publishedSchema = schemaValidator.parseStoredNullable(entity.getPublishedSchemaJson());
        if (publishedSchema == null) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_NOT_PUBLISHED);
        }
        return new ResolvedModeSchema("published", entity.getPublishedVersion(), publishedSchema);
    }

    private ExtScreen resolveImportTargetScreen(Long tenantId, ScreenImportRequest request) {
        if (request.getTargetScreenId() != null) {
            return requireOwnedScreen(tenantId, request.getTargetScreenId());
        }
        String screenCode = ScreenContextSupport.trimToNull(request.getScreenCode());
        if (screenCode == null) {
            throw new BusinessException(
                    ExtScreenResultCode.SCREEN_IMPORT_INVALID,
                    "覆盖导入必须提供 targetScreenId 或 screenCode"
            );
        }
        LambdaQueryWrapper<ExtScreen> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(ExtScreen::getTenantId, tenantId)
                .eq(ExtScreen::getScreenCode, screenCode);
        ExtScreen existing = extScreenMapper.selectOne(wrapper);
        if (existing == null) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_NOT_FOUND);
        }
        return existing;
    }

    private ExtScreen requireOwnedScreen(Long tenantId, Long id) {
        if (id == null || id <= 0) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_NOT_FOUND);
        }
        LambdaQueryWrapper<ExtScreen> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(ExtScreen::getTenantId, tenantId)
                .eq(ExtScreen::getId, id);
        ExtScreen entity = extScreenMapper.selectOne(wrapper);
        if (entity == null) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_NOT_FOUND);
        }
        return entity;
    }

    private void assertScreenCodeUnique(Long tenantId, String screenCode) {
        LambdaQueryWrapper<ExtScreen> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(ExtScreen::getTenantId, tenantId)
                .eq(ExtScreen::getScreenCode, screenCode);
        if (extScreenMapper.selectCount(wrapper) > 0) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_CODE_EXISTS, "大屏编码已存在: " + screenCode);
        }
    }

    private static void assertExpectedVersion(ExtScreen entity, Integer expectedVersion) {
        if (expectedVersion != null && !Objects.equals(expectedVersion, entity.getVersion())) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_VERSION_CONFLICT);
        }
    }

    private void updateWithOptimisticLock(ExtScreen entity) {
        int rows = extScreenMapper.updateById(entity);
        if (rows <= 0) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_VERSION_CONFLICT);
        }
    }

    private Map<Long, Long> countActiveSharesByScreenIds(Long tenantId, List<Long> screenIds) {
        if (CollectionUtils.isEmpty(screenIds)) {
            return Collections.emptyMap();
        }
        LocalDateTime now = LocalDateTime.now(clock);
        LambdaQueryWrapper<ExtScreenShare> wrapper = new LambdaQueryWrapper<>();
        wrapper.select(ExtScreenShare::getScreenId)
                .eq(ExtScreenShare::getTenantId, tenantId)
                .in(ExtScreenShare::getScreenId, screenIds)
                .eq(ExtScreenShare::getRevoked, 0)
                .and(q -> q.isNull(ExtScreenShare::getExpireTime).or().gt(ExtScreenShare::getExpireTime, now));
        List<ExtScreenShare> shares = extScreenShareMapper.selectList(wrapper);
        if (CollectionUtils.isEmpty(shares)) {
            return Collections.emptyMap();
        }
        Map<Long, Long> result = new HashMap<>(screenIds.size());
        for (ExtScreenShare share : shares) {
            result.merge(share.getScreenId(), 1L, Long::sum);
        }
        return result;
    }

    private long countActiveShares(Long tenantId, Long screenId) {
        return countActiveSharesByScreenIds(tenantId, List.of(screenId)).getOrDefault(screenId, 0L);
    }

    private long countOnlineViewersAcrossModes(Long tenantId, Long screenId) {
        List<ScreenLifecycleHook> hooks = lifecycleHooksProvider != null
                ? lifecycleHooksProvider.getIfAvailable(Collections::emptyList)
                : Collections.emptyList();
        if (CollectionUtils.isEmpty(hooks)) {
            return 0L;
        }
        long total = 0L;
        for (ScreenLifecycleHook hook : hooks) {
            total += hook.countOnlineViewers(tenantId, screenId, "published");
            total += hook.countOnlineViewers(tenantId, screenId, "draft");
        }
        return total;
    }

    private void notifyHooks(java.util.function.Consumer<ScreenLifecycleHook> action) {
        List<ScreenLifecycleHook> hooks = lifecycleHooksProvider != null
                ? lifecycleHooksProvider.getIfAvailable(Collections::emptyList)
                : Collections.emptyList();
        for (ScreenLifecycleHook hook : hooks) {
            action.accept(hook);
        }
    }

    private static void runAfterCommit(Runnable task) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    task.run();
                }
            });
        } else {
            task.run();
        }
    }

    private ScreenDetailVO toDetailVO(ExtScreen entity) {
        ScreenDetailVO vo = new ScreenDetailVO();
        vo.setId(entity.getId());
        vo.setScreenName(entity.getScreenName());
        vo.setScreenCode(entity.getScreenCode());
        vo.setDescription(entity.getDescription());
        vo.setStatus(entity.getStatus());
        vo.setCanvasWidth(entity.getCanvasWidth());
        vo.setCanvasHeight(entity.getCanvasHeight());
        vo.setThemeCode(entity.getThemeCode());
        vo.setDraftSchema(schemaValidator.parseStoredNullable(entity.getDraftSchemaJson()));
        vo.setPublishedSchema(schemaValidator.parseStoredNullable(entity.getPublishedSchemaJson()));
        vo.setDraftVersion(entity.getDraftVersion());
        vo.setPublishedVersion(entity.getPublishedVersion());
        vo.setVersion(entity.getVersion());
        vo.setHasUnpublishedChanges(hasUnpublishedChanges(entity));
        vo.setActiveShareCount(countActiveShares(entity.getTenantId(), entity.getId()));
        vo.setOnlineViewerCount(countOnlineViewersAcrossModes(entity.getTenantId(), entity.getId()));
        vo.setPublishedTime(entity.getPublishedTime());
        vo.setCreateTime(entity.getCreateTime());
        vo.setUpdateTime(entity.getUpdateTime());
        return vo;
    }

    private static ScreenPageItemVO toPageItemVO(
            ExtScreen entity,
            long activeShareCount,
            long onlineViewerCount
    ) {
        ScreenPageItemVO vo = new ScreenPageItemVO();
        vo.setId(entity.getId());
        vo.setScreenName(entity.getScreenName());
        vo.setScreenCode(entity.getScreenCode());
        vo.setDescription(entity.getDescription());
        vo.setStatus(entity.getStatus());
        vo.setCanvasWidth(entity.getCanvasWidth());
        vo.setCanvasHeight(entity.getCanvasHeight());
        vo.setThemeCode(entity.getThemeCode());
        vo.setDraftVersion(entity.getDraftVersion());
        vo.setPublishedVersion(entity.getPublishedVersion());
        vo.setVersion(entity.getVersion());
        vo.setHasUnpublishedChanges(hasUnpublishedChanges(entity));
        vo.setActiveShareCount(activeShareCount);
        vo.setOnlineViewerCount(onlineViewerCount);
        vo.setPublishedTime(entity.getPublishedTime());
        vo.setCreateTime(entity.getCreateTime());
        vo.setUpdateTime(entity.getUpdateTime());
        return vo;
    }

    private static boolean hasUnpublishedChanges(ExtScreen entity) {
        int draft = entity.getDraftVersion() != null ? entity.getDraftVersion() : 0;
        int published = entity.getPublishedVersion() != null ? entity.getPublishedVersion() : 0;
        return draft > published;
    }

    private static void syncCanvasMetadata(ExtScreen entity, ScreenSchema schema) {
        ScreenCanvasConfig canvas = schema.getCanvas();
        entity.setCanvasWidth(canvas.getWidth());
        entity.setCanvasHeight(canvas.getHeight());
        entity.setThemeCode(canvas.getTheme());
    }

    private Long requireEffectiveTenantId() {
        return ScreenContextSupport.requireEffectiveTenantId(tenantPropertiesProvider.getIfAvailable());
    }

    private static String requireTrimmed(String raw, String msg) {
        String trimmed = ScreenContextSupport.trimToNull(raw);
        if (trimmed == null) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_SCHEMA_INVALID, msg);
        }
        return trimmed;
    }

    private static String normalizeImportMode(String rawMode) {
        String trimmed = ScreenContextSupport.trimToNull(rawMode);
        if (trimmed == null) {
            return IMPORT_MODE_CREATE;
        }
        String upper = trimmed.toUpperCase(Locale.ROOT);
        if (!IMPORT_MODE_CREATE.equals(upper) && !IMPORT_MODE_OVERWRITE_DRAFT.equals(upper)) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_IMPORT_INVALID, "不支持的导入模式: " + rawMode);
        }
        return upper;
    }

    private static String normalizeRuntimeMode(String rawMode) {
        String trimmed = ScreenContextSupport.trimToNull(rawMode);
        if (trimmed == null) {
            return "published";
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (!"published".equals(lower) && !"draft".equals(lower)) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_SCHEMA_INVALID, "不支持的运行模式 mode: " + rawMode);
        }
        return lower;
    }

    private record ResolvedModeSchema(String mode, Integer version, ScreenSchema schema) {
    }
}
