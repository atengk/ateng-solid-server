package io.github.atengk.solid.ext.ai.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.data.segment.TextSegment;
import io.github.atengk.boot.ai.guardrail.AiGuardrail;
import io.github.atengk.boot.ai.guardrail.GuardrailAction;
import io.github.atengk.boot.ai.guardrail.GuardrailResult;
import io.github.atengk.boot.ai.prompt.PromptDefinition;
import io.github.atengk.boot.ai.prompt.PromptRegistry;
import io.github.atengk.boot.ai.rag.citation.Citation;
import io.github.atengk.boot.ai.rag.citation.CitationExtractor;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.spi.ai.AiCitation;
import io.github.atengk.solid.ext.ai.entity.ExtAiModel;
import io.github.atengk.solid.ext.ai.entity.ExtAiPrompt;
import io.github.atengk.solid.ext.ai.enums.AiModelType;
import io.github.atengk.solid.ext.ai.enums.AiPromptLabel;
import io.github.atengk.solid.ext.ai.enums.ExtAiResultCode;
import io.github.atengk.solid.ext.ai.mapper.ExtAiModelMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiPromptMapper;
import io.github.atengk.solid.ext.ai.properties.SolidExtAiProperties;
import io.github.atengk.solid.ext.ai.rag.AiRagRetrievalService;
import io.github.atengk.solid.ext.ai.support.AiContextSupport;
import io.github.atengk.solid.ext.ai.support.AiEndpointSsrfGuard;
import io.github.atengk.solid.ext.ai.vo.AiCitationVO;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 命名 SSE 流式对话与 {@code SolidAiService} SPI 复用的模型路由、提示词解析、护栏安检与 RAG 引用溯源共享辅助服务。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RequiredArgsConstructor
public class AiConversationHelper {

    private static final String DEFAULT_SYSTEM_PROMPT =
            "你是专业严谨的企业级 AI 助手。请基于事实和已知参考资料用清晰简洁的中文作答，禁止编造不存在的数据或制度条款。";

    private final ExtAiModelMapper modelMapper;
    private final ExtAiPromptMapper promptMapper;
    private final AiEndpointSsrfGuard ssrfGuard;
    private final ObjectProvider<PromptRegistry> promptRegistryProvider;
    private final ObjectProvider<AiGuardrail> guardrailProvider;
    private final SolidExtAiProperties properties;
    private final ObjectMapper objectMapper;

    /**
     * 按优先级解析可见且启用的对话模型并执行运行期 SSRF 复检（支持按候选主键或租户默认策略兜底）。
     *
     * @param tenantId           工作租户主键
     * @param candidateModelIds  候选模型主键队列（靠前优先）
     * @return 可用 {@code CHAT} 模型实体
     */
    public ExtAiModel resolveChatModelByPriority(Long tenantId, Long... candidateModelIds) {
        if (candidateModelIds != null) {
            for (Long candidateId : candidateModelIds) {
                if (candidateId == null || candidateId <= 0L) {
                    continue;
                }
                ExtAiModel candidate = modelMapper.selectActiveByIdWithoutTenant(candidateId);
                if (isVisibleEnabledChatModel(candidate, tenantId)) {
                    ssrfGuard.validateAndNormalizeBaseUrl(candidate.getBaseUrl());
                    return candidate;
                }
            }
        }
        ExtAiModel fallback = findDefaultEnabledChatModel(tenantId);
        if (fallback == null) {
            throw new BusinessException(ExtAiResultCode.AI_MODEL_UNAVAILABLE);
        }
        ssrfGuard.validateAndNormalizeBaseUrl(fallback.getBaseUrl());
        return fallback;
    }

