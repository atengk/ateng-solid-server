package io.github.atengk.solid.ext.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.ai.entity.ExtAiKb;
import io.github.atengk.solid.ext.ai.entity.ExtAiKbDoc;
import io.github.atengk.solid.ext.ai.entity.ExtAiModel;
import io.github.atengk.solid.ext.ai.enums.AiKbRebuildStatus;
import io.github.atengk.solid.ext.ai.enums.AiKbRetrievalMode;
import io.github.atengk.solid.ext.ai.enums.AiKbSplitterType;
import io.github.atengk.solid.ext.ai.enums.AiModelType;
import io.github.atengk.solid.ext.ai.enums.AiVisibilityScope;
import io.github.atengk.solid.ext.ai.enums.ExtAiResultCode;
import io.github.atengk.solid.ext.ai.mapper.ExtAiKbDocMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiKbMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiModelMapper;
import io.github.atengk.solid.ext.ai.properties.SolidExtAiProperties;
import io.github.atengk.solid.ext.ai.rag.AiKbIngestionExecutor;
import io.github.atengk.solid.ext.ai.rag.AiRagRetrievalService;
import io.github.atengk.solid.ext.ai.rag.DbBoundedVectorIndexCache;
import io.github.atengk.solid.ext.ai.request.AiKbCreateRequest;
import io.github.atengk.solid.ext.ai.request.AiKbPageQuery;
import io.github.atengk.solid.ext.ai.request.AiKbRebuildRequest;
import io.github.atengk.solid.ext.ai.request.AiKbSearchTestRequest;
import io.github.atengk.solid.ext.ai.request.AiKbUpdateRequest;
import io.github.atengk.solid.ext.ai.support.AiContextSupport;
import io.github.atengk.solid.ext.ai.support.AiOperatorContext;
import io.github.atengk.solid.ext.ai.support.AiVisibilityEvaluator;
import io.github.atengk.solid.ext.ai.vo.AiKbDetailVO;
import io.github.atengk.solid.ext.ai.vo.AiKbOptionVO;
import io.github.atengk.solid.ext.ai.vo.AiKbPageItemVO;
import io.github.atengk.solid.ext.ai.vo.AiKbSearchHitVO;
import io.github.atengk.solid.ext.ai.vo.AiKbSearchTestVO;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * AI 知识库定义、严禁跨租户共享、可见性过滤、原子换模重建及单库召回测试服务。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RequiredArgsConstructor
public class AiKbService {

    private final ExtAiKbMapper kbMapper;
    private final ExtAiKbDocMapper docMapper;
    private final ExtAiModelMapper modelMapper;
    private final AiVisibilityEvaluator visibilityEvaluator;
    private final DbBoundedVectorIndexCache dbIndexCache;
    private final AiKbIngestionExecutor ingestionExecutor;
    private final AiRagRetrievalService ragRetrievalService;
    private final SolidExtAiProperties properties;
    private final ObjectMapper objectMapper;

    /**
     * 分页查询当前工作租户下调用人有权访问的知识库列表。
     *
     * @param query    分页及筛选参数
     * @param operator 当前操作人上下文
     * @return 标准分页结果
     */
    public PageResult<AiKbPageItemVO> pageKbs(AiKbPageQuery query, AiOperatorContext operator) {
        AiKbPageQuery safeQuery = query != null ? query : new AiKbPageQuery();
        long current = Math.max(1L, safeQuery.getCurrent());
        long size = Math.min(100L, Math.max(1L, safeQuery.getSize()));
        Long workTenantId = operator.workTenantId();

        LambdaQueryWrapper<ExtAiKb> wrapper = Wrappers.<ExtAiKb>lambdaQuery()
                .eq(ExtAiKb::getTenantId, workTenantId);
        AiContextSupport.applyContainsLike(wrapper, ExtAiKb::getKbCode, safeQuery.getKbCode());
        AiContextSupport.applyContainsLike(wrapper, ExtAiKb::getKbName, safeQuery.getKbName());
        if (StringUtils.hasText(safeQuery.getRetrievalMode())) {
            wrapper.eq(ExtAiKb::getRetrievalMode, parseRetrievalModeStrict(safeQuery.getRetrievalMode()).name());
        }
        if (StringUtils.hasText(safeQuery.getRebuildStatus())) {
            wrapper.eq(ExtAiKb::getRebuildStatus, parseRebuildStatusStrict(safeQuery.getRebuildStatus()).name());
        }
        if (safeQuery.getStatus() != null) {
            wrapper.eq(ExtAiKb::getStatus, safeQuery.getStatus());
        }
        if (StringUtils.hasText(safeQuery.getVisibilityScope())) {
            wrapper.eq(ExtAiKb::getVisibilityScope, parseVisibilityScopeStrict(safeQuery.getVisibilityScope()).name());
        }
        wrapper.orderByDesc(ExtAiKb::getUpdateTime).orderByDesc(ExtAiKb::getId);

        List<ExtAiKb> allRows = TenantContextHolder.runWithTenant(workTenantId, () -> kbMapper.selectList(wrapper));
        if (CollectionUtils.isEmpty(allRows)) {
            return PageResult.empty(current, size);
        }

        List<ExtAiKb> visibleRows = filterVisibleKbs(allRows, operator);
        if (visibleRows.isEmpty()) {
            return PageResult.empty(current, size);
        }

        Map<Long, String> modelNameMap = loadModelNames(visibleRows);
        int fromIdx = (int) Math.min(visibleRows.size(), (current - 1L) * size);
        int toIdx = (int) Math.min(visibleRows.size(), fromIdx + size);
        List<AiKbPageItemVO> pageRecords = fromIdx >= toIdx
                ? Collections.emptyList()
                : visibleRows.subList(fromIdx, toIdx).stream()
                        .map(kb -> toPageItemVO(kb, modelNameMap))
                        .toList();
        long pages = (visibleRows.size() + size - 1L) / size;
        return PageResult.of(pageRecords, visibleRows.size(), current, size, pages);
    }

