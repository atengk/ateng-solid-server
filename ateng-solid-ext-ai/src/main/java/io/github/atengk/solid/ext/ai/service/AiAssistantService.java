package io.github.atengk.solid.ext.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.ai.entity.ExtAiAssistant;
import io.github.atengk.solid.ext.ai.entity.ExtAiKb;
import io.github.atengk.solid.ext.ai.entity.ExtAiModel;
import io.github.atengk.solid.ext.ai.entity.ExtAiPrompt;
import io.github.atengk.solid.ext.ai.enums.AiModelType;
import io.github.atengk.solid.ext.ai.enums.AiPromptLabel;
import io.github.atengk.solid.ext.ai.enums.AiVisibilityScope;
import io.github.atengk.solid.ext.ai.enums.ExtAiResultCode;
import io.github.atengk.solid.ext.ai.mapper.ExtAiAssistantMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiKbMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiModelMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiPromptMapper;
import io.github.atengk.solid.ext.ai.properties.SolidExtAiProperties;
import io.github.atengk.solid.ext.ai.request.AiAssistantCreateRequest;
import io.github.atengk.solid.ext.ai.request.AiAssistantPageQuery;
import io.github.atengk.solid.ext.ai.request.AiAssistantUpdateRequest;
import io.github.atengk.solid.ext.ai.request.AiStatusUpdateRequest;
import io.github.atengk.solid.ext.ai.support.AiContextSupport;
import io.github.atengk.solid.ext.ai.support.AiOperatorContext;
import io.github.atengk.solid.ext.ai.support.AiVisibilityEvaluator;
import io.github.atengk.solid.ext.ai.vo.AiAssistantAvailableVO;
import io.github.atengk.solid.ext.ai.vo.AiAssistantDetailVO;
import io.github.atengk.solid.ext.ai.vo.AiAssistantPageItemVO;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * 企业 AI 助手生命周期聚合服务：
 * <ul>
 *     <li>单租户首访懒初始化内置通用助手（{@code built_in = 1, assistant_code = "default"}）；</li>
 *     <li>写侧知识库可见性防越权与非私有助手禁绑私有知识库防线（{@code 123017}）；</li>
 *     <li>内置通用助手防删除与防改编码保护（{@code 123018}）。</li>
 * </ul>
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RequiredArgsConstructor
public class AiAssistantService {

    /**
     * 租户内建通用助手保留编码
     */
    public static final String DEFAULT_ASSISTANT_CODE = "default";

    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {
    };
    private static final BigDecimal DEFAULT_MIN_SCORE = new BigDecimal("0.3500");
    private static final BigDecimal DEFAULT_TEMPERATURE = new BigDecimal("0.70");

    private final ExtAiAssistantMapper assistantMapper;
    private final ExtAiModelMapper modelMapper;
    private final ExtAiPromptMapper promptMapper;
    private final ExtAiKbMapper kbMapper;
    private final AiVisibilityEvaluator visibilityEvaluator;
    private final SolidExtAiProperties properties;
    private final ObjectMapper objectMapper;