    /**
     * 按模型编码严格解析启用且有效的 {@code CHAT} 模型（先查本租户，再受 {@code allowPlatformModelFallback} 门控）。
     *
     * @param tenantId                   工作租户主键
     * @param modelCode                  目标模型编码
     * @param allowPlatformModelFallback 是否允许回落平台共享模型
     * @return 可用 {@code CHAT} 模型实体
     */
    public ExtAiModel resolveChatModelByCode(Long tenantId, String modelCode, boolean allowPlatformModelFallback) {
        String safeCode = AiContextSupport.trimToNull(modelCode);
        if (safeCode == null) {
            throw new BusinessException(ExtAiResultCode.AI_MODEL_UNAVAILABLE);
        }
        ExtAiModel tenantModel = TenantContextHolder.runWithoutTenant(() -> modelMapper.selectOne(
                Wrappers.<ExtAiModel>lambdaQuery()
                        .eq(ExtAiModel::getTenantId, tenantId)
                        .eq(ExtAiModel::getModelCode, safeCode)
                        .eq(ExtAiModel::getModelType, AiModelType.CHAT.name())
                        .eq(ExtAiModel::getStatus, 0)
                        .last("LIMIT 1")
        ));
        if (tenantModel != null) {
            ssrfGuard.validateAndNormalizeBaseUrl(tenantModel.getBaseUrl());
            return tenantModel;
        }
        if (allowPlatformModelFallback && !SolidConstants.PLATFORM_TENANT_ID.equals(tenantId)) {
            ExtAiModel platformModel = TenantContextHolder.runWithoutTenant(() -> modelMapper.selectOne(
                    Wrappers.<ExtAiModel>lambdaQuery()
                            .eq(ExtAiModel::getTenantId, SolidConstants.PLATFORM_TENANT_ID)
                            .eq(ExtAiModel::getPlatformShared, 1)
                            .eq(ExtAiModel::getModelCode, safeCode)
                            .eq(ExtAiModel::getModelType, AiModelType.CHAT.name())
                            .eq(ExtAiModel::getStatus, 0)
                            .last("LIMIT 1")
            ));
            if (platformModel != null) {
                ssrfGuard.validateAndNormalizeBaseUrl(platformModel.getBaseUrl());
                return platformModel;
            }
        }
        throw new BusinessException(ExtAiResultCode.AI_MODEL_UNAVAILABLE);
    }

    /**
     * 解析并渲染系统提示词（覆盖文本 -> 租户提示词 -> 平台共享提示词 -> 缺省助手提示词）。
     */
    public String resolveSystemPrompt(
            Long tenantId,
            String overrideText,
            String promptCode,
            String promptLabel,
            Map<String, Object> variables
    ) {
        String safeOverride = AiContextSupport.trimToNull(overrideText);
        if (safeOverride != null) {
            return renderRawTemplate(safeOverride, variables);
        }
        String safeCode = AiContextSupport.trimToNull(promptCode);
        if (safeCode != null) {
            String rendered = resolveAndRenderPrompt(tenantId, safeCode, promptLabel, variables, false);
            if (StringUtils.hasText(rendered)) {
                return rendered;
            }
        }
        return DEFAULT_SYSTEM_PROMPT;
    }

    /**
     * 查找并严格渲染版本化提示词（供 {@code SolidAiService.renderPrompt} 直接复用）。
     */
    public String resolveAndRenderPrompt(
            Long tenantId,
            String promptCode,
            String label,
            Map<String, Object> variables,
            boolean throwIfMissing
    ) {
        String safeCode = AiContextSupport.trimToNull(promptCode);
        if (safeCode == null) {
            if (throwIfMissing) {
                throw new BusinessException(ExtAiResultCode.AI_PROMPT_NOT_FOUND);
            }
            return null;
        }
        String effectiveLabel = AiContextSupport.trimToNull(label);
        if (effectiveLabel == null) {
            effectiveLabel = AiPromptLabel.PROD.name();
        }
        String templateText = lookupPromptTemplateText(tenantId, safeCode, effectiveLabel);
        if (templateText == null && !AiPromptLabel.PROD.name().equalsIgnoreCase(effectiveLabel)) {
            templateText = lookupPromptTemplateText(tenantId, safeCode, AiPromptLabel.PROD.name());
        }
        if (templateText == null) {
            if (throwIfMissing) {
                throw new BusinessException(ExtAiResultCode.AI_PROMPT_NOT_FOUND);
            }
            return null;
        }
        return renderRawTemplate(templateText, variables);
    }

    /**
     * 执行输入文本安全合规护栏检查：BLOCK 抛 {@code 123026}，REPLACE 返回脱敏替换串。
     */
    public String inspectInputGuardrail(String promptText, Long tenantId, Long userId) {
        AiGuardrail guardrail = guardrailProvider != null ? guardrailProvider.getIfAvailable() : null;
        if (guardrail == null || !StringUtils.hasText(promptText)) {
            return promptText;
        }
        Map<String, Object> ctx = buildGuardrailContext(tenantId, userId);
        GuardrailResult result = guardrail.inspectPrompt(promptText, ctx);
        if (result == null) {
            return promptText;
        }
        if (result.getAction() == GuardrailAction.BLOCK || !result.isAllowed()) {
            throw new BusinessException(
                    ExtAiResultCode.AI_GUARDRAIL_BLOCKED,
                    StringUtils.hasText(result.getReason()) ? result.getReason() : ExtAiResultCode.AI_GUARDRAIL_BLOCKED.getMsg()
            );
        }
        if (result.getAction() == GuardrailAction.REPLACE && StringUtils.hasText(result.getSafeContent())) {
            return result.getSafeContent();
        }
        return promptText;
    }