    /**
     * 查询当前工作租户与调用人可见且启用的知识库轻量下拉选项（供助手配置绑定）。
     *
     * @param operator 当前操作人上下文
     * @return 可见启用知识库选项列表
     */
    public List<AiKbOptionVO> listKbOptions(AiOperatorContext operator) {
        Long workTenantId = operator.workTenantId();
        LambdaQueryWrapper<ExtAiKb> wrapper = Wrappers.<ExtAiKb>lambdaQuery()
                .eq(ExtAiKb::getTenantId, workTenantId)
                .eq(ExtAiKb::getStatus, 0)
                .orderByAsc(ExtAiKb::getKbName)
                .orderByAsc(ExtAiKb::getId);
        List<ExtAiKb> rows = TenantContextHolder.runWithTenant(workTenantId, () -> kbMapper.selectList(wrapper));
        if (CollectionUtils.isEmpty(rows)) {
            return Collections.emptyList();
        }
        return filterVisibleKbs(rows, operator).stream()
                .map(kb -> AiKbOptionVO.builder()
                        .id(kb.getId())
                        .kbCode(kb.getKbCode())
                        .kbName(kb.getKbName())
                        .retrievalMode(kb.getRetrievalMode())
                        .embeddingModelId(kb.getEmbeddingModelId())
                        .embeddingDimension(kb.getEmbeddingDimension())
                        .visibilityScope(kb.getVisibilityScope())
                        .docCount(kb.getDocCount())
                        .chunkCount(kb.getChunkCount())
                        .build())
                .toList();
    }

    /**
     * 查询单个可见知识库详情及容量指标。
     *
     * @param id       知识库主键
     * @param operator 当前操作人上下文
     * @return 知识库详情视图
     */
    public AiKbDetailVO getKbDetail(Long id, AiOperatorContext operator) {
        ExtAiKb kb = requireVisibleKb(id, operator);
        return toDetailVO(kb);
    }

