package io.github.atengk.solid.ext.ai.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.model.chat.ChatLanguageModel;
import dev.langchain4j.model.output.Response;
import dev.langchain4j.model.output.TokenUsage;
import io.github.atengk.boot.ai.guardrail.GuardrailAction;
import io.github.atengk.boot.ai.guardrail.GuardrailResult;
import io.github.atengk.boot.ai.observability.FallbackTokenEstimator;
import io.github.atengk.boot.ai.registry.AiModelRegistry;
import io.github.atengk.boot.ai.streaming.ReasonerTokenExtractor;
import io.github.atengk.boot.ai.streaming.StreamToken;
import io.github.atengk.boot.ai.streaming.TokenChannel;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.spi.ai.AiChatCommand;
import io.github.atengk.solid.common.spi.ai.AiChatResult;
import io.github.atengk.solid.common.spi.ai.AiCitation;
import io.github.atengk.solid.common.spi.ai.AiKnowledgeHit;
import io.github.atengk.solid.common.spi.ai.AiKnowledgeSearchCommand;
import io.github.atengk.solid.common.spi.ai.AiPromptRenderCommand;
import io.github.atengk.solid.common.spi.ai.SolidAiService;
import io.github.atengk.solid.ext.ai.audit.AiAuditService;
import io.github.atengk.solid.ext.ai.audit.AiAuditWriteCommand;
import io.github.atengk.solid.ext.ai.entity.ExtAiAssistant;
import io.github.atengk.solid.ext.ai.entity.ExtAiKb;
import io.github.atengk.solid.ext.ai.entity.ExtAiModel;
import io.github.atengk.solid.ext.ai.enums.AiAuditInvokeSource;
import io.github.atengk.solid.ext.ai.enums.AiAuditStatus;
import io.github.atengk.solid.ext.ai.enums.AiModelType;
import io.github.atengk.solid.ext.ai.enums.ExtAiResultCode;
import io.github.atengk.solid.ext.ai.mapper.ExtAiAssistantMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiKbMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiModelMapper;
import io.github.atengk.solid.ext.ai.properties.SolidExtAiProperties;
import io.github.atengk.solid.ext.ai.provider.ExtAiModelProvider;
import io.github.atengk.solid.ext.ai.quota.AiQuotaEnforcementService;
import io.github.atengk.solid.ext.ai.rag.AiRagRetrievalService;
import io.github.atengk.solid.ext.ai.support.AiContextSupport;
import io.github.atengk.solid.ext.ai.support.AiVisibilityEvaluator;
import io.github.atengk.solid.ext.ai.vo.AiCitationVO;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 面向核心域与行业扩展公开的企业 AI SPI 真实实现（{@link SolidAiService}）。
 * <p>
 * 完整执行工作租户隔离、调用人可见性交集校验、{@code allowPlatformModelFallback} 模型降级门控、
 * 双层硬配额预检/记账、输入输出护栏与永久脱敏审计流水落库。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RequiredArgsConstructor
public class SolidAiServiceImpl implements SolidAiService {

    private final ExtAiAssistantMapper assistantMapper;
    private final ExtAiKbMapper kbMapper;
    private final ExtAiModelMapper modelMapper;
    private final AiAssistantService assistantService;
    private final AiConversationHelper conversationHelper;
    private final AiRagRetrievalService ragRetrievalService;
    private final AiQuotaEnforcementService quotaEnforcementService;
    private final AiAuditService auditService;
    private final AiVisibilityEvaluator visibilityEvaluator;
    private final ObjectProvider<AiModelRegistry> modelRegistryProvider;
    private final SolidExtAiProperties properties;
    private final ObjectMapper objectMapper;

    @Override
    public boolean isEnabled() {
        return true;
    }