    /**
     * 执行模型输出安全合规护栏检查。
     */
    public GuardrailResult inspectOutputGuardrail(String responseText, Long tenantId, Long userId) {
        AiGuardrail guardrail = guardrailProvider != null ? guardrailProvider.getIfAvailable() : null;
        if (guardrail == null || !StringUtils.hasText(responseText)) {
            return null;
        }
        return guardrail.inspectResponse(responseText, buildGuardrailContext(tenantId, userId));
    }

    /**
     * 将 RAG 命中结果转换为 LangChain4j {@link TextSegment} 列表并拼装增强提示词。
     */
    public RagPromptBundle buildRagPromptBundle(String userQuestion, List<AiRagRetrievalService.AiRagHit> hits) {
        if (CollectionUtils.isEmpty(hits)) {
            return new RagPromptBundle(userQuestion, Collections.emptyList(), Collections.emptyMap());
        }
        int snippetMaxChars = resolveCitationSnippetMaxChars();
        List<TextSegment> segments = new ArrayList<>(hits.size());
        Map<String, AiRagRetrievalService.AiRagHit> hitBySegmentId = new LinkedHashMap<>(hits.size());
        for (int i = 0; i < hits.size(); i++) {
            AiRagRetrievalService.AiRagHit hit = hits.get(i);
            String segmentId = hit.chunkId() != null ? String.valueOf(hit.chunkId()) : ("seg-" + (i + 1));
            Map<String, Object> metaMap = new HashMap<>();
            if (hit.metadata() != null) {
                metaMap.putAll(hit.metadata());
            }
            metaMap.put("segment_id", segmentId);
            if (StringUtils.hasText(hit.docName())) {
                metaMap.put("doc_name", hit.docName());
            }
            metaMap.put("score", hit.score());
            TextSegment segment = TextSegment.from(hit.content() != null ? hit.content() : "", Metadata.from(metaMap));
            segments.add(segment);
            hitBySegmentId.put(segmentId, hit);
        }
        String augmentedPrompt = CitationExtractor.buildPrompt(userQuestion, segments);
        return new RagPromptBundle(augmentedPrompt, segments, hitBySegmentId);
    }

    /**
     * 提取截断后 RAG 引用列表（供持久化 {@code citations_json} 与 SSE {@code event: citation} 复用）。
     */
    public List<AiCitationVO> extractCitationVos(
            String finalAnswer,
            RagPromptBundle bundle,
            List<AiRagRetrievalService.AiRagHit> rawHits
    ) {
        if (CollectionUtils.isEmpty(rawHits) || bundle == null) {
            return Collections.emptyList();
        }
        int snippetMaxChars = resolveCitationSnippetMaxChars();
        List<Citation> extracted = !CollectionUtils.isEmpty(bundle.segments())
                ? CitationExtractor.extractCitations(finalAnswer != null ? finalAnswer : "", bundle.segments())
                : Collections.emptyList();

        List<AiCitationVO> vos = new ArrayList<>();
        if (!CollectionUtils.isEmpty(extracted)) {
            for (Citation citation : extracted) {
                AiRagRetrievalService.AiRagHit matched = bundle.hitBySegmentId().get(citation.getSegmentId());
                if (matched == null && citation.getIndex() != null && citation.getIndex() >= 1
                        && citation.getIndex() <= rawHits.size()) {
                    matched = rawHits.get(citation.getIndex() - 1);
                }
                vos.add(AiCitationVO.builder()
                        .index(citation.getIndex())
                        .kbId(matched != null ? matched.kbId() : null)
                        .kbName(matched != null ? matched.kbName() : null)
                        .docId(matched != null ? matched.docId() : null)
                        .docName(matched != null ? matched.docName() : citation.getDocName())
                        .chunkId(matched != null ? matched.chunkId() : null)
                        .snippet(CitationExtractor.sanitizeText(
                                matched != null ? matched.content() : citation.getChunkContent(),
                                snippetMaxChars
                        ))
                        .score(matched != null ? matched.score() : citation.getSimilarityScore())
                        .build());
            }
            return vos;
        }
        // 模型正文中未显式写出 [n] 引用标记时，仍将本轮检索参考片段按排序截断后回传溯源
        for (int i = 0; i < rawHits.size(); i++) {
            AiRagRetrievalService.AiRagHit hit = rawHits.get(i);
            vos.add(AiCitationVO.builder()
                    .index(i + 1)
                    .kbId(hit.kbId())
                    .kbName(hit.kbName())
                    .docId(hit.docId())
                    .docName(hit.docName())
                    .chunkId(hit.chunkId())
                    .snippet(CitationExtractor.sanitizeText(hit.content(), snippetMaxChars))
                    .score(hit.score())
                    .build());
        }
        return vos;
    }

