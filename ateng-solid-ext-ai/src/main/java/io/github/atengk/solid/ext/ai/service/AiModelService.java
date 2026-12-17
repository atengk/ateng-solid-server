package io.github.atengk.solid.ext.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.ai.rag.rerank.RerankProtocol;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.ai.audit.AiAuditService;
import io.github.atengk.solid.ext.ai.audit.AiAuditWriteCommand;
import io.github.atengk.solid.ext.ai.entity.ExtAiModel;
import io.github.atengk.solid.ext.ai.enums.AiAuditInvokeSource;
import io.github.atengk.solid.ext.ai.enums.AiAuditStatus;
import io.github.atengk.solid.ext.ai.enums.AiModelType;
import io.github.atengk.solid.ext.ai.enums.AiProviderCode;
import io.github.atengk.solid.ext.ai.enums.ExtAiResultCode;
import io.github.atengk.solid.ext.ai.mapper.ExtAiModelMapper;
import io.github.atengk.solid.ext.ai.properties.SolidExtAiProperties;
import io.github.atengk.solid.ext.ai.request.AiModelCreateRequest;
import io.github.atengk.solid.ext.ai.request.AiModelPageQuery;
import io.github.atengk.solid.ext.ai.request.AiModelUpdateRequest;
import io.github.atengk.solid.ext.ai.request.AiStatusUpdateRequest;
import io.github.atengk.solid.ext.ai.support.AiContextSupport;
import io.github.atengk.solid.ext.ai.support.AiEndpointSsrfGuard;
import io.github.atengk.solid.ext.ai.support.AiModelSecretCodec;
import io.github.atengk.solid.ext.ai.support.AiOperatorContext;
import io.github.atengk.solid.ext.ai.support.ExtAiCacheCoordinator;
import io.github.atengk.solid.ext.ai.vo.AiModelDetailVO;
import io.github.atengk.solid.ext.ai.vo.AiModelOptionVO;
import io.github.atengk.solid.ext.ai.vo.AiModelPageItemVO;
import io.github.atengk.solid.ext.ai.vo.AiModelTestResultVO;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * AI 多模型加密托管生命周期服务（支持 {@code CHAT}/{@code EMBEDDING}/{@code RERANK}、平台只读共享、SSRF 双检、已存探活、引用禁删与集群驱逐）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class AiModelService {

    private static final Duration MAX_MODEL_TEST_TIMEOUT = Duration.ofSeconds(10);

    private final ExtAiModelMapper modelMapper;
    private final AiEndpointSsrfGuard ssrfGuard;
    private final AiModelSecretCodec secretCodec;
    private final AiModelProbeExecutor probeExecutor;
    private final ExtAiCacheCoordinator cacheCoordinator;
    private final SolidExtAiProperties properties;
    private final ObjectProvider<AiAuditService> auditServiceProvider;

    /**
     * 向后兼容 6 参数构造方法。
     */
    public AiModelService(
            ExtAiModelMapper modelMapper,
            AiEndpointSsrfGuard ssrfGuard,
            AiModelSecretCodec secretCodec,
            AiModelProbeExecutor probeExecutor,
            ExtAiCacheCoordinator cacheCoordinator,
            SolidExtAiProperties properties
    ) {
        this(modelMapper, ssrfGuard, secretCodec, probeExecutor, cacheCoordinator, properties, null);
    }

    public AiModelService(
            ExtAiModelMapper modelMapper,
            AiEndpointSsrfGuard ssrfGuard,
            AiModelSecretCodec secretCodec,
            AiModelProbeExecutor probeExecutor,
            ExtAiCacheCoordinator cacheCoordinator,
            SolidExtAiProperties properties,
            ObjectProvider<AiAuditService> auditServiceProvider
    ) {
        this.modelMapper = modelMapper;
        this.ssrfGuard = ssrfGuard;
        this.secretCodec = secretCodec;
        this.probeExecutor = probeExecutor;
        this.cacheCoordinator = cacheCoordinator;
        this.properties = properties;
        this.auditServiceProvider = auditServiceProvider;
    }

    /**
     * 分页查询当前工作租户可见 AI 模型列表（含本租户自建与平台只读共享模型，绝不出明文密钥）。
     *
     * @param query    分页与筛选参数
     * @param operator 当前操作人上下文
     * @return 标准分页视图
     */
    public PageResult<AiModelPageItemVO> pageModels(AiModelPageQuery query, AiOperatorContext operator) {
        AiModelPageQuery safeQuery = query != null ? query : new AiModelPageQuery();
        long current = Math.max(1L, safeQuery.getCurrent());
        long size = Math.min(100L, Math.max(1L, safeQuery.getSize()));
        Long workTenantId = operator.workTenantId();

        LambdaQueryWrapper<ExtAiModel> wrapper = Wrappers.lambdaQuery();
        applySourceScopeFilter(wrapper, workTenantId, safeQuery.getSourceScope());
        AiContextSupport.applyContainsLike(wrapper, ExtAiModel::getModelCode, safeQuery.getModelCode());
        AiContextSupport.applyContainsLike(wrapper, ExtAiModel::getModelName, safeQuery.getModelName());

        String rawType = AiContextSupport.trimToNull(safeQuery.getModelType());
        if (rawType != null) {
            wrapper.eq(ExtAiModel::getModelType, parseModelTypeStrict(rawType).name());
        }
        String rawProvider = AiContextSupport.trimToNull(safeQuery.getProviderCode());
        if (rawProvider != null) {
            wrapper.eq(ExtAiModel::getProviderCode, parseProviderCodeStrict(rawProvider).name());
        }
        if (safeQuery.getStatus() != null) {
            wrapper.eq(ExtAiModel::getStatus, safeQuery.getStatus());
        }
        wrapper.orderByDesc(ExtAiModel::getTenantId)
                .orderByDesc(ExtAiModel::getUpdateTime)
                .orderByDesc(ExtAiModel::getId);

        Page<ExtAiModel> page = TenantContextHolder.runWithoutTenant(
                () -> modelMapper.selectPage(new Page<>(current, size), wrapper)
        );
        if (CollectionUtils.isEmpty(page.getRecords())) {
            return PageResult.empty(current, size);
        }
        return AiContextSupport.toPageResult(page, entity -> toPageItemVO(entity, operator));
    }

    /**
     * 查询当前工作租户可见启用模型轻量选项（按 {@code modelType} 可选过滤，含维度与参考单价，零凭据）。
     *
     * @param modelType 可选模型类型筛选
     * @param operator  当前操作人上下文
     * @return 模型轻量选项集合
     */
    public List<AiModelOptionVO> listModelOptions(String modelType, AiOperatorContext operator) {
        Long workTenantId = operator.workTenantId();
        LambdaQueryWrapper<ExtAiModel> wrapper = Wrappers.lambdaQuery();
        applySourceScopeFilter(wrapper, workTenantId, AiContextSupport.SOURCE_SCOPE_ALL);
        wrapper.eq(ExtAiModel::getStatus, 0);

        String rawType = AiContextSupport.trimToNull(modelType);
        if (rawType != null) {
            wrapper.eq(ExtAiModel::getModelType, parseModelTypeStrict(rawType).name());
        }
        wrapper.orderByDesc(ExtAiModel::getTenantId)
                .orderByAsc(ExtAiModel::getModelName)
                .orderByAsc(ExtAiModel::getId);

        List<ExtAiModel> rows = TenantContextHolder.runWithoutTenant(() -> modelMapper.selectList(wrapper));
        if (CollectionUtils.isEmpty(rows)) {
            return Collections.emptyList();
        }
        return rows.stream().map(this::toOptionVO).toList();
    }

    /**
     * 查询单个可见 AI 模型详情（仅出脱敏掩码与请求头键名列表，严禁输出明文凭据）。
     *
     * @param id       模型主键
     * @param operator 当前操作人上下文
     * @return 模型详情视图
     */
    public AiModelDetailVO getModelDetail(Long id, AiOperatorContext operator) {
        ExtAiModel entity = requireVisibleModel(id, operator.workTenantId());
        return toDetailVO(entity, operator);
    }

    /**
     * 新建 AI 模型并加密托管访问密钥与附加请求头。
     *
     * @param request  新建模型请求体
     * @param operator 当前操作人上下文
     * @return 新建后的模型详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public AiModelDetailVO createModel(AiModelCreateRequest request, AiOperatorContext operator) {
        Long workTenantId = operator.workTenantId();
        String safeCode = AiContextSupport.requireValidCode(request.getModelCode(), "模型编码");
        String safeName = AiContextSupport.requireNonBlankText(request.getModelName(), 120, "模型名称");
        AiModelType modelType = parseModelTypeStrict(request.getModelType());
        AiProviderCode providerCode = resolveProviderCodeOrDefault(request.getProviderCode());
        String safeIdentifier = AiContextSupport.requireNonBlankText(request.getModelIdentifier(), 128, "模型标识");

        boolean shareFlag = Boolean.TRUE.equals(request.getPlatformShared());
        if (shareFlag && !operator.isPlatformNonObserving()) {
            throw new BusinessException(
                    ExtAiResultCode.AI_PLATFORM_MODEL_READONLY,
                    "仅平台零租户非观察态允许设置平台只读共享模型"
            );
        }

        // 1. 强校验必填明文密钥与地址 SSRF 防线
        String rawApiKey = AiContextSupport.requireNonBlankText(request.getApiKey(), 512, "模型访问密钥");
        if (rawApiKey.contains("****")) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "新建模型时访问密钥不能传入脱敏掩码");
        }
        String normalizedBaseUrl = ssrfGuard.validateAndNormalizeBaseUrl(request.getBaseUrl());

        // 2. 按模型类型强校验维度或重排协议参数
        Integer dimension = resolveEmbeddingDimension(modelType, request.getEmbeddingDimension(), true);
        String rerankProtocol = resolveRerankProtocol(modelType, request.getRerankProtocol());
        Map<String, String> cleanHeaders = secretCodec.sanitizeNewCustomHeaders(request.getCustomHeaders());

        // 3. 校验同工作租户模型编码唯一性
        Long exists = TenantContextHolder.runWithTenant(workTenantId, () -> modelMapper.selectCount(
                Wrappers.<ExtAiModel>lambdaQuery()
                        .eq(ExtAiModel::getTenantId, workTenantId)
                        .eq(ExtAiModel::getModelCode, safeCode)
        ));
        if (exists != null && exists > 0L) {
            throw new BusinessException(ExtAiResultCode.AI_MODEL_CODE_EXISTS);
        }

        ExtAiModel entity = new ExtAiModel();
        entity.setTenantId(workTenantId);
        entity.setModelCode(safeCode);
        entity.setModelName(safeName);
        entity.setModelType(modelType.name());
        entity.setProviderCode(providerCode.name());
        entity.setBaseUrl(normalizedBaseUrl);
        entity.setModelIdentifier(safeIdentifier);
        entity.setApiKeyEncrypted(rawApiKey);
        entity.setApiKeyMasked(secretCodec.maskApiKey(rawApiKey));
        entity.setCustomHeadersEncrypted(secretCodec.encodeCustomHeaders(cleanHeaders));
        entity.setEmbeddingDimension(dimension);
        entity.setRerankProtocol(rerankProtocol);
        entity.setMaxContextTokens(resolvePositiveOrDefault(request.getMaxContextTokens(), 8192));
        entity.setSupportsReasoning(Boolean.TRUE.equals(request.getSupportsReasoning()) ? 1 : 0);
        entity.setInputPricePerMillion(nonNegativePrice(request.getInputPricePerMillion()));
        entity.setOutputPricePerMillion(nonNegativePrice(request.getOutputPricePerMillion()));
        entity.setTimeoutSeconds(resolveTimeoutSeconds(request.getTimeoutSeconds(), 60));
        entity.setPlatformShared(shareFlag ? 1 : 0);
        entity.setStatus(resolveStatusOnCreate(request.getStatus(), request.getEnabled()));
        entity.setRemark(AiContextSupport.trimToNull(request.getRemark()));

        try {
            TenantContextHolder.runWithTenant(workTenantId, () -> modelMapper.insert(entity));
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(ExtAiResultCode.AI_MODEL_CODE_EXISTS, ex);
        }

        cacheCoordinator.evictModelAfterCommit(entity.getId());
        return toDetailVO(requireVisibleModel(entity.getId(), workTenantId), operator);
    }

    /**
     * 更新既有模型配置（留空或传掩码哨兵原封保留旧密文；业务租户与观察态严禁修改平台共享模型）。
     *
     * @param id       模型主键
     * @param request  更新请求体
     * @param operator 当前操作人上下文
     * @return 更新后的模型详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public AiModelDetailVO updateModel(Long id, AiModelUpdateRequest request, AiOperatorContext operator) {
        ExtAiModel existing = requireManageableModel(id, operator);
        AiModelType modelType = AiModelType.valueOf(existing.getModelType());

        if (request.getPlatformShared() != null) {
            boolean wantShare = Boolean.TRUE.equals(request.getPlatformShared());
            if (!operator.isPlatformNonObserving() && wantShare) {
                throw new BusinessException(
                        ExtAiResultCode.AI_PLATFORM_MODEL_READONLY,
                        "仅平台零租户非观察态允许设置平台只读共享模型"
                );
            }
            if (operator.isPlatformNonObserving()) {
                existing.setPlatformShared(wantShare ? 1 : 0);
            }
        }
        if (StringUtils.hasText(request.getModelName())) {
            existing.setModelName(AiContextSupport.requireNonBlankText(request.getModelName(), 120, "模型名称"));
        }
        if (StringUtils.hasText(request.getProviderCode())) {
            existing.setProviderCode(parseProviderCodeStrict(request.getProviderCode()).name());
        }
        if (StringUtils.hasText(request.getBaseUrl())) {
            existing.setBaseUrl(ssrfGuard.validateAndNormalizeBaseUrl(request.getBaseUrl()));
        }
        if (StringUtils.hasText(request.getModelIdentifier())) {
            existing.setModelIdentifier(
                    AiContextSupport.requireNonBlankText(request.getModelIdentifier(), 128, "模型标识")
            );
        }

        // 只写掩码策略：留空、空白或与脱敏掩码一致时原封保留库中既有加密密钥
        if (!secretCodec.isPreserveKeySentinel(request.getApiKey(), existing.getApiKeyMasked())) {
            String newApiKey = AiContextSupport.requireNonBlankText(request.getApiKey(), 512, "模型访问密钥");
            existing.setApiKeyEncrypted(newApiKey);
            existing.setApiKeyMasked(secretCodec.maskApiKey(newApiKey));
        }

        if (request.getCustomHeaders() != null
                || !CollectionUtils.isEmpty(request.getRemoveHeaderKeys())
                || Boolean.TRUE.equals(request.getClearCustomHeaders())) {
            existing.setCustomHeadersEncrypted(secretCodec.mergeCustomHeaders(
                    existing.getCustomHeadersEncrypted(),
                    request.getCustomHeaders(),
                    request.getRemoveHeaderKeys(),
                    request.getClearCustomHeaders()
            ));
        }

        if (modelType == AiModelType.EMBEDDING && request.getEmbeddingDimension() != null) {
            existing.setEmbeddingDimension(resolveEmbeddingDimension(modelType, request.getEmbeddingDimension(), true));
        } else if (modelType == AiModelType.RERANK && StringUtils.hasText(request.getRerankProtocol())) {
            existing.setRerankProtocol(resolveRerankProtocol(modelType, request.getRerankProtocol()));
        }

        if (request.getMaxContextTokens() != null) {
            existing.setMaxContextTokens(resolvePositiveOrDefault(request.getMaxContextTokens(), 8192));
        }
        if (request.getSupportsReasoning() != null) {
            existing.setSupportsReasoning(Boolean.TRUE.equals(request.getSupportsReasoning()) ? 1 : 0);
        }
        if (request.getInputPricePerMillion() != null) {
            existing.setInputPricePerMillion(nonNegativePrice(request.getInputPricePerMillion()));
        }
        if (request.getOutputPricePerMillion() != null) {
            existing.setOutputPricePerMillion(nonNegativePrice(request.getOutputPricePerMillion()));
        }
        if (request.getTimeoutSeconds() != null) {
            existing.setTimeoutSeconds(resolveTimeoutSeconds(request.getTimeoutSeconds(), 60));
        }
        if (request.getStatus() != null || request.getEnabled() != null) {
            existing.setStatus(resolveStatusOnCreate(request.getStatus(), request.getEnabled()));
        }
        if (request.getRemark() != null) {
            existing.setRemark(AiContextSupport.trimToNull(request.getRemark()));
        }

        TenantContextHolder.runWithTenant(existing.getTenantId(), () -> modelMapper.updateById(existing));
        cacheCoordinator.evictModelAfterCommit(id);
        return toDetailVO(requireVisibleModel(id, operator.workTenantId()), operator);
    }

    /**
     * 切换模型启用 / 停用状态并在事务提交后驱逐全集群连接池缓存。
     *
     * @param id       模型主键
     * @param request  启停请求体
     * @param operator 当前操作人上下文
     * @return 更新后的模型详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public AiModelDetailVO updateStatus(Long id, AiStatusUpdateRequest request, AiOperatorContext operator) {
        ExtAiModel existing = requireManageableModel(id, operator);
        int targetStatus = request != null ? request.resolveStatus() : existing.getStatus();
        existing.setStatus(targetStatus);
        TenantContextHolder.runWithTenant(existing.getTenantId(), () -> modelMapper.updateById(existing));
        cacheCoordinator.evictModelAfterCommit(id);
        return toDetailVO(requireVisibleModel(id, operator.workTenantId()), operator);
    }

    /**
     * 软删指定 AI 模型（强制校验未被任何未删知识库、助手或配额规则引用）。
     *
     * @param rawIds   逗号分隔的模型主键串
     * @param operator 当前操作人上下文
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteModels(String rawIds, AiOperatorContext operator) {
        List<Long> ids = AiContextSupport.parseIds(rawIds, "模型主键");
        for (Long id : ids) {
            ExtAiModel existing = requireManageableModel(id, operator);
            long totalRefs = modelMapper.countActiveKbReferences(id)
                    + modelMapper.countActiveAssistantReferences(id)
                    + modelMapper.countQuotaPolicyReferences(id);
            if (totalRefs > 0L) {
                throw new BusinessException(ExtAiResultCode.AI_MODEL_IN_USE);
            }
            TenantContextHolder.runWithTenant(existing.getTenantId(), () -> modelMapper.deleteById(id));
            cacheCoordinator.evictModelAfterCommit(id);
        }
    }

    /**
     * 对已落库且具备管理权的模型 ID 发起最小化受限连通性探活（强限 10 秒超时、运行期 SSRF 复检、严禁外部未存 URL 探测）。
     *
     * @param id       已落库模型主键
     * @param operator 当前操作人上下文
     * @return 探活结果视图
     */
    public AiModelTestResultVO testModel(Long id, AiOperatorContext operator) {
        ExtAiModel existing = requireManageableModel(id, operator);
        String normalizedBaseUrl = ssrfGuard.validateAndNormalizeBaseUrl(existing.getBaseUrl());
        Duration timeout = resolveEffectiveProbeTimeout();
        long startNs = System.nanoTime();
        try {
            AiModelTestResultVO result = probeExecutor.probe(existing, normalizedBaseUrl, timeout);
            long latencyMs = result != null && result.getLatencyMs() != null
                    ? result.getLatencyMs()
                    : Math.max(1L, (System.nanoTime() - startNs) / 1_000_000L);
            boolean ok = result != null && Boolean.TRUE.equals(result.getReachable());
            recordModelTestAudit(operator, existing, ok, latencyMs, result != null ? result.getMessage() : null, null);
            return result;
        } catch (BusinessException ex) {
            long latencyMs = Math.max(1L, (System.nanoTime() - startNs) / 1_000_000L);
            String code = ex.getResultCode() != null ? String.valueOf(ex.getResultCode().getCode()) : null;
            recordModelTestAudit(operator, existing, false, latencyMs, null, code + ":" + ex.getMessage());
            throw ex;
        } catch (RuntimeException ex) {
            long latencyMs = Math.max(1L, (System.nanoTime() - startNs) / 1_000_000L);
            recordModelTestAudit(operator, existing, false, latencyMs, null, ex.getMessage());
            throw ex;
        }
    }

    private void recordModelTestAudit(
            AiOperatorContext operator,
            ExtAiModel model,
            boolean reachable,
            long latencyMs,
            String responseSummary,
            String errorMessage
    ) {
        AiAuditService auditService = auditServiceProvider != null ? auditServiceProvider.getIfAvailable() : null;
        if (auditService == null || operator == null || model == null) {
            return;
        }
        auditService.recordAudit(AiAuditWriteCommand.builder()
                .tenantId(operator.workTenantId())
                .userId(operator.userId())
                .username(operator.username())
                .invokeSource(AiAuditInvokeSource.MODEL_TEST)
                .modelId(model.getId())
                .modelCode(model.getModelCode())
                .modelType(model.getModelType())
                .rawPrompt("PROBE:" + model.getModelIdentifier())
                .rawResponse(responseSummary)
                .durationMs(latencyMs)
                .status(reachable ? AiAuditStatus.SUCCESS : AiAuditStatus.ERROR)
                .errorCode(reachable ? null : String.valueOf(ExtAiResultCode.AI_MODEL_TEST_FAILED.getCode()))
                .errorMessage(errorMessage)
                .build());
    }

    private Duration resolveEffectiveProbeTimeout() {
        Duration configured = properties != null ? properties.getModelTestTimeout() : null;
        if (configured == null || configured.isNegative() || configured.isZero()
                || configured.compareTo(MAX_MODEL_TEST_TIMEOUT) > 0) {
            return MAX_MODEL_TEST_TIMEOUT;
        }
        return configured;
    }

    private ExtAiModel requireVisibleModel(Long id, Long workTenantId) {
        if (id == null || id <= 0L) {
            throw new BusinessException(ExtAiResultCode.AI_MODEL_NOT_FOUND);
        }
        ExtAiModel entity = modelMapper.selectActiveByIdWithoutTenant(id);
        if (entity == null || !isVisibleToTenant(entity, workTenantId)) {
            throw new BusinessException(ExtAiResultCode.AI_MODEL_NOT_FOUND);
        }
        return entity;
    }

    private ExtAiModel requireManageableModel(Long id, AiOperatorContext operator) {
        ExtAiModel entity = requireVisibleModel(id, operator.workTenantId());
        if (isPlatformSharedRow(entity)) {
            if (!operator.isPlatformNonObserving()) {
                throw new BusinessException(ExtAiResultCode.AI_PLATFORM_MODEL_READONLY);
            }
            return entity;
        }
        if (!operator.workTenantId().equals(entity.getTenantId())) {
            throw new BusinessException(ExtAiResultCode.AI_MODEL_NOT_FOUND);
        }
        return entity;
    }

    private boolean canManage(ExtAiModel entity, AiOperatorContext operator) {
        if (entity == null || operator == null) {
            return false;
        }
        if (isPlatformSharedRow(entity)) {
            return operator.isPlatformNonObserving();
        }
        return operator.workTenantId().equals(entity.getTenantId());
    }

    private static boolean isVisibleToTenant(ExtAiModel entity, Long workTenantId) {
        if (entity == null || workTenantId == null) {
            return false;
        }
        return workTenantId.equals(entity.getTenantId()) || isPlatformSharedRow(entity);
    }

    private static boolean isPlatformSharedRow(ExtAiModel entity) {
        return SolidConstants.PLATFORM_TENANT_ID.equals(entity.getTenantId())
                && Integer.valueOf(1).equals(entity.getPlatformShared());
    }

    private static void applySourceScopeFilter(
            LambdaQueryWrapper<ExtAiModel> wrapper,
            Long workTenantId,
            String rawScope
    ) {
        String scope = AiContextSupport.trimToNull(rawScope);
        String normalizedScope = scope != null ? scope.toUpperCase(Locale.ROOT) : AiContextSupport.SOURCE_SCOPE_ALL;
        switch (normalizedScope) {
            case AiContextSupport.SOURCE_SCOPE_TENANT -> wrapper.eq(ExtAiModel::getTenantId, workTenantId);
            case AiContextSupport.SOURCE_SCOPE_PLATFORM_SHARED -> wrapper
                    .eq(ExtAiModel::getTenantId, SolidConstants.PLATFORM_TENANT_ID)
                    .eq(ExtAiModel::getPlatformShared, 1);
            case AiContextSupport.SOURCE_SCOPE_ALL -> wrapper.and(q -> q
                    .eq(ExtAiModel::getTenantId, workTenantId)
                    .or(shared -> shared
                            .eq(ExtAiModel::getTenantId, SolidConstants.PLATFORM_TENANT_ID)
                            .eq(ExtAiModel::getPlatformShared, 1)));
            default -> throw new BusinessException(
                    CommonResultCode.BAD_REQUEST,
                    "不支持的来源筛选范围: " + rawScope + "，仅允许 ALL / TENANT / PLATFORM_SHARED"
            );
        }
    }

    private static AiModelType parseModelTypeStrict(String raw) {
        String trimmed = AiContextSupport.trimToNull(raw);
        if (trimmed == null) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "模型类型不能为空");
        }
        String upper = trimmed.toUpperCase(Locale.ROOT);
        for (AiModelType type : AiModelType.values()) {
            if (type.name().equals(upper)) {
                return type;
            }
        }
        throw new BusinessException(
                CommonResultCode.BAD_REQUEST,
                "不支持的模型类型: " + trimmed + "，仅允许 CHAT / EMBEDDING / RERANK"
        );
    }

    private static AiProviderCode resolveProviderCodeOrDefault(String raw) {
        String trimmed = AiContextSupport.trimToNull(raw);
        if (trimmed == null) {
            return AiProviderCode.OPENAI_COMPATIBLE;
        }
        return parseProviderCodeStrict(trimmed);
    }

    private static AiProviderCode parseProviderCodeStrict(String raw) {
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        for (AiProviderCode code : AiProviderCode.values()) {
            if (code.name().equals(upper)) {
                return code;
            }
        }
        throw new BusinessException(CommonResultCode.BAD_REQUEST, "不支持的供应协议类型: " + raw);
    }

    private static Integer resolveEmbeddingDimension(AiModelType modelType, Integer requested, boolean required) {
        if (modelType != AiModelType.EMBEDDING) {
            return null;
        }
        if (requested == null || requested <= 0) {
            if (required) {
                throw new BusinessException(CommonResultCode.BAD_REQUEST, "EMBEDDING 模型必须填写正整数向量维度");
            }
            return null;
        }
        return requested;
    }

    private static String resolveRerankProtocol(AiModelType modelType, String rawProtocol) {
        if (modelType != AiModelType.RERANK) {
            return null;
        }
        String trimmed = AiContextSupport.trimToNull(rawProtocol);
        if (trimmed == null) {
            return RerankProtocol.AUTO.name();
        }
        String upper = trimmed.toUpperCase(Locale.ROOT);
        for (RerankProtocol protocol : RerankProtocol.values()) {
            if (protocol.name().equals(upper)) {
                return protocol.name();
            }
        }
        throw new BusinessException(
                CommonResultCode.BAD_REQUEST,
                "不支持的重排协议: " + trimmed + "，仅允许 AUTO / OPENAI_COMPATIBLE / DASHSCOPE"
        );
    }

    private static int resolvePositiveOrDefault(Integer value, int fallback) {
        return value != null && value > 0 ? value : fallback;
    }

    private static int resolveTimeoutSeconds(Integer value, int fallback) {
        if (value == null || value <= 0) {
            return fallback;
        }
        return Math.min(value, 600);
    }

    private static BigDecimal nonNegativePrice(BigDecimal price) {
        if (price == null) {
            return BigDecimal.ZERO;
        }
        if (price.compareTo(BigDecimal.ZERO) < 0) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "百万 Token 单价不能为负数");
        }
        return price;
    }

    private static int resolveStatusOnCreate(Integer status, Boolean enabled) {
        if (status != null) {
            return status == 1 ? 1 : 0;
        }
        if (enabled != null) {
            return Boolean.TRUE.equals(enabled) ? 0 : 1;
        }
        return 0;
    }

    private AiModelPageItemVO toPageItemVO(ExtAiModel entity, AiOperatorContext operator) {
        boolean shared = isPlatformSharedRow(entity);
        return AiModelPageItemVO.builder()
                .id(entity.getId())
                .tenantId(entity.getTenantId())
                .modelCode(entity.getModelCode())
                .modelName(entity.getModelName())
                .modelType(entity.getModelType())
                .providerCode(entity.getProviderCode())
                .baseUrl(entity.getBaseUrl())
                .modelIdentifier(entity.getModelIdentifier())
                .apiKeyMasked(entity.getApiKeyMasked())
                .hasApiKey(StringUtils.hasText(entity.getApiKeyEncrypted()))
                .customHeaderKeys(secretCodec.extractHeaderKeys(entity.getCustomHeadersEncrypted()))
                .embeddingDimension(entity.getEmbeddingDimension())
                .rerankProtocol(entity.getRerankProtocol())
                .maxContextTokens(entity.getMaxContextTokens())
                .supportsReasoning(Integer.valueOf(1).equals(entity.getSupportsReasoning()))
                .inputPricePerMillion(entity.getInputPricePerMillion())
                .outputPricePerMillion(entity.getOutputPricePerMillion())
                .timeoutSeconds(entity.getTimeoutSeconds())
                .platformShared(Integer.valueOf(1).equals(entity.getPlatformShared()))
                .shared(shared && !operator.isPlatformNonObserving())
                .canManage(canManage(entity, operator))
                .status(entity.getStatus())
                .enabled(Integer.valueOf(0).equals(entity.getStatus()))
                .remark(entity.getRemark())
                .createTime(entity.getCreateTime())
                .updateTime(entity.getUpdateTime())
                .build();
    }

    private AiModelDetailVO toDetailVO(ExtAiModel entity, AiOperatorContext operator) {
        boolean shared = isPlatformSharedRow(entity);
        return AiModelDetailVO.builder()
                .id(entity.getId())
                .tenantId(entity.getTenantId())
                .modelCode(entity.getModelCode())
                .modelName(entity.getModelName())
                .modelType(entity.getModelType())
                .providerCode(entity.getProviderCode())
                .baseUrl(entity.getBaseUrl())
                .modelIdentifier(entity.getModelIdentifier())
                .apiKeyMasked(entity.getApiKeyMasked())
                .hasApiKey(StringUtils.hasText(entity.getApiKeyEncrypted()))
                .customHeaderKeys(secretCodec.extractHeaderKeys(entity.getCustomHeadersEncrypted()))
                .embeddingDimension(entity.getEmbeddingDimension())
                .rerankProtocol(entity.getRerankProtocol())
                .maxContextTokens(entity.getMaxContextTokens())
                .supportsReasoning(Integer.valueOf(1).equals(entity.getSupportsReasoning()))
                .inputPricePerMillion(entity.getInputPricePerMillion())
                .outputPricePerMillion(entity.getOutputPricePerMillion())
                .timeoutSeconds(entity.getTimeoutSeconds())
                .platformShared(Integer.valueOf(1).equals(entity.getPlatformShared()))
                .shared(shared && !operator.isPlatformNonObserving())
                .canManage(canManage(entity, operator))
                .status(entity.getStatus())
                .enabled(Integer.valueOf(0).equals(entity.getStatus()))
                .remark(entity.getRemark())
                .version(entity.getVersion())
                .createBy(entity.getCreateBy())
                .createTime(entity.getCreateTime())
                .updateTime(entity.getUpdateTime())
                .build();
    }

    private AiModelOptionVO toOptionVO(ExtAiModel entity) {
        return AiModelOptionVO.builder()
                .id(entity.getId())
                .modelCode(entity.getModelCode())
                .modelName(entity.getModelName())
                .modelType(entity.getModelType())
                .providerCode(entity.getProviderCode())
                .embeddingDimension(entity.getEmbeddingDimension())
                .supportsReasoning(Integer.valueOf(1).equals(entity.getSupportsReasoning()))
                .inputPricePerMillion(entity.getInputPricePerMillion())
                .outputPricePerMillion(entity.getOutputPricePerMillion())
                .platformShared(Integer.valueOf(1).equals(entity.getPlatformShared()))
                .shared(isPlatformSharedRow(entity))
                .build();
    }
}