    @Override
    public AiChatResult chat(AiChatCommand command) {
        if (command == null) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "AI 对话指令不能为空");
        }
        Long tenantId = resolveTenantId(command.tenantId());
        Long userId = command.operatorUserId();
        String username = AiContextSupport.trimToNull(command.operatorUsername());
        String rawQuestion = AiContextSupport.requireNonBlankText(command.userMessage(), 16_000, "用户提问正文");

        long startNs = System.nanoTime();
        ExtAiAssistant assistant = resolveSpiAssistant(tenantId, userId, command.assistantCode());
        ExtAiModel model = resolveSpiChatModel(tenantId, command.modelCode(), assistant);

        // 1. 输入合规护栏预检
        String safeQuestion = conversationHelper.inspectInputGuardrail(rawQuestion, tenantId, userId);

        // 2. 合并助手绑定知识库与外部显式指定知识库，执行调用人可见性交集裁剪检索
        Set<Long> mergedKbIds = new LinkedHashSet<>();
        if (assistant != null) {
            mergedKbIds.addAll(AiContextSupport.parseIdListJson(objectMapper, assistant.getKbIdsJson()));
        }
        Map<Long, String> kbCodeById = new HashMap<>();
        if (!CollectionUtils.isEmpty(command.kbCodes())) {
            List<ExtAiKb> cmdKbs = findKbsByCodes(tenantId, command.kbCodes());
            for (ExtAiKb kb : cmdKbs) {
                mergedKbIds.add(kb.getId());
                kbCodeById.put(kb.getId(), kb.getKbCode());
            }
        }

        List<AiRagRetrievalService.AiRagHit> ragHits = Collections.emptyList();
        if (!mergedKbIds.isEmpty() && ragRetrievalService != null) {
            int topK = assistant != null && assistant.getTopK() != null ? assistant.getTopK() : 5;
            double minScore = assistant != null && assistant.getMinScore() != null
                    ? assistant.getMinScore().doubleValue()
                    : 0.35d;
            AiRagRetrievalService.AiRagRetrieveResult retrieved = ragRetrievalService.retrieve(
                    AiRagRetrievalService.AiRagRetrieveCommand.builder()
                            .tenantId(tenantId)
                            .userId(userId)
                            .superAdmin(false)
                            .kbIds(new ArrayList<>(mergedKbIds))
                            .query(safeQuestion)
                            .topK(topK)
                            .minScore(minScore)
                            .rerankModelId(assistant != null ? assistant.getRerankModelId() : null)
                            .rerankTopN(assistant != null ? assistant.getRerankTopN() : null)
                            .bypassVisibilityCheck(false)
                            .build()
            );
            if (retrieved != null && !CollectionUtils.isEmpty(retrieved.hits())) {
                ragHits = retrieved.hits();
            }
        }

        AiConversationHelper.RagPromptBundle ragBundle = conversationHelper.buildRagPromptBundle(safeQuestion, ragHits);
        String systemPrompt = conversationHelper.resolveSystemPrompt(
                tenantId,
                AiContextSupport.trimToNull(command.systemPrompt()) != null
                        ? command.systemPrompt()
                        : (assistant != null ? assistant.getSystemPromptOverride() : null),
                AiContextSupport.trimToNull(command.promptCode()) != null
                        ? command.promptCode()
                        : (assistant != null ? assistant.getPromptCode() : null),
                assistant != null ? assistant.getPromptVersionLabel() : null,
                command.promptVariables()
        );
        List<ChatMessage> promptMessages = conversationHelper.buildChatMessages(
                systemPrompt,
                Collections.emptyList(),
                ragBundle.augmentedPrompt(),
                0,
                conversationHelper.resolveEffectiveContextBudget(model)
        );

        int estimatedPromptTokens = FallbackTokenEstimator.estimatePromptTokens(promptMessages);
        quotaEnforcementService.checkQuotaBeforeCall(tenantId, userId, model.getId(), estimatedPromptTokens);

        try {
            AiModelRegistry registry = modelRegistryProvider != null ? modelRegistryProvider.getIfAvailable() : null;
            ChatLanguageModel chatModel = registry != null
                    ? registry.getChatModel(ExtAiModelProvider.registryKey(model.getId()))
                    : null;
            if (chatModel == null) {
                throw new BusinessException(ExtAiResultCode.AI_MODEL_UNAVAILABLE, "对话模型未加载或已停用");
            }

            Response<AiMessage> response = TenantContextHolder.runWithTenant(
                    tenantId,
                    () -> chatModel.generate(promptMessages)
            );
            String rawOutput = response != null && response.content() != null
                    ? response.content().text()
                    : "";

            SeparatedAnswer separated = separateReasoningAndContent(rawOutput);
            String finalContent = separated.content();

            // 输出合规护栏复检
            GuardrailResult outGuard = conversationHelper.inspectOutputGuardrail(finalContent, tenantId, userId);
            if (outGuard != null && (outGuard.getAction() == GuardrailAction.BLOCK
                    || outGuard.getAction() == GuardrailAction.REPLACE || !outGuard.isAllowed())) {
                finalContent = StringUtils.hasText(outGuard.getSafeContent())
                        ? outGuard.getSafeContent()
                        : "当前回复未通过企业安全合规审查，已由安全策略替换";
            }

            List<AiCitationVO> citationVos = conversationHelper.extractCitationVos(finalContent, ragBundle, ragHits);
            List<AiCitation> spiCitations = conversationHelper.toSpiCitations(citationVos);

            TokenUsage usage = response != null ? response.tokenUsage() : null;
            int promptTokens = usage != null && usage.inputTokenCount() != null && usage.inputTokenCount() > 0
                    ? usage.inputTokenCount()
                    : estimatedPromptTokens;
            int completionTokens = usage != null && usage.outputTokenCount() != null && usage.outputTokenCount() > 0
                    ? usage.outputTokenCount()
                    : FallbackTokenEstimator.estimateTokens((separated.reasoning() != null ? separated.reasoning() : "") + finalContent);
            int totalTokens = usage != null && usage.totalTokenCount() != null && usage.totalTokenCount() > 0
                    ? usage.totalTokenCount()
                    : promptTokens + completionTokens;
            boolean usedEstimated = usage == null || usage.totalTokenCount() == null;
            long durationMs = Math.max(1L, (System.nanoTime() - startNs) / 1_000_000L);

            quotaEnforcementService.recordUsage(
                    tenantId, userId, model.getId(), promptTokens, completionTokens, totalTokens, false
            );

            auditService.recordAudit(AiAuditWriteCommand.builder()
                    .tenantId(tenantId)
                    .assistantId(assistant != null ? assistant.getId() : null)
                    .userId(userId)
                    .username(username)
                    .invokeSource(AiAuditInvokeSource.SPI_CHAT)
                    .modelId(model.getId())
                    .modelCode(model.getModelCode())
                    .modelType(model.getModelType())
                    .inputPricePerMillion(model.getInputPricePerMillion())
                    .outputPricePerMillion(model.getOutputPricePerMillion())
                    .rawPrompt(safeQuestion)
                    .rawResponse(finalContent)
                    .promptTokens(promptTokens)
                    .completionTokens(completionTokens)
                    .totalTokens(totalTokens)
                    .estimated(usedEstimated)
                    .durationMs(durationMs)
                    .status(AiAuditStatus.SUCCESS)
                    .build());

            return new AiChatResult(
                    true,
                    finalContent,
                    separated.reasoning(),
                    model.getModelCode(),
                    promptTokens,
                    completionTokens,
                    totalTokens,
                    spiCitations
            );
        } catch (BusinessException ex) {
            recordSpiChatErrorAudit(tenantId, assistant, userId, username, model, safeQuestion, estimatedPromptTokens, startNs, ex);
            throw ex;
        } catch (RuntimeException ex) {
            recordSpiChatErrorAudit(tenantId, assistant, userId, username, model, safeQuestion, estimatedPromptTokens, startNs, ex);
            throw ex;
        }
    }

    @Override
    public List<AiKnowledgeHit> searchKnowledge(AiKnowledgeSearchCommand command) {
        if (command == null || !StringUtils.hasText(command.query()) || CollectionUtils.isEmpty(command.kbCodes())) {
            return Collections.emptyList();
        }
        Long tenantId = resolveTenantId(command.tenantId());
        Long userId = command.operatorUserId();
        String query = command.query().trim();
        long startNs = System.nanoTime();

        List<ExtAiKb> kbs = findKbsByCodes(tenantId, command.kbCodes());
        if (kbs.isEmpty()) {
            return Collections.emptyList();
        }
        Map<Long, String> kbCodeById = new HashMap<>(kbs.size());
        List<Long> kbIds = new ArrayList<>(kbs.size());
        for (ExtAiKb kb : kbs) {
            kbIds.add(kb.getId());
            kbCodeById.put(kb.getId(), kb.getKbCode());
        }

        Long rerankModelId = resolveOptionalRerankModelId(tenantId, command.rerankModelCode());
        int topK = command.topK() != null && command.topK() > 0 ? command.topK() : 5;
        AiRagRetrievalService.AiRagRetrieveResult result = ragRetrievalService.retrieve(
                AiRagRetrievalService.AiRagRetrieveCommand.builder()
                        .tenantId(tenantId)
                        .userId(userId)
                        .superAdmin(false)
                        .kbIds(kbIds)
                        .query(query)
                        .topK(topK)
                        .minScore(command.minScore())
                        .rerankModelId(rerankModelId)
                        .rerankTopN(topK)
                        .bypassVisibilityCheck(false)
                        .build()
        );
        long durationMs = Math.max(1L, (System.nanoTime() - startNs) / 1_000_000L);
        List<AiRagRetrievalService.AiRagHit> hits = result != null && result.hits() != null
                ? result.hits()
                : Collections.emptyList();

        auditService.recordAudit(AiAuditWriteCommand.builder()
                .tenantId(tenantId)
                .userId(userId)
                .username(userId != null && userId > 0L ? String.valueOf(userId) : "SYSTEM")
                .invokeSource(AiAuditInvokeSource.SPI_SEARCH)
                .rawPrompt(query)
                .rawResponse("hits=" + hits.size())
                .promptTokens(FallbackTokenEstimator.estimateTokens(query))
                .completionTokens(0)
                .totalTokens(FallbackTokenEstimator.estimateTokens(query))
                .estimated(true)
                .durationMs(durationMs)
                .status(AiAuditStatus.SUCCESS)
                .build());

        if (hits.isEmpty()) {
            return Collections.emptyList();
        }
        return hits.stream()
                .map(hit -> new AiKnowledgeHit(
                        hit.kbId(),
                        hit.kbId() != null ? kbCodeById.get(hit.kbId()) : null,
                        hit.docId(),
                        hit.docName(),
                        hit.chunkId(),
                        hit.content(),
                        hit.score(),
                        hit.metadata()
                ))
                .toList();
    }

    @Override
    public String renderPrompt(AiPromptRenderCommand command) {
        if (command == null) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "提示词渲染指令不能为空");
        }
        Long tenantId = resolveTenantId(command.tenantId());
        return conversationHelper.resolveAndRenderPrompt(
                tenantId,
                command.promptCode(),
                command.label(),
                command.variables(),
                true
        );
    }

    private ExtAiAssistant resolveSpiAssistant(Long tenantId, Long userId, String assistantCode) {
        String safeCode = AiContextSupport.trimToNull(assistantCode);
        if (safeCode == null) {
            return null;
        }
        if (AiAssistantService.DEFAULT_ASSISTANT_CODE.equals(safeCode)) {
            assistantService.ensureDefaultAssistant(tenantId);
        }
        ExtAiAssistant assistant = assistantMapper.selectByTenantAndCode(tenantId, safeCode);
        if (assistant == null || !Integer.valueOf(0).equals(assistant.getStatus())) {
            throw new BusinessException(CommonResultCode.NOT_FOUND, "企业助手不存在或已停用: " + safeCode);
        }
        if (userId != null && userId > 0L) {
            AiVisibilityEvaluator.UserVisibilityContext userCtx = visibilityEvaluator.resolveUserScope(
                    tenantId, userId, false
            );
            boolean visible = visibilityEvaluator.isVisible(
                    userCtx,
                    assistant.getTenantId(),
                    assistant.getVisibilityScope(),
                    AiContextSupport.parseIdListJson(objectMapper, assistant.getVisibilityDeptIdsJson()),
                    AiContextSupport.parseIdListJson(objectMapper, assistant.getVisibilityRoleIdsJson()),
                    assistant.getOwnerUserId()
            );
            if (!visible) {
                throw new BusinessException(ExtAiResultCode.AI_SESSION_FORBIDDEN, "无权访问目标企业助手");
            }
        }
        return assistant;
    }

    private ExtAiModel resolveSpiChatModel(Long tenantId, String modelCode, ExtAiAssistant assistant) {
        String safeModelCode = AiContextSupport.trimToNull(modelCode);
        if (safeModelCode != null) {
            boolean allowFallback = properties != null && properties.isAllowPlatformModelFallback();
            return conversationHelper.resolveChatModelByCode(tenantId, safeModelCode, allowFallback);
        }
        if (assistant != null) {
            return conversationHelper.resolveChatModelByPriority(tenantId, assistant.getChatModelId());
        }
        return conversationHelper.resolveChatModelByPriority(tenantId);
    }

    private List<ExtAiKb> findKbsByCodes(Long tenantId, List<String> kbCodes) {
        List<String> cleanCodes = kbCodes.stream()
                .map(AiContextSupport::trimToNull)
                .filter(StringUtils::hasText)
                .distinct()
                .toList();
        if (cleanCodes.isEmpty()) {
            return Collections.emptyList();
        }
        List<ExtAiKb> rows = TenantContextHolder.runWithTenant(tenantId, () -> kbMapper.selectList(
                Wrappers.<ExtAiKb>lambdaQuery()
                        .eq(ExtAiKb::getTenantId, tenantId)
                        .eq(ExtAiKb::getStatus, 0)
                        .in(ExtAiKb::getKbCode, cleanCodes)
        ));
        return rows != null ? rows : Collections.emptyList();
    }

    private Long resolveOptionalRerankModelId(Long tenantId, String rerankModelCode) {
        String safeCode = AiContextSupport.trimToNull(rerankModelCode);
        if (safeCode == null) {
            return null;
        }
        ExtAiModel tenantModel = TenantContextHolder.runWithoutTenant(() -> modelMapper.selectOne(
                Wrappers.<ExtAiModel>lambdaQuery()
                        .eq(ExtAiModel::getTenantId, tenantId)
                        .eq(ExtAiModel::getModelCode, safeCode)
                        .eq(ExtAiModel::getModelType, AiModelType.RERANK.name())
                        .eq(ExtAiModel::getStatus, 0)
                        .last("LIMIT 1")
        ));
        if (tenantModel != null) {
            return tenantModel.getId();
        }
        if (properties != null && properties.isAllowPlatformModelFallback()
                && !SolidConstants.PLATFORM_TENANT_ID.equals(tenantId)) {
            ExtAiModel platformModel = TenantContextHolder.runWithoutTenant(() -> modelMapper.selectOne(
                    Wrappers.<ExtAiModel>lambdaQuery()
                            .eq(ExtAiModel::getTenantId, SolidConstants.PLATFORM_TENANT_ID)
                            .eq(ExtAiModel::getPlatformShared, 1)
                            .eq(ExtAiModel::getModelCode, safeCode)
                            .eq(ExtAiModel::getModelType, AiModelType.RERANK.name())
                            .eq(ExtAiModel::getStatus, 0)
                            .last("LIMIT 1")
            ));
            if (platformModel != null) {
                return platformModel.getId();
            }
        }
        throw new BusinessException(ExtAiResultCode.AI_MODEL_UNAVAILABLE, "指定的重排模型不存在或已停用");
    }

    private void recordSpiChatErrorAudit(
            Long tenantId,
            ExtAiAssistant assistant,
            Long userId,
            String username,
            ExtAiModel model,
            String rawPrompt,
            int promptTokens,
            long startNs,
            Throwable ex
    ) {
        long durationMs = Math.max(1L, (System.nanoTime() - startNs) / 1_000_000L);
        String errorCode = ex instanceof BusinessException be && be.getResultCode() != null
                ? String.valueOf(be.getResultCode().getCode())
                : String.valueOf(ExtAiResultCode.AI_MODEL_UNAVAILABLE.getCode());
        auditService.recordAudit(AiAuditWriteCommand.builder()
                .tenantId(tenantId)
                .assistantId(assistant != null ? assistant.getId() : null)
                .userId(userId)
                .username(username)
                .invokeSource(AiAuditInvokeSource.SPI_CHAT)
                .modelId(model.getId())
                .modelCode(model.getModelCode())
                .modelType(model.getModelType())
                .rawPrompt(rawPrompt)
                .promptTokens(promptTokens)
                .completionTokens(0)
                .totalTokens(promptTokens)
                .estimated(true)
                .durationMs(durationMs)
                .status(AiAuditStatus.ERROR)
                .errorCode(errorCode)
                .errorMessage(ex != null ? ex.getMessage() : null)
                .build());
    }

    private static SeparatedAnswer separateReasoningAndContent(String rawText) {
        if (!StringUtils.hasLength(rawText)) {
            return new SeparatedAnswer(null, "");
        }
        ReasonerTokenExtractor extractor = new ReasonerTokenExtractor();
        List<StreamToken> tokens = new ArrayList<>(extractor.feed(rawText));
        tokens.addAll(extractor.finish());
        StringBuilder reasoning = new StringBuilder();
        StringBuilder content = new StringBuilder();
        for (StreamToken token : tokens) {
            if (token == null || !StringUtils.hasLength(token.text())) {
                continue;
            }
            if (token.channel() == TokenChannel.REASONING) {
                reasoning.append(token.text());
            } else {
                content.append(token.text());
            }
        }
        String r = AiContextSupport.trimToNull(reasoning.toString());
        return new SeparatedAnswer(r, content.toString());
    }

    private static Long resolveTenantId(Long explicitTenantId) {
        if (explicitTenantId != null && explicitTenantId >= 0L) {
            return explicitTenantId;
        }
        Long ctx = TenantContextHolder.getTenantIdAsLong();
        return ctx != null && ctx >= 0L ? ctx : SolidConstants.PLATFORM_TENANT_ID;
    }

    private record SeparatedAnswer(String reasoning, String content) {
    }
}