    /**
     * 将引用视图集合转为纯 Java SPI {@link AiCitation} 列表。
     */
    public List<AiCitation> toSpiCitations(List<AiCitationVO> vos) {
        if (CollectionUtils.isEmpty(vos)) {
            return Collections.emptyList();
        }
        return vos.stream()
                .map(vo -> new AiCitation(
                        vo.getIndex(),
                        vo.getKbId(),
                        vo.getDocId(),
                        vo.getDocName(),
                        vo.getChunkId(),
                        vo.getSnippet(),
                        vo.getScore()
                ))
                .toList();
    }

    /**
     * 序列化引用列表为 JSON 字符串。
     */
    public String serializeCitations(List<AiCitationVO> vos) {
        if (CollectionUtils.isEmpty(vos) || objectMapper == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(vos);
        } catch (Exception ex) {
            return null;
        }
    }

    /**
     * 按最大 Token 预算及最大轮数从有效消息列表组装上下文。
     */
    public List<ChatMessage> buildChatMessages(
            String systemPrompt,
            List<HistoryTurn> historyTurns,
            String currentUserPrompt,
            int maxHistoryTurns,
            int maxContextTokens
    ) {
        List<ChatMessage> prefix = new ArrayList<>();
        int usedTokens = 0;
        if (StringUtils.hasText(systemPrompt)) {
            prefix.add(SystemMessage.from(systemPrompt));
            usedTokens += estimateTextTokens(systemPrompt);
        }
        usedTokens += estimateTextTokens(currentUserPrompt);

        List<ChatMessage> selectedHistory = new ArrayList<>();
        if (!CollectionUtils.isEmpty(historyTurns) && maxHistoryTurns > 0) {
            int allowedMessages = maxHistoryTurns * 2;
            List<ChatMessage> reversedPicked = new ArrayList<>();
            int taken = 0;
            for (int i = historyTurns.size() - 1; i >= 0 && taken < allowedMessages; i--) {
                HistoryTurn turn = historyTurns.get(i);
                if (turn == null || !StringUtils.hasText(turn.content())) {
                    continue;
                }
                int msgTokens = estimateTextTokens(turn.content());
                if (maxContextTokens > 0 && usedTokens + msgTokens > maxContextTokens) {
                    break;
                }
                usedTokens += msgTokens;
                reversedPicked.add(turn.assistant() ? AiMessage.from(turn.content()) : UserMessage.from(turn.content()));
                taken++;
            }
            Collections.reverse(reversedPicked);
            selectedHistory.addAll(reversedPicked);
        }

        List<ChatMessage> assembled = new ArrayList<>(prefix.size() + selectedHistory.size() + 1);
        assembled.addAll(prefix);
        assembled.addAll(selectedHistory);
        assembled.add(UserMessage.from(currentUserPrompt));
        return assembled;
    }

    public int resolveEffectiveContextBudget(ExtAiModel model) {
        int chatBudget = properties != null && properties.getChat() != null
                && properties.getChat().getMaxContextTokens() > 0
                ? properties.getChat().getMaxContextTokens()
                : 16_000;
        int modelWindow = model != null && model.getMaxContextTokens() != null && model.getMaxContextTokens() > 0
                ? model.getMaxContextTokens()
                : chatBudget;
        return Math.min(chatBudget, modelWindow);
    }

    public int resolveCitationSnippetMaxChars() {
        return properties != null && properties.getChat() != null
                && properties.getChat().getCitationSnippetMaxChars() > 0
                ? properties.getChat().getCitationSnippetMaxChars()
                : 300;
    }