    /**
     * 新建知识库（锁定检索模式、嵌入模型与维度快照；严禁跨租户共享）。
     *
     * @param request  新建请求体
     * @param operator 当前操作人上下文
     * @return 新建后的知识库详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public AiKbDetailVO createKb(AiKbCreateRequest request, AiOperatorContext operator) {
        Long workTenantId = operator.workTenantId();
        String safeCode = AiContextSupport.requireValidCode(request.getKbCode(), "知识库编码");
        String safeName = AiContextSupport.requireNonBlankText(request.getKbName(), 120, "知识库名称");

        AiKbRetrievalMode mode = resolveRetrievalModeOrDefault(request.getRetrievalMode());
        Long modelId = null;
        int dimension = 0;
        if (mode == AiKbRetrievalMode.HYBRID) {
            ExtAiModel embModel = requireVisibleEnabledEmbeddingModel(request.getEmbeddingModelId(), workTenantId);
            modelId = embModel.getId();
            dimension = embModel.getEmbeddingDimension();
        }

        AiKbSplitterType splitterType = resolveSplitterTypeOrDefault(request.getSplitterType());
        int chunkSize = resolveChunkSizeOrDefault(request.getChunkSize());
        int chunkOverlap = resolveChunkOverlapOrDefault(request.getChunkOverlap(), chunkSize);
        AiVisibilityScope visibilityScope = resolveVisibilityScopeOrDefault(request.getVisibilityScope());
        VisibilityBinding visibilityBinding = resolveVisibilityBinding(
                visibilityScope, request.getVisibilityDeptIds(), request.getVisibilityRoleIds()
        );

        Long exists = TenantContextHolder.runWithTenant(workTenantId, () -> kbMapper.selectCount(
                Wrappers.<ExtAiKb>lambdaQuery()
                        .eq(ExtAiKb::getTenantId, workTenantId)
                        .eq(ExtAiKb::getKbCode, safeCode)
        ));
        if (exists != null && exists > 0L) {
            throw new BusinessException(CommonResultCode.CONFLICT, "当前租户下已存在相同知识库编码: " + safeCode);
        }

        ExtAiKb entity = new ExtAiKb();
        entity.setTenantId(workTenantId);
        entity.setKbCode(safeCode);
        entity.setKbName(safeName);
        entity.setDescription(AiContextSupport.trimToNull(request.getDescription()));
        entity.setRetrievalMode(mode.name());
        entity.setEmbeddingModelId(modelId);
        entity.setEmbeddingDimension(dimension);
        entity.setSplitterType(splitterType.name());
        entity.setChunkSize(chunkSize);
        entity.setChunkOverlap(chunkOverlap);
        entity.setActiveIndexVersion(1);
        entity.setRebuildingIndexVersion(null);
        entity.setRebuildStatus(AiKbRebuildStatus.IDLE.name());
        entity.setVisibilityScope(visibilityScope.name());
        entity.setVisibilityDeptIdsJson(visibilityBinding.deptIdsJson());
        entity.setVisibilityRoleIdsJson(visibilityBinding.roleIdsJson());
        entity.setOwnerUserId(operator.userId());
        entity.setDocCount(0);
        entity.setChunkCount(0);
        entity.setStatus(resolveStatusOnCreate(request.getStatus(), request.getEnabled()));

        try {
            TenantContextHolder.runWithTenant(workTenantId, () -> kbMapper.insert(entity));
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(CommonResultCode.CONFLICT, "知识库编码在当前租户下已存在", ex);
        }
        return toDetailVO(requireVisibleKb(entity.getId(), operator));
    }

    /**
     * 更新知识库常规属性与可见范围（严禁就地改换检索模式、嵌入模型或维度，违者明确拒止引导走重建接口）。
     *
     * @param id       知识库主键
     * @param request  更新请求体
     * @param operator 当前操作人上下文
     * @return 更新后的知识库详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public AiKbDetailVO updateKb(Long id, AiKbUpdateRequest request, AiOperatorContext operator) {
        ExtAiKb existing = requireManageableKb(id, operator);
        if (StringUtils.hasText(request.getRetrievalMode())
                && !existing.getRetrievalMode().equalsIgnoreCase(request.getRetrievalMode().trim())) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "不可直接更改知识库检索模式，请通过索引重建接口升级转换");
        }
        if (request.getEmbeddingModelId() != null
                && !Objects.equals(request.getEmbeddingModelId(), existing.getEmbeddingModelId())) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "不可直接更换嵌入模型，请调用索引重建接口安全切换");
        }
        if (request.getEmbeddingDimension() != null
                && !Objects.equals(request.getEmbeddingDimension(), existing.getEmbeddingDimension())) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "不可直接修改向量维度快照，请调用索引重建接口重算向量");
        }

        if (StringUtils.hasText(request.getKbName())) {
            existing.setKbName(AiContextSupport.requireNonBlankText(request.getKbName(), 120, "知识库名称"));
        }
        if (request.getDescription() != null) {
            existing.setDescription(AiContextSupport.trimToNull(request.getDescription()));
        }
        if (StringUtils.hasText(request.getSplitterType())) {
            existing.setSplitterType(parseSplitterTypeStrict(request.getSplitterType()).name());
        }
        int effectiveChunkSize = existing.getChunkSize() != null ? existing.getChunkSize() : getDefaultChunkSize();
        if (request.getChunkSize() != null) {
            effectiveChunkSize = resolveChunkSizeOrDefault(request.getChunkSize());
            existing.setChunkSize(effectiveChunkSize);
        }
        if (request.getChunkOverlap() != null) {
            existing.setChunkOverlap(resolveChunkOverlapOrDefault(request.getChunkOverlap(), effectiveChunkSize));
        }

        AiVisibilityScope targetScope = StringUtils.hasText(request.getVisibilityScope())
                ? parseVisibilityScopeStrict(request.getVisibilityScope())
                : AiVisibilityEvaluator.parseScopeOrDefault(existing.getVisibilityScope());
        boolean scopeOrAuthChanged = StringUtils.hasText(request.getVisibilityScope())
                || request.getVisibilityDeptIds() != null
                || request.getVisibilityRoleIds() != null;
        if (scopeOrAuthChanged) {
            List<Long> deptIds = request.getVisibilityDeptIds() != null
                    ? request.getVisibilityDeptIds()
                    : AiContextSupport.parseIdListJson(objectMapper, existing.getVisibilityDeptIdsJson());
            List<Long> roleIds = request.getVisibilityRoleIds() != null
                    ? request.getVisibilityRoleIds()
                    : AiContextSupport.parseIdListJson(objectMapper, existing.getVisibilityRoleIdsJson());
            VisibilityBinding binding = resolveVisibilityBinding(targetScope, deptIds, roleIds);
            existing.setVisibilityScope(targetScope.name());
            existing.setVisibilityDeptIdsJson(binding.deptIdsJson());
            existing.setVisibilityRoleIdsJson(binding.roleIdsJson());
        }

        if (request.getStatus() != null || request.getEnabled() != null) {
            existing.setStatus(resolveStatusOnCreate(request.getStatus(), request.getEnabled()));
        }

        TenantContextHolder.runWithTenant(existing.getTenantId(), () -> kbMapper.updateById(existing));
        return toDetailVO(requireVisibleKb(id, operator));
    }

    /**
     * 触发知识库异步换模或索引全量重建（写入 {@code active_index_version + 1}，期间锁定写操作并保持旧版可检）。
     *
     * @param id       知识库主键
     * @param request  重建目标配置参数
     * @param operator 当前操作人上下文
     * @return 进入 {@code REBUILDING} 状态的知识库详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public AiKbDetailVO rebuildKb(Long id, AiKbRebuildRequest request, AiOperatorContext operator) {
        ExtAiKb existing = requireManageableKb(id, operator);
        if (AiKbRebuildStatus.REBUILDING.name().equals(existing.getRebuildStatus())) {
            throw new BusinessException(ExtAiResultCode.AI_KB_NOT_FOUND_OR_REBUILDING, "当前知识库正在索引重建中，请勿重复触发");
        }
        AiKbRebuildRequest safeReq = request != null ? request : new AiKbRebuildRequest();

        AiKbRetrievalMode oldMode = parseRetrievalModeStrict(existing.getRetrievalMode());
        int oldVersion = existing.getActiveIndexVersion() != null ? existing.getActiveIndexVersion() : 1;
        int oldDimension = existing.getEmbeddingDimension() != null ? existing.getEmbeddingDimension() : 0;

        AiKbRetrievalMode targetMode = StringUtils.hasText(safeReq.getTargetRetrievalMode())
                ? parseRetrievalModeStrict(safeReq.getTargetRetrievalMode())
                : oldMode;
        Long targetModelId = null;
        int targetDimension = 0;
        if (targetMode == AiKbRetrievalMode.HYBRID) {
            Long candidateModelId = safeReq.getTargetEmbeddingModelId() != null
                    ? safeReq.getTargetEmbeddingModelId()
                    : existing.getEmbeddingModelId();
            ExtAiModel embModel = requireVisibleEnabledEmbeddingModel(candidateModelId, existing.getTenantId());
            targetModelId = embModel.getId();
            targetDimension = embModel.getEmbeddingDimension();
        }

        // 若附带分段参数调整，在锁定重建前保存好配置
        boolean splitterChanged = false;
        if (StringUtils.hasText(safeReq.getSplitterType())) {
            existing.setSplitterType(parseSplitterTypeStrict(safeReq.getSplitterType()).name());
            splitterChanged = true;
        }
        int effectiveChunkSize = existing.getChunkSize() != null ? existing.getChunkSize() : getDefaultChunkSize();
        if (safeReq.getChunkSize() != null) {
            effectiveChunkSize = resolveChunkSizeOrDefault(safeReq.getChunkSize());
            existing.setChunkSize(effectiveChunkSize);
            splitterChanged = true;
        }
        if (safeReq.getChunkOverlap() != null) {
            existing.setChunkOverlap(resolveChunkOverlapOrDefault(safeReq.getChunkOverlap(), effectiveChunkSize));
            splitterChanged = true;
        }
        if (splitterChanged) {
            TenantContextHolder.runWithTenant(existing.getTenantId(), () -> kbMapper.updateById(existing));
        }

        int targetVersion = oldVersion + 1;
        int locked = kbMapper.tryLockForRebuild(
                existing.getId(), existing.getTenantId(), targetVersion, operator.username(), LocalDateTime.now()
        );
        if (locked <= 0) {
            throw new BusinessException(ExtAiResultCode.AI_KB_NOT_FOUND_OR_REBUILDING, "当前知识库正在索引重建中，请稍后再试");
        }

        ingestionExecutor.submitKbRebuildAfterCommit(
                existing.getTenantId(),
                existing.getId(),
                oldVersion,
                targetVersion,
                targetMode,
                targetModelId,
                targetDimension,
                oldMode,
                oldDimension
        );
        return toDetailVO(requireVisibleKb(id, operator));
    }

    /**
     * 批量软删知识库并异步回收旗下切片、Milvus 向量与正式归档源文件（重建中禁止删除）。
     *
     * @param rawIds   逗号分隔的主键列表
     * @param operator 当前操作人上下文
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteKbs(String rawIds, AiOperatorContext operator) {
        List<Long> ids = AiContextSupport.parseIds(rawIds, "知识库主键");
        Long workTenantId = operator.workTenantId();
        for (Long id : ids) {
            ExtAiKb existing = requireManageableKb(id, operator);
            if (AiKbRebuildStatus.REBUILDING.name().equals(existing.getRebuildStatus())) {
                throw new BusinessException(ExtAiResultCode.AI_KB_NOT_FOUND_OR_REBUILDING, "知识库正在重建索引中，禁止删除");
            }
            List<ExtAiKbDoc> docs = TenantContextHolder.runWithTenant(workTenantId, () -> docMapper.selectList(
                    Wrappers.<ExtAiKbDoc>lambdaQuery().eq(ExtAiKbDoc::getKbId, id)
            ));
            List<String> objectKeys = new ArrayList<>();
            if (!CollectionUtils.isEmpty(docs)) {
                for (ExtAiKbDoc doc : docs) {
                    if (StringUtils.hasText(doc.getObjectKey())) {
                        objectKeys.add(doc.getObjectKey());
                    }
                    TenantContextHolder.runWithTenant(workTenantId, () -> docMapper.deleteById(doc.getId()));
                }
            }
            TenantContextHolder.runWithTenant(workTenantId, () -> kbMapper.deleteById(id));
            int activeVer = existing.getActiveIndexVersion() != null ? existing.getActiveIndexVersion() : 1;
            int dim = existing.getEmbeddingDimension() != null ? existing.getEmbeddingDimension() : 0;
            ingestionExecutor.submitKbDeleteCleanupAfterCommit(
                    workTenantId, id, activeVer, existing.getRebuildingIndexVersion(), dim, objectKeys
            );
        }
    }

    /**
     * 单知识库召回命中测试（支持临时下拉指定可见 RERANK 模型对比精排结果）。
     *
     * @param id       知识库主键
     * @param request  检索测试请求体
     * @param operator 当前操作人上下文
     * @return 命中片段与耗时明细视图
     */
    public AiKbSearchTestVO searchTest(Long id, AiKbSearchTestRequest request, AiOperatorContext operator) {
        ExtAiKb kb = requireVisibleKb(id, operator);
        long startNanos = System.nanoTime();
        int topK = request.getTopK() != null ? request.getTopK() : 5;
        int rerankTopN = request.getRerankTopN() != null ? request.getRerankTopN() : topK;

        AiRagRetrievalService.AiRagRetrieveResult result = ragRetrievalService.retrieve(
                AiRagRetrievalService.AiRagRetrieveCommand.builder()
                        .tenantId(operator.workTenantId())
                        .userId(operator.userId())
                        .superAdmin(operator.superAdmin())
                        .kbIds(List.of(kb.getId()))
                        .query(request.getQuery().trim())
                        .topK(topK)
                        .minScore(request.getMinScore())
                        .rerankModelId(request.getRerankModelId())
                        .rerankTopN(rerankTopN)
                        .bypassVisibilityCheck(true)
                        .build()
        );

        List<AiKbSearchHitVO> hitVos = CollectionUtils.isEmpty(result.hits())
                ? Collections.emptyList()
                : result.hits().stream()
                        .map(hit -> AiKbSearchHitVO.builder()
                                .kbId(hit.kbId())
                                .kbName(hit.kbName())
                                .docId(hit.docId())
                                .docName(hit.docName())
                                .chunkId(hit.chunkId())
                                .chunkNo(hit.chunkNo())
                                .indexVersion(hit.indexVersion())
                                .content(hit.content())
                                .score(hit.score())
                                .vectorScore(hit.vectorScore())
                                .bm25Score(hit.bm25Score())
                                .rrfScore(hit.rrfScore())
                                .rerankScore(hit.rerankScore())
                                .metadata(hit.metadata())
                                .build())
                        .toList();
        long elapsedMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
        return AiKbSearchTestVO.builder()
                .kbId(kb.getId())
                .kbName(kb.getKbName())
                .retrievalMode(kb.getRetrievalMode())
                .activeIndexVersion(kb.getActiveIndexVersion())
                .rerankModelId(request.getRerankModelId())
                .reranked(result.reranked())
                .elapsedMs(elapsedMs)
                .hits(hitVos)
                .build();
    }