    /**
     * 幂等确保目标租户已就绪内置通用助手（并发安全防重）。
     *
     * @param tenantId 目标租户主键
     * @return 内置通用助手实体
     */
    public ExtAiAssistant ensureDefaultAssistant(Long tenantId) {
        if (tenantId == null || tenantId < 0L) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "工作租户标识不合法");
        }
        ExtAiAssistant existing = assistantMapper.selectByTenantAndCode(tenantId, DEFAULT_ASSISTANT_CODE);
        if (existing != null) {
            return existing;
        }
        ExtAiAssistant builtIn = new ExtAiAssistant();
        builtIn.setTenantId(tenantId);
        builtIn.setAssistantCode(DEFAULT_ASSISTANT_CODE);
        builtIn.setAssistantName("通用助手");
        builtIn.setDescription("系统内置租户通用智能助手，支持多轮上下文、开场引导及默认可用对话模型路由");
        builtIn.setIcon("Robot");
        builtIn.setBuiltIn(1);
        builtIn.setPromptVersionLabel(AiPromptLabel.PROD.name());
        builtIn.setTopK(5);
        builtIn.setRerankTopN(5);
        builtIn.setMinScore(DEFAULT_MIN_SCORE);
        builtIn.setTemperature(DEFAULT_TEMPERATURE);
        builtIn.setHistoryTurns(resolveDefaultHistoryTurns());
        builtIn.setOpeningMessage("你好！我是企业智能助手，请问有什么可以帮您？");
        builtIn.setSuggestedQuestionsJson(toStringListJson(List.of(
                "帮我起草一份工作周报提纲",
                "总结近期制度文档的核心要点",
                "把这段专业说明改写得更简洁易懂"
        )));
        builtIn.setVisibilityScope(AiVisibilityScope.ALL_TENANT.name());
        builtIn.setOwnerUserId(0L);
        builtIn.setSort(0);
        builtIn.setStatus(0);

        try {
            TenantContextHolder.runWithTenant(tenantId, () -> assistantMapper.insert(builtIn));
            return builtIn;
        } catch (DuplicateKeyException ex) {
            ExtAiAssistant raced = assistantMapper.selectByTenantAndCode(tenantId, DEFAULT_ASSISTANT_CODE);
            if (raced != null) {
                return raced;
            }
            throw ex;
        }
    }

    /**
     * 分页查询当前工作租户企业助手（自动触发内置通用助手懒初始化）。
     *
     * @param query    分页筛选参数
     * @param operator 当前操作人上下文
     * @return 助手分页列表视图
     */
    public PageResult<AiAssistantPageItemVO> pageAssistants(AiAssistantPageQuery query, AiOperatorContext operator) {
        Long workTenantId = operator.workTenantId();
        ensureDefaultAssistant(workTenantId);

        AiAssistantPageQuery safeQuery = query != null ? query : new AiAssistantPageQuery();
        long current = Math.max(1L, safeQuery.getCurrent());
        long size = Math.min(100L, Math.max(1L, safeQuery.getSize()));

        LambdaQueryWrapper<ExtAiAssistant> wrapper = Wrappers.<ExtAiAssistant>lambdaQuery()
                .eq(ExtAiAssistant::getTenantId, workTenantId);
        AiContextSupport.applyContainsLike(wrapper, ExtAiAssistant::getAssistantCode, safeQuery.getAssistantCode());
        AiContextSupport.applyContainsLike(wrapper, ExtAiAssistant::getAssistantName, safeQuery.getAssistantName());
        if (safeQuery.getStatus() != null) {
            wrapper.eq(ExtAiAssistant::getStatus, safeQuery.getStatus());
        }
        wrapper.orderByDesc(ExtAiAssistant::getBuiltIn)
                .orderByAsc(ExtAiAssistant::getSort)
                .orderByDesc(ExtAiAssistant::getUpdateTime)
                .orderByDesc(ExtAiAssistant::getId);

        Page<ExtAiAssistant> page = TenantContextHolder.runWithTenant(
                workTenantId,
                () -> assistantMapper.selectPage(new Page<>(current, size), wrapper)
        );
        if (CollectionUtils.isEmpty(page.getRecords())) {
            return PageResult.empty(current, size);
        }
        Map<Long, String> modelNames = resolveChatModelNames(page.getRecords());
        return AiContextSupport.toPageResult(page, row -> toPageItemVO(row, modelNames));
    }

    /**
     * 查询当前登录用户在智能对话工作台可用的已启用企业助手清单（含开场白与推荐提问）。
     *
     * @param operator 当前操作人上下文
     * @return 可用助手集合
     */
    public List<AiAssistantAvailableVO> listAvailableAssistants(AiOperatorContext operator) {
        Long workTenantId = operator.workTenantId();
        ensureDefaultAssistant(workTenantId);

        List<ExtAiAssistant> rows = TenantContextHolder.runWithTenant(
                workTenantId,
                () -> assistantMapper.selectList(
                        Wrappers.<ExtAiAssistant>lambdaQuery()
                                .eq(ExtAiAssistant::getTenantId, workTenantId)
                                .eq(ExtAiAssistant::getStatus, 0)
                                .orderByDesc(ExtAiAssistant::getBuiltIn)
                                .orderByAsc(ExtAiAssistant::getSort)
                                .orderByDesc(ExtAiAssistant::getUpdateTime)
                )
        );
        if (CollectionUtils.isEmpty(rows)) {
            return Collections.emptyList();
        }
        AiVisibilityEvaluator.UserVisibilityContext userCtx = visibilityEvaluator.resolveUserScope(
                workTenantId, operator.userId(), operator.superAdmin()
        );
        List<ExtAiAssistant> visibleRows = rows.stream()
                .filter(row -> visibilityEvaluator.isVisible(
                        userCtx,
                        row.getTenantId(),
                        row.getVisibilityScope(),
                        AiContextSupport.parseIdListJson(objectMapper, row.getVisibilityDeptIdsJson()),
                        AiContextSupport.parseIdListJson(objectMapper, row.getVisibilityRoleIdsJson()),
                        row.getOwnerUserId()
                ))
                .toList();
        if (visibleRows.isEmpty()) {
            return Collections.emptyList();
        }
        Map<Long, String> modelNames = resolveChatModelNames(visibleRows);
        return visibleRows.stream().map(row -> toAvailableVO(row, modelNames)).toList();
    }

    /**
     * 查询单个助手完整详情视图。
     *
     * @param id       助手主键
     * @param operator 当前操作人上下文
     * @return 助手详情视图
     */
    public AiAssistantDetailVO getAssistantDetail(Long id, AiOperatorContext operator) {
        Long workTenantId = operator.workTenantId();
        ExtAiAssistant entity = requireAssistantInTenant(id, workTenantId);
        return toDetailVO(entity, resolveChatModelNames(List.of(entity)));
    }

    /**
     * 创建企业 AI 助手（强制校验绑定模型、提示词、历史轮数上限与知识库可见性越权防线）。
     *
     * @param request  新建请求体
     * @param operator 当前操作人上下文
     * @return 创建后的助手详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public AiAssistantDetailVO createAssistant(AiAssistantCreateRequest request, AiOperatorContext operator) {
        Long workTenantId = operator.workTenantId();
        ensureDefaultAssistant(workTenantId);

        String code = AiContextSupport.requireValidCode(request.getAssistantCode(), "助手编码");
        if (DEFAULT_ASSISTANT_CODE.equalsIgnoreCase(code)) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "编码 default 为内置通用助手保留，请更换其他编码");
        }
        String name = AiContextSupport.requireNonBlankText(request.getAssistantName(), 120, "助手名称");
        if (assistantMapper.selectByTenantAndCode(workTenantId, code) != null) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "助手编码在当前租户下已存在: " + code);
        }

        AiVisibilityScope visibilityScope = AiVisibilityEvaluator.parseScopeOrDefault(request.getVisibilityScope());
        List<Long> kbIds = AiContextSupport.normalizePositiveIds(request.getKbIds());
        validateAssistantBindings(
                workTenantId,
                operator,
                request.getChatModelId(),
                request.getRerankModelId(),
                request.getPromptCode(),
                kbIds,
                visibilityScope
        );

        ExtAiAssistant entity = new ExtAiAssistant();
        entity.setTenantId(workTenantId);
        entity.setAssistantCode(code);
        entity.setAssistantName(name);
        entity.setDescription(AiContextSupport.trimToNull(request.getDescription()));
        entity.setIcon(AiContextSupport.trimToNull(request.getIcon()));
        entity.setBuiltIn(0);
        entity.setChatModelId(normalizePositiveId(request.getChatModelId()));
        entity.setPromptCode(AiContextSupport.trimToNull(request.getPromptCode()));
        entity.setPromptVersionLabel(normalizePromptLabel(request.getPromptVersionLabel()));
        entity.setSystemPromptOverride(AiContextSupport.trimToNull(request.getSystemPromptOverride()));
        entity.setKbIdsJson(AiContextSupport.toIdListJson(objectMapper, kbIds));
        entity.setRerankModelId(normalizePositiveId(request.getRerankModelId()));
        entity.setTopK(request.getTopK() != null ? request.getTopK() : 5);
        entity.setRerankTopN(request.getRerankTopN() != null ? request.getRerankTopN() : 5);
        entity.setMinScore(request.getMinScore() != null ? request.getMinScore() : DEFAULT_MIN_SCORE);
        entity.setTemperature(request.getTemperature() != null ? request.getTemperature() : DEFAULT_TEMPERATURE);
        entity.setMaxOutputTokens(normalizePositiveInt(request.getMaxOutputTokens()));
        entity.setHistoryTurns(clampHistoryTurns(request.getHistoryTurns()));
        entity.setOpeningMessage(AiContextSupport.trimToNull(request.getOpeningMessage()));
        entity.setSuggestedQuestionsJson(toStringListJson(request.getSuggestedQuestions()));
        entity.setVisibilityScope(visibilityScope.name());
        applyVisibilityTargets(entity, visibilityScope, request.getVisibilityDeptIds(), request.getVisibilityRoleIds());
        entity.setOwnerUserId(operator.userId());
        entity.setSort(request.getSort() != null ? request.getSort() : 0);
        entity.setStatus(request.getStatus() != null ? request.getStatus() : 0);

        try {
            TenantContextHolder.runWithTenant(workTenantId, () -> assistantMapper.insert(entity));
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "助手编码在当前租户下已存在", ex);
        }
        return toDetailVO(entity, resolveChatModelNames(List.of(entity)));
    }

    /**
     * 更新既有企业助手（内置助手允许编辑配置但不允许篡改 {@code assistant_code}；严检私有知识库绑定越权）。
     *
     * @param id       助手主键
     * @param request  更新请求体
     * @param operator 当前操作人上下文
     * @return 更新后的助手详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public AiAssistantDetailVO updateAssistant(Long id, AiAssistantUpdateRequest request, AiOperatorContext operator) {
        Long workTenantId = operator.workTenantId();
        ExtAiAssistant existing = requireAssistantInTenant(id, workTenantId);

        if (StringUtils.hasText(request.getAssistantCode())) {
            String nextCode = AiContextSupport.requireValidCode(request.getAssistantCode(), "助手编码");
            if (Integer.valueOf(1).equals(existing.getBuiltIn()) && !nextCode.equals(existing.getAssistantCode())) {
                throw new BusinessException(ExtAiResultCode.AI_ASSISTANT_BUILTIN_PROTECTED);
            }
            if (!nextCode.equals(existing.getAssistantCode())) {
                ExtAiAssistant conflict = assistantMapper.selectByTenantAndCode(workTenantId, nextCode);
                if (conflict != null && !conflict.getId().equals(existing.getId())) {
                    throw new BusinessException(CommonResultCode.BAD_REQUEST, "助手编码在当前租户下已存在: " + nextCode);
                }
                existing.setAssistantCode(nextCode);
            }
        }

        if (StringUtils.hasText(request.getAssistantName())) {
            existing.setAssistantName(AiContextSupport.requireNonBlankText(request.getAssistantName(), 120, "助手名称"));
        }
        if (request.getDescription() != null) {
            existing.setDescription(AiContextSupport.trimToNull(request.getDescription()));
        }
        if (request.getIcon() != null) {
            existing.setIcon(AiContextSupport.trimToNull(request.getIcon()));
        }

        Long targetChatModelId = Boolean.TRUE.equals(request.getClearChatModel())
                ? null
                : (request.getChatModelId() != null ? normalizePositiveId(request.getChatModelId()) : existing.getChatModelId());
        Long targetRerankModelId = Boolean.TRUE.equals(request.getClearRerankModel())
                ? null
                : (request.getRerankModelId() != null ? normalizePositiveId(request.getRerankModelId()) : existing.getRerankModelId());
        String targetPromptCode = Boolean.TRUE.equals(request.getClearPromptCode())
                ? null
                : (request.getPromptCode() != null ? AiContextSupport.trimToNull(request.getPromptCode()) : existing.getPromptCode());

        List<Long> targetKbIds = request.getKbIds() != null
                ? AiContextSupport.normalizePositiveIds(request.getKbIds())
                : AiContextSupport.parseIdListJson(objectMapper, existing.getKbIdsJson());

        AiVisibilityScope targetScope = StringUtils.hasText(request.getVisibilityScope())
                ? AiVisibilityEvaluator.parseScopeOrDefault(request.getVisibilityScope())
                : AiVisibilityEvaluator.parseScopeOrDefault(existing.getVisibilityScope());

        validateAssistantBindings(
                workTenantId,
                operator,
                targetChatModelId,
                targetRerankModelId,
                targetPromptCode,
                targetKbIds,
                targetScope
        );

        existing.setChatModelId(targetChatModelId);
        existing.setRerankModelId(targetRerankModelId);
        existing.setPromptCode(targetPromptCode);
        if (StringUtils.hasText(request.getPromptVersionLabel())) {
            existing.setPromptVersionLabel(normalizePromptLabel(request.getPromptVersionLabel()));
        }
        if (request.getSystemPromptOverride() != null) {
            existing.setSystemPromptOverride(AiContextSupport.trimToNull(request.getSystemPromptOverride()));
        }
        existing.setKbIdsJson(AiContextSupport.toIdListJson(objectMapper, targetKbIds));
        if (request.getTopK() != null) {
            existing.setTopK(request.getTopK());
        }
        if (request.getRerankTopN() != null) {
            existing.setRerankTopN(request.getRerankTopN());
        }
        if (request.getMinScore() != null) {
            existing.setMinScore(request.getMinScore());
        }
        if (request.getTemperature() != null) {
            existing.setTemperature(request.getTemperature());
        }
        if (Boolean.TRUE.equals(request.getClearMaxOutputTokens())) {
            existing.setMaxOutputTokens(null);
        } else if (request.getMaxOutputTokens() != null) {
            existing.setMaxOutputTokens(normalizePositiveInt(request.getMaxOutputTokens()));
        }
        if (request.getHistoryTurns() != null) {
            existing.setHistoryTurns(clampHistoryTurns(request.getHistoryTurns()));
        }
        if (request.getOpeningMessage() != null) {
            existing.setOpeningMessage(AiContextSupport.trimToNull(request.getOpeningMessage()));
        }
        if (request.getSuggestedQuestions() != null) {
            existing.setSuggestedQuestionsJson(toStringListJson(request.getSuggestedQuestions()));
        }
        existing.setVisibilityScope(targetScope.name());
        if (request.getVisibilityScope() != null || request.getVisibilityDeptIds() != null || request.getVisibilityRoleIds() != null) {
            List<Long> deptIds = request.getVisibilityDeptIds() != null
                    ? request.getVisibilityDeptIds()
                    : AiContextSupport.parseIdListJson(objectMapper, existing.getVisibilityDeptIdsJson());
            List<Long> roleIds = request.getVisibilityRoleIds() != null
                    ? request.getVisibilityRoleIds()
                    : AiContextSupport.parseIdListJson(objectMapper, existing.getVisibilityRoleIdsJson());
            applyVisibilityTargets(existing, targetScope, deptIds, roleIds);
        }
        if (request.getSort() != null) {
            existing.setSort(request.getSort());
        }
        if (request.getStatus() != null) {
            existing.setStatus(request.getStatus());
        }

        TenantContextHolder.runWithTenant(workTenantId, () -> assistantMapper.updateById(existing));
        return toDetailVO(existing, resolveChatModelNames(List.of(existing)));
    }

    /**
     * 切换助手启用 / 停用状态。
     *
     * @param id       助手主键
     * @param request  状态请求体
     * @param operator 当前操作人上下文
     * @return 更新后的助手详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public AiAssistantDetailVO updateStatus(Long id, AiStatusUpdateRequest request, AiOperatorContext operator) {
        Long workTenantId = operator.workTenantId();
        ExtAiAssistant existing = requireAssistantInTenant(id, workTenantId);
        int targetStatus = request != null ? request.resolveStatus() : existing.getStatus();
        existing.setStatus(targetStatus);
        TenantContextHolder.runWithTenant(workTenantId, () -> assistantMapper.updateById(existing));
        return toDetailVO(existing, resolveChatModelNames(List.of(existing)));
    }

    /**
     * 批量软删企业助手（禁止删除 {@code built_in = 1} 内置通用助手，抛 {@code 123018}）。
     *
     * @param rawIds   逗号分隔的助手主键串
     * @param operator 当前操作人上下文
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteAssistants(String rawIds, AiOperatorContext operator) {
        Long workTenantId = operator.workTenantId();
        List<Long> ids = AiContextSupport.parseIds(rawIds, "助手主键");
        for (Long id : ids) {
            ExtAiAssistant existing = requireAssistantInTenant(id, workTenantId);
            if (Integer.valueOf(1).equals(existing.getBuiltIn())) {
                throw new BusinessException(ExtAiResultCode.AI_ASSISTANT_BUILTIN_PROTECTED);
            }
            TenantContextHolder.runWithTenant(workTenantId, () -> assistantMapper.deleteById(id));
        }
    }

    private void validateAssistantBindings(
            Long workTenantId,
            AiOperatorContext operator,
            Long chatModelId,
            Long rerankModelId,
            String promptCode,
            List<Long> kbIds,
            AiVisibilityScope assistantScope
    ) {
        if (chatModelId != null) {
            assertVisibleModelOfType(workTenantId, chatModelId, AiModelType.CHAT);
        }
        if (rerankModelId != null) {
            assertVisibleModelOfType(workTenantId, rerankModelId, AiModelType.RERANK);
        }
        if (StringUtils.hasText(promptCode)) {
            assertPromptExists(workTenantId, promptCode.trim());
        }
        if (!CollectionUtils.isEmpty(kbIds)) {
            List<ExtAiKb> kbs = TenantContextHolder.runWithTenant(workTenantId, () -> kbMapper.selectBatchIds(kbIds));
            if (kbs == null || kbs.size() != kbIds.size()) {
                throw new BusinessException(ExtAiResultCode.AI_KB_NOT_FOUND_OR_REBUILDING, "助手绑定的知识库不存在或已被删除");
            }
            AiVisibilityEvaluator.UserVisibilityContext editorCtx = visibilityEvaluator.resolveUserScope(
                    workTenantId, operator.userId(), operator.superAdmin()
            );
            for (ExtAiKb kb : kbs) {
                if (kb == null || !Objects.equals(kb.getTenantId(), workTenantId)) {
                    throw new BusinessException(ExtAiResultCode.AI_KB_NOT_FOUND_OR_REBUILDING, "严禁跨租户绑定知识库");
                }
                AiVisibilityScope kbScope = AiVisibilityEvaluator.parseScopeOrDefault(kb.getVisibilityScope());
                boolean editorVisible = visibilityEvaluator.isVisible(
                        editorCtx,
                        kb.getTenantId(),
                        kb.getVisibilityScope(),
                        AiContextSupport.parseIdListJson(objectMapper, kb.getVisibilityDeptIdsJson()),
                        AiContextSupport.parseIdListJson(objectMapper, kb.getVisibilityRoleIdsJson()),
                        kb.getOwnerUserId()
                );
                if (!editorVisible) {
                    throw new BusinessException(ExtAiResultCode.AI_ASSISTANT_PRIVATE_KB_FORBIDDEN, "无权绑定无访问权限的知识库: " + kb.getKbName());
                }
                if (assistantScope != AiVisibilityScope.PRIVATE && kbScope == AiVisibilityScope.PRIVATE) {
                    throw new BusinessException(ExtAiResultCode.AI_ASSISTANT_PRIVATE_KB_FORBIDDEN);
                }
            }
        }
    }

    private void assertVisibleModelOfType(Long workTenantId, Long modelId, AiModelType expectedType) {
        ExtAiModel model = modelMapper.selectActiveByIdWithoutTenant(modelId);
        if (model == null || !Integer.valueOf(0).equals(model.getStatus())) {
            throw new BusinessException(ExtAiResultCode.AI_MODEL_UNAVAILABLE, "指定的模型不存在或已停用");
        }
        boolean visible = Objects.equals(workTenantId, model.getTenantId())
                || (SolidConstants.PLATFORM_TENANT_ID.equals(model.getTenantId())
                && Integer.valueOf(1).equals(model.getPlatformShared()));
        if (!visible) {
            throw new BusinessException(ExtAiResultCode.AI_MODEL_NOT_FOUND, "无权访问指定的模型");
        }
        if (!expectedType.name().equals(model.getModelType())) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "模型类型不匹配，期望类型: " + expectedType.name());
        }
    }

    private void assertPromptExists(Long workTenantId, String promptCode) {
        List<ExtAiPrompt> tenantPrompts = promptMapper.selectActiveByTenantAndCode(workTenantId, promptCode);
        if (!CollectionUtils.isEmpty(tenantPrompts)) {
            return;
        }
        List<ExtAiPrompt> platformPrompts = promptMapper.selectActivePlatformSharedByCode(promptCode);
        if (!CollectionUtils.isEmpty(platformPrompts)) {
            return;
        }
        throw new BusinessException(ExtAiResultCode.AI_PROMPT_NOT_FOUND, "绑定的提示词编码不存在或未启用: " + promptCode);
    }

    private ExtAiAssistant requireAssistantInTenant(Long id, Long tenantId) {
        if (id == null || id <= 0L) {
            throw new BusinessException(CommonResultCode.NOT_FOUND, "企业助手不存在");
        }
        ExtAiAssistant entity = assistantMapper.selectActiveByIdAndTenant(id, tenantId);
        if (entity == null) {
            throw new BusinessException(CommonResultCode.NOT_FOUND, "企业助手不存在或无权访问");
        }
        return entity;
    }

    private void applyVisibilityTargets(
            ExtAiAssistant entity,
            AiVisibilityScope scope,
            List<Long> deptIds,
            List<Long> roleIds
    ) {
        if (scope == AiVisibilityScope.SPECIFIED_DEPT_ROLE) {
            List<Long> cleanDepts = AiContextSupport.normalizePositiveIds(deptIds);
            List<Long> cleanRoles = AiContextSupport.normalizePositiveIds(roleIds);
            if (cleanDepts.isEmpty() && cleanRoles.isEmpty()) {
                throw new BusinessException(CommonResultCode.BAD_REQUEST, "指定部门角色可见范围下至少选择一个授权部门或角色");
            }
            entity.setVisibilityDeptIdsJson(AiContextSupport.toIdListJson(objectMapper, cleanDepts));
            entity.setVisibilityRoleIdsJson(AiContextSupport.toIdListJson(objectMapper, cleanRoles));
            return;
        }
        entity.setVisibilityDeptIdsJson(null);
        entity.setVisibilityRoleIdsJson(null);
    }

    private int resolveDefaultHistoryTurns() {
        int val = properties != null && properties.getChat() != null
                ? properties.getChat().getDefaultHistoryTurns()
                : 6;
        return clampHistoryTurns(val);
    }

    private int clampHistoryTurns(Integer requested) {
        int maxTurns = properties != null && properties.getChat() != null
                && properties.getChat().getMaxHistoryTurns() > 0
                ? properties.getChat().getMaxHistoryTurns()
                : 20;
        int raw = requested != null ? requested : resolveDefaultHistoryTurns();
        return Math.max(0, Math.min(raw, maxTurns));
    }

    private static String normalizePromptLabel(String rawLabel) {
        String trimmed = AiContextSupport.trimToNull(rawLabel);
        if (AiPromptLabel.CANARY.name().equalsIgnoreCase(trimmed)) {
            return AiPromptLabel.CANARY.name();
        }
        return AiPromptLabel.PROD.name();
    }

    private static Long normalizePositiveId(Long id) {
        return id != null && id > 0L ? id : null;
    }

    private static Integer normalizePositiveInt(Integer val) {
        return val != null && val > 0 ? val : null;
    }

    private String toStringListJson(List<String> items) {
        if (CollectionUtils.isEmpty(items) || objectMapper == null) {
            return null;
        }
        List<String> cleaned = new ArrayList<>();
        for (String item : items) {
            String trimmed = AiContextSupport.trimToNull(item);
            if (trimmed != null) {
                cleaned.add(trimmed);
            }
        }
        if (cleaned.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(cleaned);
        } catch (Exception ex) {
            throw new IllegalStateException("序列化推荐提问列表 JSON 失败", ex);
        }
    }

    private List<String> parseStringListJson(String rawJson) {
        if (!StringUtils.hasText(rawJson) || objectMapper == null) {
            return Collections.emptyList();
        }
        try {
            List<String> parsed = objectMapper.readValue(rawJson, STRING_LIST_TYPE);
            return parsed != null ? parsed : Collections.emptyList();
        } catch (Exception ex) {
            return Collections.emptyList();
        }
    }

    private Map<Long, String> resolveChatModelNames(List<ExtAiAssistant> assistants) {
        Map<Long, String> map = new HashMap<>();
        for (ExtAiAssistant assistant : assistants) {
            Long modelId = assistant.getChatModelId();
            if (modelId != null && modelId > 0L && !map.containsKey(modelId)) {
                ExtAiModel model = modelMapper.selectActiveByIdWithoutTenant(modelId);
                map.put(modelId, model != null ? model.getModelName() : String.valueOf(modelId));
            }
        }
        return map;
    }

    private AiAssistantPageItemVO toPageItemVO(ExtAiAssistant e, Map<Long, String> modelNames) {
        return AiAssistantPageItemVO.builder()
                .id(e.getId())
                .tenantId(e.getTenantId())
                .assistantCode(e.getAssistantCode())
                .assistantName(e.getAssistantName())
                .description(e.getDescription())
                .icon(e.getIcon())
                .builtIn(Integer.valueOf(1).equals(e.getBuiltIn()))
                .chatModelId(e.getChatModelId())
                .chatModelName(e.getChatModelId() != null ? modelNames.get(e.getChatModelId()) : null)
                .promptCode(e.getPromptCode())
                .promptVersionLabel(e.getPromptVersionLabel())
                .kbIds(AiContextSupport.parseIdListJson(objectMapper, e.getKbIdsJson()))
                .rerankModelId(e.getRerankModelId())
                .topK(e.getTopK())
                .rerankTopN(e.getRerankTopN())
                .minScore(e.getMinScore())
                .temperature(e.getTemperature())
                .maxOutputTokens(e.getMaxOutputTokens())
                .historyTurns(e.getHistoryTurns())
                .visibilityScope(e.getVisibilityScope())
                .ownerUserId(e.getOwnerUserId())
                .sort(e.getSort())
                .status(e.getStatus())
                .updateTime(e.getUpdateTime())
                .build();
    }

    private AiAssistantDetailVO toDetailVO(ExtAiAssistant e, Map<Long, String> modelNames) {
        return AiAssistantDetailVO.builder()
                .id(e.getId())
                .tenantId(e.getTenantId())
                .assistantCode(e.getAssistantCode())
                .assistantName(e.getAssistantName())
                .description(e.getDescription())
                .icon(e.getIcon())
                .builtIn(Integer.valueOf(1).equals(e.getBuiltIn()))
                .chatModelId(e.getChatModelId())
                .chatModelName(e.getChatModelId() != null ? modelNames.get(e.getChatModelId()) : null)
                .promptCode(e.getPromptCode())
                .promptVersionLabel(e.getPromptVersionLabel())
                .systemPromptOverride(e.getSystemPromptOverride())
                .kbIds(AiContextSupport.parseIdListJson(objectMapper, e.getKbIdsJson()))
                .rerankModelId(e.getRerankModelId())
                .topK(e.getTopK())
                .rerankTopN(e.getRerankTopN())
                .minScore(e.getMinScore())
                .temperature(e.getTemperature())
                .maxOutputTokens(e.getMaxOutputTokens())
                .historyTurns(e.getHistoryTurns())
                .openingMessage(e.getOpeningMessage())
                .suggestedQuestions(parseStringListJson(e.getSuggestedQuestionsJson()))
                .visibilityScope(e.getVisibilityScope())
                .visibilityDeptIds(AiContextSupport.parseIdListJson(objectMapper, e.getVisibilityDeptIdsJson()))
                .visibilityRoleIds(AiContextSupport.parseIdListJson(objectMapper, e.getVisibilityRoleIdsJson()))
                .ownerUserId(e.getOwnerUserId())
                .sort(e.getSort())
                .status(e.getStatus())
                .createTime(e.getCreateTime())
                .updateTime(e.getUpdateTime())
                .build();
    }

    private AiAssistantAvailableVO toAvailableVO(ExtAiAssistant e, Map<Long, String> modelNames) {
        return AiAssistantAvailableVO.builder()
                .id(e.getId())
                .assistantCode(e.getAssistantCode())
                .assistantName(e.getAssistantName())
                .description(e.getDescription())
                .icon(e.getIcon())
                .builtIn(Integer.valueOf(1).equals(e.getBuiltIn()))
                .chatModelId(e.getChatModelId())
                .chatModelName(e.getChatModelId() != null ? modelNames.get(e.getChatModelId()) : null)
                .openingMessage(e.getOpeningMessage())
                .suggestedQuestions(parseStringListJson(e.getSuggestedQuestionsJson()))
                .historyTurns(e.getHistoryTurns())
                .build();
    }
}