    private ExtAiModel findDefaultEnabledChatModel(Long tenantId) {
        ExtAiModel tenantModel = TenantContextHolder.runWithoutTenant(() -> modelMapper.selectOne(
                Wrappers.<ExtAiModel>lambdaQuery()
                        .eq(ExtAiModel::getTenantId, tenantId)
                        .eq(ExtAiModel::getModelType, AiModelType.CHAT.name())
                        .eq(ExtAiModel::getStatus, 0)
                        .orderByDesc(ExtAiModel::getUpdateTime)
                        .orderByDesc(ExtAiModel::getId)
                        .last("LIMIT 1")
        ));
        if (tenantModel != null) {
            return tenantModel;
        }
        return TenantContextHolder.runWithoutTenant(() -> modelMapper.selectOne(
                Wrappers.<ExtAiModel>lambdaQuery()
                        .eq(ExtAiModel::getTenantId, SolidConstants.PLATFORM_TENANT_ID)
                        .eq(ExtAiModel::getPlatformShared, 1)
                        .eq(ExtAiModel::getModelType, AiModelType.CHAT.name())
                        .eq(ExtAiModel::getStatus, 0)
                        .orderByDesc(ExtAiModel::getUpdateTime)
                        .orderByDesc(ExtAiModel::getId)
                        .last("LIMIT 1")
        ));
    }

    private String lookupPromptTemplateText(Long tenantId, String promptCode, String label) {
        PromptRegistry registry = promptRegistryProvider != null ? promptRegistryProvider.getIfAvailable() : null;
        if (registry != null) {
            if (tenantId != null) {
                var tenantDef = registry.findScoped(String.valueOf(tenantId), promptCode, label);
                if (tenantDef.isPresent() && StringUtils.hasText(tenantDef.get().getContent())) {
                    return tenantDef.get().getContent();
                }
            }
            var platformDef = registry.findScoped(null, promptCode, label);
            if (platformDef.isPresent() && StringUtils.hasText(platformDef.get().getContent())) {
                return platformDef.get().getContent();
            }
        }
        if (tenantId != null) {
            List<ExtAiPrompt> tenantRows = promptMapper.selectActiveByTenantAndCode(tenantId, promptCode);
            String matched = pickContentByLabel(tenantRows, label);
            if (matched != null) {
                return matched;
            }
        }
        List<ExtAiPrompt> platformRows = promptMapper.selectActivePlatformSharedByCode(promptCode);
        return pickContentByLabel(platformRows, label);
    }

    private static String pickContentByLabel(List<ExtAiPrompt> rows, String label) {
        if (CollectionUtils.isEmpty(rows)) {
            return null;
        }
        for (ExtAiPrompt row : rows) {
            if (row != null && label.equalsIgnoreCase(row.getLabel()) && StringUtils.hasText(row.getContent())) {
                return row.getContent();
            }
        }
        return null;
    }

    private static String renderRawTemplate(String template, Map<String, Object> variables) {
        if (!StringUtils.hasText(template) || CollectionUtils.isEmpty(variables)) {
            return template;
        }
        return PromptDefinition.of("inline", template).toTemplate().render(variables);
    }

    private static boolean isVisibleEnabledChatModel(ExtAiModel model, Long tenantId) {
        if (model == null || !Integer.valueOf(0).equals(model.getStatus())
                || !AiModelType.CHAT.name().equals(model.getModelType())) {
            return false;
        }
        return Objects.equals(tenantId, model.getTenantId())
                || (SolidConstants.PLATFORM_TENANT_ID.equals(model.getTenantId())
                && Integer.valueOf(1).equals(model.getPlatformShared()));
    }

    private static Map<String, Object> buildGuardrailContext(Long tenantId, Long userId) {
        Map<String, Object> map = new HashMap<>(2);
        if (tenantId != null) {
            map.put("tenantId", tenantId);
        }
        if (userId != null) {
            map.put("userId", userId);
        }
        return map;
    }

    private static int estimateTextTokens(String text) {
        return io.github.atengk.boot.ai.observability.FallbackTokenEstimator.estimateTokens(text);
    }

    /**
     * 历史消息轻量载体。
     *
     * @param assistant 是否助手回复消息
     * @param content   历史消息正文
     */
    public record HistoryTurn(boolean assistant, String content) {
    }

    /**
     * RAG 检索增强提示词与引用候选包。
     */
    public record RagPromptBundle(
            String augmentedPrompt,
            List<TextSegment> segments,
            Map<String, AiRagRetrievalService.AiRagHit> hitBySegmentId
    ) {
    }
}