    /**
     * 校验并返回当前调用人有权查看的知识库实体（越权或跨租户统一抛 {@code 123011}）。
     *
     * @param id       知识库主键
     * @param operator 当前操作人上下文
     * @return 知识库实体
     */
    public ExtAiKb requireVisibleKb(Long id, AiOperatorContext operator) {
        if (id == null || id <= 0L) {
            throw new BusinessException(ExtAiResultCode.AI_KB_NOT_FOUND_OR_REBUILDING, "知识库不存在");
        }
        Long workTenantId = operator.workTenantId();
        ExtAiKb kb = TenantContextHolder.runWithTenant(workTenantId, () -> kbMapper.selectById(id));
        if (kb == null || !Objects.equals(kb.getTenantId(), workTenantId)) {
            throw new BusinessException(ExtAiResultCode.AI_KB_NOT_FOUND_OR_REBUILDING, "知识库不存在或无权访问");
        }
        AiVisibilityEvaluator.UserVisibilityContext userCtx = visibilityEvaluator.resolveUserScope(
                workTenantId, operator.userId(), operator.superAdmin()
        );
        List<Long> depts = AiContextSupport.parseIdListJson(objectMapper, kb.getVisibilityDeptIdsJson());
        List<Long> roles = AiContextSupport.parseIdListJson(objectMapper, kb.getVisibilityRoleIdsJson());
        if (!visibilityEvaluator.isVisible(userCtx, kb.getTenantId(), kb.getVisibilityScope(), depts, roles, kb.getOwnerUserId())) {
            throw new BusinessException(ExtAiResultCode.AI_KB_NOT_FOUND_OR_REBUILDING, "知识库不存在或无权访问");
        }
        return kb;
    }

    /**
     * 校验并返回当前调用人有权管理的知识库实体（含私有归属与同租户校验）。
     *
     * @param id       知识库主键
     * @param operator 当前操作人上下文
     * @return 知识库实体
     */
    public ExtAiKb requireManageableKb(Long id, AiOperatorContext operator) {
        return requireVisibleKb(id, operator);
    }

    /**
     * 断言指定知识库当前未处于重建写锁定中（重建锁期间禁止增删改文档与切片）。
     *
     * @param kb 知识库实体
     */
    public void assertNotRebuilding(ExtAiKb kb) {
        if (kb == null || AiKbRebuildStatus.REBUILDING.name().equals(kb.getRebuildStatus())) {
            throw new BusinessException(ExtAiResultCode.AI_KB_NOT_FOUND_OR_REBUILDING);
        }
    }

    private List<ExtAiKb> filterVisibleKbs(List<ExtAiKb> rows, AiOperatorContext operator) {
        AiVisibilityEvaluator.UserVisibilityContext userCtx = visibilityEvaluator.resolveUserScope(
                operator.workTenantId(), operator.userId(), operator.superAdmin()
        );
        List<ExtAiKb> visible = new ArrayList<>(rows.size());
        for (ExtAiKb kb : rows) {
            List<Long> depts = AiContextSupport.parseIdListJson(objectMapper, kb.getVisibilityDeptIdsJson());
            List<Long> roles = AiContextSupport.parseIdListJson(objectMapper, kb.getVisibilityRoleIdsJson());
            if (visibilityEvaluator.isVisible(userCtx, kb.getTenantId(), kb.getVisibilityScope(), depts, roles, kb.getOwnerUserId())) {
                visible.add(kb);
            }
        }
        return visible;
    }

    private ExtAiModel requireVisibleEnabledEmbeddingModel(Long modelId, Long workTenantId) {
        if (modelId == null || modelId <= 0L) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "HYBRID 模式知识库必须绑定有效的 EMBEDDING 模型");
        }
        ExtAiModel model = modelMapper.selectActiveByIdWithoutTenant(modelId);
        if (model == null
                || !Integer.valueOf(0).equals(model.getStatus())
                || !AiModelType.EMBEDDING.name().equals(model.getModelType())) {
            throw new BusinessException(ExtAiResultCode.AI_MODEL_UNAVAILABLE, "指定的嵌入模型不存在、已停用或非 EMBEDDING 类型");
        }
        boolean visible = Objects.equals(model.getTenantId(), workTenantId)
                || (SolidConstants.PLATFORM_TENANT_ID.equals(model.getTenantId()) && Integer.valueOf(1).equals(model.getPlatformShared()));
        if (!visible) {
            throw new BusinessException(ExtAiResultCode.AI_MODEL_UNAVAILABLE, "无权绑定其他租户私有嵌入模型");
        }
        if (model.getEmbeddingDimension() == null || model.getEmbeddingDimension() <= 0) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "所选 EMBEDDING 模型尚未配置合法向量维度");
        }
        return model;
    }

    private Map<Long, String> loadModelNames(List<ExtAiKb> kbs) {
        Set<Long> modelIds = new LinkedHashSet<>();
        for (ExtAiKb kb : kbs) {
            if (kb.getEmbeddingModelId() != null && kb.getEmbeddingModelId() > 0L) {
                modelIds.add(kb.getEmbeddingModelId());
            }
        }
        if (modelIds.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<Long, String> result = new HashMap<>(modelIds.size());
        for (Long modelId : modelIds) {
            ExtAiModel model = modelMapper.selectActiveByIdWithoutTenant(modelId);
            if (model != null) {
                result.put(modelId, model.getModelName());
            }
        }
        return result;
    }

    private VisibilityBinding resolveVisibilityBinding(
            AiVisibilityScope scope,
            List<Long> rawDeptIds,
            List<Long> rawRoleIds
    ) {
        if (scope != AiVisibilityScope.SPECIFIED_DEPT_ROLE) {
            return new VisibilityBinding(null, null);
        }
        List<Long> depts = AiContextSupport.normalizePositiveIds(rawDeptIds);
        List<Long> roles = AiContextSupport.normalizePositiveIds(rawRoleIds);
        if (depts.isEmpty() && roles.isEmpty()) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "可见范围为指定部门或角色时，至少须选择一项授权部门或角色");
        }
        return new VisibilityBinding(
                AiContextSupport.toIdListJson(objectMapper, depts),
                AiContextSupport.toIdListJson(objectMapper, roles)
        );
    }

    private AiKbPageItemVO toPageItemVO(ExtAiKb entity, Map<Long, String> modelNameMap) {
        return AiKbPageItemVO.builder()
                .id(entity.getId())
                .tenantId(entity.getTenantId())
                .kbCode(entity.getKbCode())
                .kbName(entity.getKbName())
                .description(entity.getDescription())
                .retrievalMode(entity.getRetrievalMode())
                .embeddingModelId(entity.getEmbeddingModelId())
                .embeddingModelName(entity.getEmbeddingModelId() != null
                        ? modelNameMap.get(entity.getEmbeddingModelId())
                        : null)
                .embeddingDimension(entity.getEmbeddingDimension())
                .splitterType(entity.getSplitterType())
                .chunkSize(entity.getChunkSize())
                .chunkOverlap(entity.getChunkOverlap())
                .activeIndexVersion(entity.getActiveIndexVersion())
                .rebuildingIndexVersion(entity.getRebuildingIndexVersion())
                .rebuildStatus(entity.getRebuildStatus())
                .visibilityScope(entity.getVisibilityScope())
                .ownerUserId(entity.getOwnerUserId())
                .docCount(entity.getDocCount())
                .chunkCount(entity.getChunkCount())
                .status(entity.getStatus())
                .enabled(Integer.valueOf(0).equals(entity.getStatus()))
                .createTime(entity.getCreateTime())
                .updateTime(entity.getUpdateTime())
                .build();
    }

    private AiKbDetailVO toDetailVO(ExtAiKb entity) {
        String modelName = null;
        if (entity.getEmbeddingModelId() != null && entity.getEmbeddingModelId() > 0L) {
            ExtAiModel model = modelMapper.selectActiveByIdWithoutTenant(entity.getEmbeddingModelId());
            if (model != null) {
                modelName = model.getModelName();
            }
        }
        String vectorMode = properties != null && properties.getVectorStore() != null
                && properties.getVectorStore().getMode() != null
                ? properties.getVectorStore().getMode().name().toLowerCase(Locale.ROOT)
                : "db";
        int maxChunks = properties != null && properties.getVectorStore() != null
                ? properties.getVectorStore().getDbMaxChunksPerKb()
                : 20_000;
        return AiKbDetailVO.builder()
                .id(entity.getId())
                .tenantId(entity.getTenantId())
                .kbCode(entity.getKbCode())
                .kbName(entity.getKbName())
                .description(entity.getDescription())
                .retrievalMode(entity.getRetrievalMode())
                .embeddingModelId(entity.getEmbeddingModelId())
                .embeddingModelName(modelName)
                .embeddingDimension(entity.getEmbeddingDimension())
                .splitterType(entity.getSplitterType())
                .chunkSize(entity.getChunkSize())
                .chunkOverlap(entity.getChunkOverlap())
                .activeIndexVersion(entity.getActiveIndexVersion())
                .rebuildingIndexVersion(entity.getRebuildingIndexVersion())
                .rebuildStatus(entity.getRebuildStatus())
                .visibilityScope(entity.getVisibilityScope())
                .visibilityDeptIds(AiContextSupport.parseIdListJson(objectMapper, entity.getVisibilityDeptIdsJson()))
                .visibilityRoleIds(AiContextSupport.parseIdListJson(objectMapper, entity.getVisibilityRoleIdsJson()))
                .ownerUserId(entity.getOwnerUserId())
                .docCount(entity.getDocCount())
                .chunkCount(entity.getChunkCount())
                .vectorStoreMode(vectorMode)
                .dbMaxChunksPerKb(maxChunks)
                .cachedChunkCount(dbIndexCache.getCachedChunkCount(entity.getTenantId(), entity.getId()))
                .globalCachedChunkCount(dbIndexCache.getGlobalCachedChunkCount())
                .status(entity.getStatus())
                .enabled(Integer.valueOf(0).equals(entity.getStatus()))
                .version(entity.getVersion())
                .createBy(entity.getCreateBy())
                .createTime(entity.getCreateTime())
                .updateTime(entity.getUpdateTime())
                .build();
    }

    private int getDefaultChunkSize() {
        return properties != null && properties.getIngest() != null && properties.getIngest().getDefaultChunkSize() > 0
                ? properties.getIngest().getDefaultChunkSize()
                : 500;
    }

    private int resolveChunkSizeOrDefault(Integer requested) {
        if (requested == null) {
            return getDefaultChunkSize();
        }
        return Math.max(50, Math.min(requested, 4000));
    }

    private int resolveChunkOverlapOrDefault(Integer requested, int chunkSize) {
        int defaultOverlap = properties != null && properties.getIngest() != null
                && properties.getIngest().getDefaultChunkOverlap() >= 0
                ? properties.getIngest().getDefaultChunkOverlap()
                : 80;
        int raw = requested != null ? requested : defaultOverlap;
        return Math.max(0, Math.min(raw, chunkSize / 2));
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

    private static AiKbRetrievalMode resolveRetrievalModeOrDefault(String raw) {
        if (!StringUtils.hasText(raw)) {
            return AiKbRetrievalMode.HYBRID;
        }
        return parseRetrievalModeStrict(raw);
    }

    private static AiKbRetrievalMode parseRetrievalModeStrict(String raw) {
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        for (AiKbRetrievalMode mode : AiKbRetrievalMode.values()) {
            if (mode.name().equals(upper)) {
                return mode;
            }
        }
        throw new BusinessException(CommonResultCode.BAD_REQUEST, "不支持的检索模式: " + raw + "，仅允许 HYBRID / BM25_ONLY");
    }

    private static AiKbSplitterType resolveSplitterTypeOrDefault(String raw) {
        if (!StringUtils.hasText(raw)) {
            return AiKbSplitterType.RECURSIVE;
        }
        return parseSplitterTypeStrict(raw);
    }

    private static AiKbSplitterType parseSplitterTypeStrict(String raw) {
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        for (AiKbSplitterType t : AiKbSplitterType.values()) {
            if (t.name().equals(upper)) {
                return t;
            }
        }
        throw new BusinessException(CommonResultCode.BAD_REQUEST, "不支持的分段器类型: " + raw + "，仅允许 RECURSIVE / MARKDOWN_HEADER");
    }

    private static AiKbRebuildStatus parseRebuildStatusStrict(String raw) {
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        for (AiKbRebuildStatus st : AiKbRebuildStatus.values()) {
            if (st.name().equals(upper)) {
                return st;
            }
        }
        throw new BusinessException(CommonResultCode.BAD_REQUEST, "不支持的重建状态: " + raw);
    }

    private static AiVisibilityScope resolveVisibilityScopeOrDefault(String raw) {
        if (!StringUtils.hasText(raw)) {
            return AiVisibilityScope.ALL_TENANT;
        }
        return parseVisibilityScopeStrict(raw);
    }

    private static AiVisibilityScope parseVisibilityScopeStrict(String raw) {
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        for (AiVisibilityScope scope : AiVisibilityScope.values()) {
            if (scope.name().equals(upper)) {
                return scope;
            }
        }
        throw new BusinessException(CommonResultCode.BAD_REQUEST, "不支持的可见范围: " + raw);
    }

    private record VisibilityBinding(String deptIdsJson, String roleIdsJson) {
    }
}
