package io.github.atengk.solid.ext.ai.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.model.StreamingResponseHandler;
import dev.langchain4j.model.chat.StreamingChatLanguageModel;
import dev.langchain4j.model.output.Response;
import dev.langchain4j.model.output.TokenUsage;
import io.github.atengk.boot.ai.guardrail.GuardrailAction;
import io.github.atengk.boot.ai.guardrail.GuardrailResult;
import io.github.atengk.boot.ai.observability.FallbackTokenEstimator;
import io.github.atengk.boot.ai.properties.AtengAiStreamingProperties;
import io.github.atengk.boot.ai.rag.citation.CitationExtractor;
import io.github.atengk.boot.ai.registry.AiModelRegistry;
import io.github.atengk.boot.ai.streaming.ActiveStreamRegistry;
import io.github.atengk.boot.ai.streaming.ReasonerTokenExtractor;
import io.github.atengk.boot.ai.streaming.SseTokenStreamBridge;
import io.github.atengk.boot.ai.streaming.StreamContextHolder;
import io.github.atengk.boot.ai.streaming.StreamToken;
import io.github.atengk.boot.ai.streaming.TokenChannel;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.AsyncContext;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.util.IdUtil;
import io.github.atengk.solid.ext.ai.audit.AiAuditService;
import io.github.atengk.solid.ext.ai.audit.AiAuditWriteCommand;
import io.github.atengk.solid.ext.ai.engine.AiStreamCancelCoordinator;
import io.github.atengk.solid.ext.ai.engine.AiStreamOwnershipStore;
import io.github.atengk.solid.ext.ai.entity.ExtAiAssistant;
import io.github.atengk.solid.ext.ai.entity.ExtAiMessage;
import io.github.atengk.solid.ext.ai.entity.ExtAiModel;
import io.github.atengk.solid.ext.ai.entity.ExtAiSession;
import io.github.atengk.solid.ext.ai.enums.AiAuditInvokeSource;
import io.github.atengk.solid.ext.ai.enums.AiAuditStatus;
import io.github.atengk.solid.ext.ai.enums.AiMessageRole;
import io.github.atengk.solid.ext.ai.enums.AiMessageStatus;
import io.github.atengk.solid.ext.ai.enums.ExtAiResultCode;
import io.github.atengk.solid.ext.ai.mapper.ExtAiMessageMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiSessionMapper;
import io.github.atengk.solid.ext.ai.properties.SolidExtAiProperties;
import io.github.atengk.solid.ext.ai.provider.ExtAiModelProvider;
import io.github.atengk.solid.ext.ai.quota.AiQuotaEnforcementService;
import io.github.atengk.solid.ext.ai.rag.AiRagRetrievalService;
import io.github.atengk.solid.ext.ai.request.AiChatStreamRequest;
import io.github.atengk.solid.ext.ai.support.AiContextSupport;
import io.github.atengk.solid.ext.ai.support.AiOperatorContext;
import io.github.atengk.solid.ext.ai.vo.AiCitationVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 企业助手命名 SSE 流式对话编排与跨节点安全中止服务。
 * <p>
 * 严格遵循 SSE 事件命名契约：{@code meta}（首帧含 {@code streamId}/{@code sessionId}）➔
 * {@code rag_retrieved}（命中片段）➔ {@code reasoning}（思考链）➔ {@code text}（正文）➔
 * {@code citation} / {@code guardrail_replaced} ➔ {@code done}（{@code "[DONE]"}）或 {@code error}。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Slf4j
@RequiredArgsConstructor
public class AiChatStreamService {

    private static final String SSE_DONE_PAYLOAD = "[DONE]";

    private final ExtAiSessionMapper sessionMapper;
    private final ExtAiMessageMapper messageMapper;
    private final AiAssistantService assistantService;
    private final AiSessionService sessionService;
    private final AiConversationHelper conversationHelper;
    private final AiRagRetrievalService ragRetrievalService;
    private final AiQuotaEnforcementService quotaEnforcementService;
    private final AiAuditService auditService;
    private final AiStreamOwnershipStore streamOwnershipStore;
    private final AiStreamCancelCoordinator streamCancelCoordinator;
    private final ObjectProvider<AiModelRegistry> modelRegistryProvider;
    private final ObjectProvider<ActiveStreamRegistry> activeStreamRegistryProvider;
    private final ObjectProvider<AtengAiStreamingProperties> streamingPropertiesProvider;
    private final ThreadPoolTaskExecutor streamExecutor;
    private final SolidExtAiProperties properties;
    private final ObjectMapper objectMapper;

    /**
     * 校验前置权限/护栏/配额、落库消息占位并建立命名 SSE 流，异步驱动大模型流式生成与结算。
     *
     * @param request  流式对话请求
     * @param operator 当前操作人上下文
     * @return 已发送首帧 {@code meta} 的命名 SSE 包装结果
     */
    public PreparedStreamResult streamChat(AiChatStreamRequest request, AiOperatorContext operator) {
        AiSessionService.assertPersonalChatAllowed(operator);
        if (request == null) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "对话请求体不能为空");
        }
        Long workTenantId = operator.workTenantId();
        Long userId = operator.userId();
        ExtAiAssistant defaultAssistant = assistantService.ensureDefaultAssistant(workTenantId);

        // 1. 解析新建轮次或末尾重生成模式，严格验证归属 (tenant_id, user_id)
        boolean regenerated = request.getRegenerateMessageId() != null && request.getRegenerateMessageId() > 0L;
        ExtAiSession session;
        ExtAiAssistant assistant;
        String rawQuestion;
        Long reusedUserMessageId = null;
        Long replacedAssistantId = null;

        if (regenerated) {
            session = sessionService.requireOwnedSession(request.getSessionId(), operator);
            assistant = sessionService.requireVisibleActiveAssistant(session.getAssistantId(), operator);
            List<ExtAiMessage> activeMsgs = messageMapper.selectActiveBySession(workTenantId, session.getId(), userId);
            if (CollectionUtils.isEmpty(activeMsgs) || activeMsgs.size() < 2) {
                throw new BusinessException(CommonResultCode.BAD_REQUEST, "当前会话不存在可重生成的助手消息");
            }
            ExtAiMessage lastMsg = activeMsgs.get(activeMsgs.size() - 1);
            ExtAiMessage prevMsg = activeMsgs.get(activeMsgs.size() - 2);
            if (!request.getRegenerateMessageId().equals(lastMsg.getId())
                    || !AiMessageRole.ASSISTANT.name().equals(lastMsg.getRole())
                    || !AiMessageRole.USER.name().equals(prevMsg.getRole())) {
                throw new BusinessException(CommonResultCode.BAD_REQUEST, "仅允许对会话末尾最近一次助手回复发起重生成");
            }
            int marked = messageMapper.markReplaced(lastMsg.getId(), workTenantId, session.getId(), userId);
            if (marked <= 0) {
                throw new BusinessException(CommonResultCode.BAD_REQUEST, "目标助手消息已被替换或并发冲突，请刷新后重试");
            }
            replacedAssistantId = lastMsg.getId();
            reusedUserMessageId = prevMsg.getId();
            rawQuestion = prevMsg.getContent();
        } else {
            String trimmedQuestion = AiContextSupport.trimToNull(request.getMessage());
            if (trimmedQuestion == null) {
                throw new BusinessException(CommonResultCode.BAD_REQUEST, "对话提问内容不能为空");
            }
            rawQuestion = trimmedQuestion;
            if (request.getSessionId() != null && request.getSessionId() > 0L) {
                session = sessionService.requireOwnedSession(request.getSessionId(), operator);
                assistant = sessionService.requireVisibleActiveAssistant(session.getAssistantId(), operator);
            } else {
                Long targetAssistantId = request.getAssistantId() != null && request.getAssistantId() > 0L
                        ? request.getAssistantId()
                        : defaultAssistant.getId();
                assistant = sessionService.requireVisibleActiveAssistant(targetAssistantId, operator);
                session = createAutoSession(workTenantId, userId, assistant.getId(), rawQuestion, request.getOverrideModelId());
            }
        }

        // 2. 解析生效模型（请求显式覆盖 -> 会话覆盖 -> 助手绑定 -> 租户默认）并复检 SSRF
        Long validReqOverrideModel = request.getOverrideModelId() != null && request.getOverrideModelId() > 0L
                ? sessionService.normalizeOverrideModel(request.getOverrideModelId(), workTenantId)
                : null;
        ExtAiModel model = conversationHelper.resolveChatModelByPriority(
                workTenantId,
                validReqOverrideModel,
                session.getOverrideModelId(),
                assistant.getChatModelId()
        );

        // 3. 输入安全合规护栏预检（123026）
        String safeQuestion = conversationHelper.inspectInputGuardrail(rawQuestion, workTenantId, userId);

        // 4. 纯库组装有效多轮历史上下文并受 Token 预算与轮数硬上限约束
        List<AiConversationHelper.HistoryTurn> historyTurns = loadHistoryTurns(
                workTenantId, session.getId(), userId, reusedUserMessageId, replacedAssistantId
        );
        int maxTurns = clampHistoryTurns(assistant.getHistoryTurns());
        int contextBudget = conversationHelper.resolveEffectiveContextBudget(model);

        // 5. 运行期多知识库权限交集裁剪检索（交集为空自动退化纯大模型对话）
        List<Long> boundKbIds = AiContextSupport.parseIdListJson(objectMapper, assistant.getKbIdsJson());
        List<AiRagRetrievalService.AiRagHit> ragHits = Collections.emptyList();
        if (!boundKbIds.isEmpty() && ragRetrievalService != null) {
            AiRagRetrievalService.AiRagRetrieveResult retrieved = ragRetrievalService.retrieve(
                    AiRagRetrievalService.AiRagRetrieveCommand.builder()
                            .tenantId(workTenantId)
                            .userId(userId)
                            .superAdmin(operator.superAdmin())
                            .kbIds(boundKbIds)
                            .query(safeQuestion)
                            .topK(assistant.getTopK() != null ? assistant.getTopK() : 5)
                            .minScore(assistant.getMinScore() != null ? assistant.getMinScore().doubleValue() : 0.35d)
                            .rerankModelId(assistant.getRerankModelId())
                            .rerankTopN(assistant.getRerankTopN())
                            .bypassVisibilityCheck(false)
                            .build()
            );
            if (retrieved != null && !CollectionUtils.isEmpty(retrieved.hits())) {
                ragHits = retrieved.hits();
            }
        }

        AiConversationHelper.RagPromptBundle ragBundle = conversationHelper.buildRagPromptBundle(safeQuestion, ragHits);
        String systemPrompt = conversationHelper.resolveSystemPrompt(
                workTenantId,
                assistant.getSystemPromptOverride(),
                assistant.getPromptCode(),
                assistant.getPromptVersionLabel(),
                Collections.emptyMap()
        );
        List<ChatMessage> promptMessages = conversationHelper.buildChatMessages(
                systemPrompt,
                historyTurns,
                ragBundle.augmentedPrompt(),
                maxTurns,
                contextBudget
        );

        // 6. 估算输入 Token 并执行双层硬配额与频控强预检（123021 ~ 123025）
        int estimatedPromptTokens = FallbackTokenEstimator.estimatePromptTokens(promptMessages);
        quotaEnforcementService.checkQuotaBeforeCall(workTenantId, userId, model.getId(), estimatedPromptTokens);

        // 7. 落库用户消息与助手 STREAMING 占位消息
        String traceId = resolveTraceId();
        LocalDateTime now = LocalDateTime.now();
        Long finalUserMessageId = reusedUserMessageId;
        if (!regenerated) {
            ExtAiMessage userMsg = new ExtAiMessage();
            userMsg.setTenantId(workTenantId);
            userMsg.setSessionId(session.getId());
            userMsg.setUserId(userId);
            userMsg.setRole(AiMessageRole.USER.name());
            userMsg.setContent(safeQuestion);
            userMsg.setStatus(AiMessageStatus.COMPLETED.name());
            userMsg.setReplaced(0);
            userMsg.setPromptTokens(FallbackTokenEstimator.estimateTokens(safeQuestion));
            userMsg.setCompletionTokens(0);
            userMsg.setTotalTokens(userMsg.getPromptTokens());
            userMsg.setDurationMs(0L);
            userMsg.setTraceId(traceId);
            userMsg.setCreateTime(now);
            TenantContextHolder.runWithTenant(workTenantId, () -> messageMapper.insert(userMsg));
            finalUserMessageId = userMsg.getId();
            sessionMapper.incrementMessageCountAndTouch(session.getId(), workTenantId, userId, 1, now);
        }

        ExtAiMessage assistantPlaceholder = new ExtAiMessage();
        assistantPlaceholder.setTenantId(workTenantId);
        assistantPlaceholder.setSessionId(session.getId());
        assistantPlaceholder.setUserId(userId);
        assistantPlaceholder.setRole(AiMessageRole.ASSISTANT.name());
        assistantPlaceholder.setContent("");
        assistantPlaceholder.setStatus(AiMessageStatus.STREAMING.name());
        assistantPlaceholder.setReplaced(0);
        assistantPlaceholder.setModelId(model.getId());
        assistantPlaceholder.setModelNameSnapshot(model.getModelName());
        assistantPlaceholder.setPromptTokens(0);
        assistantPlaceholder.setCompletionTokens(0);
        assistantPlaceholder.setTotalTokens(0);
        assistantPlaceholder.setDurationMs(0L);
        assistantPlaceholder.setTraceId(traceId);
        assistantPlaceholder.setCreateTime(now);
        TenantContextHolder.runWithTenant(workTenantId, () -> messageMapper.insert(assistantPlaceholder));

        // 8. 登记短周期归属权、建立 SseEmitter 并立即推送首帧 event: meta 与检索上下文事件
        String streamId = IdUtil.fastSimpleUUID();
        int timeoutSeconds = properties != null && properties.getChat() != null
                && properties.getChat().getStreamTimeoutSeconds() > 0
                ? properties.getChat().getStreamTimeoutSeconds()
                : 300;
        Duration timeoutDuration = Duration.ofSeconds(timeoutSeconds);
        streamOwnershipStore.register(
                streamId,
                new AiStreamOwnershipStore.StreamOwner(workTenantId, userId, session.getId()),
                timeoutDuration.plusMinutes(1)
        );

        AtengAiStreamingProperties streamingProps = streamingPropertiesProvider != null
                ? streamingPropertiesProvider.getIfAvailable()
                : null;
        SseEmitter emitter = SseTokenStreamBridge.createEmitter(timeoutDuration.toMillis(), streamingProps);
        StreamExecutionSession execSession = new StreamExecutionSession(
                streamId,
                traceId,
                workTenantId,
                userId,
                operator.username(),
                session.getId(),
                assistant.getId(),
                assistantPlaceholder.getId(),
                model,
                safeQuestion,
                estimatedPromptTokens,
                ragHits,
                ragBundle,
                emitter,
                regenerated
        );

        emitMetaFrame(execSession, finalUserMessageId);
        if (!ragHits.isEmpty()) {
            emitRagRetrievedFrame(execSession);
        }

        // 9. 提前绑定取消与断线回调后，提交异步执行流式大模型生成
        registerLifecycleCallbacks(execSession);
        Runnable asyncTask = AsyncContext.wrap(() -> driveStreamingModel(execSession, promptMessages));
        if (streamExecutor != null) {
            streamExecutor.execute(asyncTask);
        } else {
            asyncTask.run();
        }
        return new PreparedStreamResult(streamId, session.getId(), emitter, streamingProps);
    }

    /**
     * 校验 {@code (tenant_id, user_id)} 流归属权后执行本机及 Redis Pub/Sub 跨节点取消。
     *
     * @param streamId 目标流式会话标识
     * @param operator 当前操作人上下文
     */
    public void cancelStream(String streamId, AiOperatorContext operator) {
        AiSessionService.assertPersonalChatAllowed(operator);
        String safeStreamId = AiContextSupport.trimToNull(streamId);
        if (safeStreamId == null) {
            throw new BusinessException(ExtAiResultCode.AI_STREAM_CANCEL_FORBIDDEN);
        }
        AiStreamOwnershipStore.StreamOwner owner = streamOwnershipStore.find(safeStreamId);
        if (owner == null
                || !Objects.equals(owner.tenantId(), operator.workTenantId())
                || !Objects.equals(owner.userId(), operator.userId())) {
            throw new BusinessException(ExtAiResultCode.AI_STREAM_CANCEL_FORBIDDEN);
        }
        streamCancelCoordinator.cancelAcrossCluster(safeStreamId);
        streamOwnershipStore.remove(safeStreamId);
    }

    private void registerLifecycleCallbacks(StreamExecutionSession execSession) {
        streamCancelCoordinator.registerLocal(execSession.streamId, () -> {
            execSession.explicitCancelled.set(true);
            finalizeAsAborted(execSession, true, null);
        });

        execSession.emitter.onTimeout(() -> {
            if (!execSession.finalized.get()) {
                cancelUnderlyingConnection(execSession.streamId);
                finalizeAsAborted(execSession, false, "SSE 流响应超时中断");
            }
            cleanupStreamResources(execSession.streamId);
        });

        execSession.emitter.onError(ex -> {
            if (!execSession.finalized.get()) {
                cancelUnderlyingConnection(execSession.streamId);
                finalizeAsAborted(execSession, execSession.explicitCancelled.get(), "客户端连接断开");
            }
            cleanupStreamResources(execSession.streamId);
        });

        execSession.emitter.onCompletion(() -> {
            if (!execSession.finalized.get()) {
                cancelUnderlyingConnection(execSession.streamId);
                finalizeAsAborted(execSession, execSession.explicitCancelled.get(), "SSE 会话提前关闭");
            }
            cleanupStreamResources(execSession.streamId);
        });
    }

    private void driveStreamingModel(StreamExecutionSession execSession, List<ChatMessage> promptMessages) {
        try {
            AiModelRegistry registry = modelRegistryProvider != null ? modelRegistryProvider.getIfAvailable() : null;
            StreamingChatLanguageModel streamingModel = registry != null
                    ? registry.getStreamingChatModel(ExtAiModelProvider.registryKey(execSession.model.getId()))
                    : null;
            if (streamingModel == null) {
                throw new BusinessException(ExtAiResultCode.AI_MODEL_UNAVAILABLE, "对话模型尚未加载或已停用");
            }

            StreamingResponseHandler<AiMessage> handler = new StreamingResponseHandler<>() {
                @Override
                public void onNext(String token) {
                    if (execSession.finalized.get() || execSession.explicitCancelled.get() || token == null) {
                        return;
                    }
                    execSession.markFirstTokenIfAbsent();
                    List<StreamToken> parts = execSession.extractor.feed(token);
                    emitTokenParts(execSession, parts);
                }

                @Override
                public void onComplete(Response<AiMessage> response) {
                    if (execSession.explicitCancelled.get()) {
                        finalizeAsAborted(execSession, true, null);
                        return;
                    }
                    finalizeAsCompleted(execSession, response);
                }

                @Override
                public void onError(Throwable error) {
                    if (execSession.explicitCancelled.get()) {
                        finalizeAsAborted(execSession, true, null);
                        return;
                    }
                    finalizeAsError(execSession, error);
                }
            };

            StreamContextHolder.setStreamId(execSession.streamId);
            try {
                TenantContextHolder.runWithTenant(execSession.tenantId, () ->
                        streamingModel.generate(promptMessages, handler)
                );
            } finally {
                StreamContextHolder.clear();
            }
        } catch (Throwable ex) {
            if (!execSession.explicitCancelled.get()) {
                finalizeAsError(execSession, ex);
            } else {
                finalizeAsAborted(execSession, true, null);
            }
        }
    }

    private void emitTokenParts(StreamExecutionSession execSession, List<StreamToken> parts) {
        if (CollectionUtils.isEmpty(parts)) {
            return;
        }
        for (StreamToken part : parts) {
            if (part == null || !StringUtils.hasLength(part.text()) || execSession.finalized.get()) {
                continue;
            }
            if (part.channel() == TokenChannel.REASONING) {
                execSession.reasoningBuf.append(part.text());
                sendEventSafely(execSession, TokenChannel.REASONING.getEventName(), part.text(), false);
            } else {
                execSession.textBuf.append(part.text());
                sendEventSafely(execSession, TokenChannel.TEXT.getEventName(), part.text(), false);
            }
        }
    }

    private void finalizeAsCompleted(StreamExecutionSession execSession, Response<AiMessage> response) {
        if (!execSession.finalized.compareAndSet(false, true)) {
            return;
        }
        try {
            List<StreamToken> tailTokens = execSession.extractor.finish();
            if (!CollectionUtils.isEmpty(tailTokens)) {
                for (StreamToken part : tailTokens) {
                    if (part == null || !StringUtils.hasLength(part.text())) {
                        continue;
                    }
                    if (part.channel() == TokenChannel.REASONING) {
                        execSession.reasoningBuf.append(part.text());
                        sendEventSafely(execSession, TokenChannel.REASONING.getEventName(), part.text(), false);
                    } else {
                        execSession.textBuf.append(part.text());
                        sendEventSafely(execSession, TokenChannel.TEXT.getEventName(), part.text(), false);
                    }
                }
            }

            String finalText = execSession.textBuf.toString();
            if (!StringUtils.hasText(finalText) && response != null && response.content() != null) {
                finalText = AiContextSupport.trimToNull(response.content().text());
                if (finalText == null) {
                    finalText = "";
                }
            }

            // 输出合规护栏审查
            GuardrailResult outGuard = conversationHelper.inspectOutputGuardrail(
                    finalText, execSession.tenantId, execSession.userId
            );
            if (outGuard != null && (outGuard.getAction() == GuardrailAction.BLOCK
                    || outGuard.getAction() == GuardrailAction.REPLACE || !outGuard.isAllowed())) {
                finalText = StringUtils.hasText(outGuard.getSafeContent())
                        ? outGuard.getSafeContent()
                        : "当前回复未通过企业安全合规审查，已由安全策略替换";
                Map<String, Object> replacePayload = new LinkedHashMap<>(2);
                replacePayload.put("content", finalText);
                replacePayload.put("reason", outGuard.getReason());
                sendEventSafely(execSession, "guardrail_replaced", toJson(replacePayload), true);
            }

            List<AiCitationVO> citations = Collections.emptyList();
            String citationsJson = null;
            if (!CollectionUtils.isEmpty(execSession.ragHits)) {
                citations = conversationHelper.extractCitationVos(finalText, execSession.ragBundle, execSession.ragHits);
                if (!CollectionUtils.isEmpty(citations)) {
                    citationsJson = conversationHelper.serializeCitations(citations);
                    sendEventSafely(execSession, "citation", citationsJson, true);
                }
            }

            TokenUsage usage = response != null ? response.tokenUsage() : null;
            int promptTokens = usage != null && usage.inputTokenCount() != null && usage.inputTokenCount() > 0
                    ? usage.inputTokenCount()
                    : execSession.estimatedPromptTokens;
            int completionTokens = usage != null && usage.outputTokenCount() != null && usage.outputTokenCount() > 0
                    ? usage.outputTokenCount()
                    : FallbackTokenEstimator.estimateTokens(execSession.reasoningBuf.toString() + finalText);
            int totalTokens = usage != null && usage.totalTokenCount() != null && usage.totalTokenCount() > 0
                    ? usage.totalTokenCount()
                    : promptTokens + completionTokens;
            boolean usedFallbackEstimate = usage == null || usage.totalTokenCount() == null;
            long durationMs = execSession.elapsedMs();
            String reasoning = AiContextSupport.trimToNull(execSession.reasoningBuf.toString());

            finalizeAssistantMessageInDb(
                    execSession,
                    AiMessageStatus.COMPLETED,
                    finalText,
                    reasoning,
                    citationsJson,
                    promptTokens,
                    completionTokens,
                    totalTokens,
                    durationMs,
                    null
            );
            int countDelta = execSession.regenerated ? 0 : 1;
            sessionMapper.incrementMessageCountAndTouch(
                    execSession.sessionId, execSession.tenantId, execSession.userId, countDelta, LocalDateTime.now()
            );

            quotaEnforcementService.recordUsage(
                    execSession.tenantId,
                    execSession.userId,
                    execSession.model.getId(),
                    promptTokens,
                    completionTokens,
                    totalTokens,
                    false
            );

            auditService.recordAudit(AiAuditWriteCommand.builder()
                    .tenantId(execSession.tenantId)
                    .traceId(execSession.traceId)
                    .sessionId(execSession.sessionId)
                    .assistantId(execSession.assistantId)
                    .userId(execSession.userId)
                    .username(execSession.username)
                    .invokeSource(AiAuditInvokeSource.CHAT_STREAM)
                    .modelId(execSession.model.getId())
                    .modelCode(execSession.model.getModelCode())
                    .modelType(execSession.model.getModelType())
                    .inputPricePerMillion(execSession.model.getInputPricePerMillion())
                    .outputPricePerMillion(execSession.model.getOutputPricePerMillion())
                    .rawPrompt(execSession.rawPrompt)
                    .rawResponse(finalText)
                    .promptTokens(promptTokens)
                    .completionTokens(completionTokens)
                    .totalTokens(totalTokens)
                    .estimated(usedFallbackEstimate)
                    .firstTokenMs(execSession.firstTokenMsOrNull())
                    .durationMs(durationMs)
                    .status(AiAuditStatus.SUCCESS)
                    .build());

            sendEventSafely(execSession, "done", SSE_DONE_PAYLOAD, false);
            completeEmitterSafely(execSession);
        } finally {
            cleanupStreamResources(execSession.streamId);
        }
    }

    private void finalizeAsAborted(StreamExecutionSession execSession, boolean explicitCancel, String abortReason) {
        if (!execSession.finalized.compareAndSet(false, true)) {
            return;
        }
        try {
            List<StreamToken> tailTokens = execSession.extractor.finish();
            if (!CollectionUtils.isEmpty(tailTokens)) {
                for (StreamToken part : tailTokens) {
                    if (part == null || !StringUtils.hasLength(part.text())) {
                        continue;
                    }
                    if (part.channel() == TokenChannel.REASONING) {
                        execSession.reasoningBuf.append(part.text());
                    } else {
                        execSession.textBuf.append(part.text());
                    }
                }
            }
            String partialText = execSession.textBuf.toString();
            String partialReasoning = AiContextSupport.trimToNull(execSession.reasoningBuf.toString());
            int completionTokens = FallbackTokenEstimator.estimateTokens(
                    (partialReasoning != null ? partialReasoning : "") + partialText
            );
            int promptTokens = execSession.estimatedPromptTokens;
            int totalTokens = promptTokens + completionTokens;
            long durationMs = execSession.elapsedMs();
            AiAuditStatus auditStatus = explicitCancel ? AiAuditStatus.CANCELLED : AiAuditStatus.CLIENT_ABORTED;

            finalizeAssistantMessageInDb(
                    execSession,
                    AiMessageStatus.CANCELLED,
                    partialText,
                    partialReasoning,
                    null,
                    promptTokens,
                    completionTokens,
                    totalTokens,
                    durationMs,
                    AiContextSupport.trimToNull(abortReason)
            );
            if (StringUtils.hasText(partialText) || StringUtils.hasText(partialReasoning) || !execSession.regenerated) {
                int countDelta = execSession.regenerated ? 0 : 1;
                sessionMapper.incrementMessageCountAndTouch(
                        execSession.sessionId, execSession.tenantId, execSession.userId, countDelta, LocalDateTime.now()
                );
            }

            quotaEnforcementService.recordUsage(
                    execSession.tenantId,
                    execSession.userId,
                    execSession.model.getId(),
                    promptTokens,
                    completionTokens,
                    totalTokens,
                    true
            );

            auditService.recordAudit(AiAuditWriteCommand.builder()
                    .tenantId(execSession.tenantId)
                    .traceId(execSession.traceId)
                    .sessionId(execSession.sessionId)
                    .assistantId(execSession.assistantId)
                    .userId(execSession.userId)
                    .username(execSession.username)
                    .invokeSource(AiAuditInvokeSource.CHAT_STREAM)
                    .modelId(execSession.model.getId())
                    .modelCode(execSession.model.getModelCode())
                    .modelType(execSession.model.getModelType())
                    .inputPricePerMillion(execSession.model.getInputPricePerMillion())
                    .outputPricePerMillion(execSession.model.getOutputPricePerMillion())
                    .rawPrompt(execSession.rawPrompt)
                    .rawResponse(partialText)
                    .promptTokens(promptTokens)
                    .completionTokens(completionTokens)
                    .totalTokens(totalTokens)
                    .estimated(true)
                    .firstTokenMs(execSession.firstTokenMsOrNull())
                    .durationMs(durationMs)
                    .status(auditStatus)
                    .errorMessage(abortReason)
                    .build());

            if (explicitCancel) {
                sendEventSafely(execSession, "done", SSE_DONE_PAYLOAD, false);
                completeEmitterSafely(execSession);
            } else {
                completeEmitterSafely(execSession);
            }
        } finally {
            cancelUnderlyingConnection(execSession.streamId);
            cleanupStreamResources(execSession.streamId);
        }
    }

    private void finalizeAsError(StreamExecutionSession execSession, Throwable error) {
        if (!execSession.finalized.compareAndSet(false, true)) {
            return;
        }
        try {
            String safeErr = resolveSafeErrorMessage(error);
            String partialText = execSession.textBuf.toString();
            String partialReasoning = AiContextSupport.trimToNull(execSession.reasoningBuf.toString());
            long durationMs = execSession.elapsedMs();
            int promptTokens = execSession.estimatedPromptTokens;
            int completionTokens = FallbackTokenEstimator.estimateTokens(
                    (partialReasoning != null ? partialReasoning : "") + partialText
            );
            int totalTokens = promptTokens + completionTokens;

            finalizeAssistantMessageInDb(
                    execSession,
                    AiMessageStatus.FAILED,
                    partialText,
                    partialReasoning,
                    null,
                    promptTokens,
                    completionTokens,
                    totalTokens,
                    durationMs,
                    safeErr
            );

            String errorCode = error instanceof BusinessException be && be.getResultCode() != null
                    ? String.valueOf(be.getResultCode().getCode())
                    : String.valueOf(ExtAiResultCode.AI_MODEL_UNAVAILABLE.getCode());

            auditService.recordAudit(AiAuditWriteCommand.builder()
                    .tenantId(execSession.tenantId)
                    .traceId(execSession.traceId)
                    .sessionId(execSession.sessionId)
                    .assistantId(execSession.assistantId)
                    .userId(execSession.userId)
                    .username(execSession.username)
                    .invokeSource(AiAuditInvokeSource.CHAT_STREAM)
                    .modelId(execSession.model.getId())
                    .modelCode(execSession.model.getModelCode())
                    .modelType(execSession.model.getModelType())
                    .rawPrompt(execSession.rawPrompt)
                    .rawResponse(partialText)
                    .promptTokens(promptTokens)
                    .completionTokens(completionTokens)
                    .totalTokens(totalTokens)
                    .estimated(true)
                    .firstTokenMs(execSession.firstTokenMsOrNull())
                    .durationMs(durationMs)
                    .status(AiAuditStatus.ERROR)
                    .errorCode(errorCode)
                    .errorMessage(safeErr)
                    .build());

            Map<String, Object> errPayload = new LinkedHashMap<>(2);
            errPayload.put("code", errorCode);
            errPayload.put("message", safeErr);
            sendEventSafely(execSession, "error", toJson(errPayload), true);
            completeEmitterSafely(execSession);
        } finally {
            cancelUnderlyingConnection(execSession.streamId);
            cleanupStreamResources(execSession.streamId);
        }
    }

    private void finalizeAssistantMessageInDb(
            StreamExecutionSession execSession,
            AiMessageStatus status,
            String content,
            String reasoningContent,
            String citationsJson,
            int promptTokens,
            int completionTokens,
            int totalTokens,
            long durationMs,
            String errorMessage
    ) {
        String truncatedErr = errorMessage != null && errorMessage.length() > 480
                ? errorMessage.substring(0, 480)
                : errorMessage;
        try {
            messageMapper.finalizeAssistantMessage(
                    execSession.assistantMessageId,
                    execSession.tenantId,
                    status.name(),
                    content != null ? content : "",
                    reasoningContent,
                    citationsJson,
                    execSession.model.getId(),
                    execSession.model.getModelName(),
                    promptTokens,
                    completionTokens,
                    totalTokens,
                    durationMs,
                    truncatedErr
            );
        } catch (Exception ex) {
            log.warn("落库助手最终消息失败: messageId={}, status={}, error={}",
                    execSession.assistantMessageId, status, ex.getMessage());
        }
    }

    private ExtAiSession createAutoSession(
            Long tenantId,
            Long userId,
            Long assistantId,
            String rawQuestion,
            Long overrideModelId
    ) {
        Long validOverride = overrideModelId != null && overrideModelId > 0L
                ? sessionService.normalizeOverrideModel(overrideModelId, tenantId)
                : null;
        String autoTitle = buildAutoSessionTitle(rawQuestion);
        LocalDateTime now = LocalDateTime.now();
        ExtAiSession entity = new ExtAiSession();
        entity.setTenantId(tenantId);
        entity.setUserId(userId);
        entity.setAssistantId(assistantId);
        entity.setTitle(autoTitle);
        entity.setOverrideModelId(validOverride);
        entity.setMessageCount(0);
        entity.setLastMessageTime(now);
        entity.setPinned(0);
        TenantContextHolder.runWithTenant(tenantId, () -> sessionMapper.insert(entity));
        return entity;
    }

    private List<AiConversationHelper.HistoryTurn> loadHistoryTurns(
            Long tenantId,
            Long sessionId,
            Long userId,
            Long excludeUserMessageId,
            Long excludeAssistantMessageId
    ) {
        List<ExtAiMessage> rows = messageMapper.selectActiveBySession(tenantId, sessionId, userId);
        if (CollectionUtils.isEmpty(rows)) {
            return Collections.emptyList();
        }
        List<AiConversationHelper.HistoryTurn> turns = new ArrayList<>(rows.size());
        for (ExtAiMessage msg : rows) {
            if (msg == null || msg.getId() == null) {
                continue;
            }
            if (msg.getId().equals(excludeUserMessageId) || msg.getId().equals(excludeAssistantMessageId)) {
                continue;
            }
            if (!AiMessageStatus.COMPLETED.name().equals(msg.getStatus())
                    && !AiMessageStatus.CANCELLED.name().equals(msg.getStatus())) {
                continue;
            }
            if (!StringUtils.hasText(msg.getContent())) {
                continue;
            }
            turns.add(new AiConversationHelper.HistoryTurn(
                    AiMessageRole.ASSISTANT.name().equals(msg.getRole()),
                    msg.getContent()
            ));
        }
        return turns;
    }

    private void emitMetaFrame(StreamExecutionSession execSession, Long userMessageId) {
        Map<String, Object> meta = new LinkedHashMap<>(10);
        meta.put("streamId", execSession.streamId);
        meta.put("sessionId", execSession.sessionId);
        meta.put("assistantId", execSession.assistantId);
        meta.put("userMessageId", userMessageId);
        meta.put("assistantMessageId", execSession.assistantMessageId);
        meta.put("modelId", execSession.model.getId());
        meta.put("modelCode", execSession.model.getModelCode());
        meta.put("modelName", execSession.model.getModelName());
        meta.put("regenerated", execSession.regenerated);
        meta.put("traceId", execSession.traceId);
        sendEventSafely(execSession, "meta", toJson(meta), true);
    }

    private void emitRagRetrievedFrame(StreamExecutionSession execSession) {
        int snippetMaxChars = conversationHelper.resolveCitationSnippetMaxChars();
        List<AiCitationVO> retrieved = new ArrayList<>(execSession.ragHits.size());
        for (int i = 0; i < execSession.ragHits.size(); i++) {
            AiRagRetrievalService.AiRagHit hit = execSession.ragHits.get(i);
            retrieved.add(AiCitationVO.builder()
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
        sendEventSafely(execSession, "rag_retrieved", toJson(retrieved), true);
    }

    private void sendEventSafely(
            StreamExecutionSession execSession,
            String eventName,
            String data,
            boolean jsonPayload
    ) {
        if (execSession.emitterClosed.get() || data == null) {
            return;
        }
        execSession.sendLock.lock();
        try {
            if (execSession.emitterClosed.get()) {
                return;
            }
            MediaType mediaType = jsonPayload ? MediaType.APPLICATION_JSON : MediaType.TEXT_PLAIN;
            execSession.emitter.send(SseEmitter.event().name(eventName).data(data, mediaType));
        } catch (Exception ex) {
            execSession.emitterClosed.set(true);
            log.debug("SSE 推送事件失败（连接可能已关闭）: streamId={}, event={}, error={}",
                    execSession.streamId, eventName, ex.getMessage());
        } finally {
            execSession.sendLock.unlock();
        }
    }

    private void completeEmitterSafely(StreamExecutionSession execSession) {
        if (!execSession.emitterClosed.compareAndSet(false, true)) {
            return;
        }
        execSession.sendLock.lock();
        try {
            execSession.emitter.complete();
        } catch (Exception ex) {
            log.debug("关闭 SseEmitter 异常: streamId={}, error={}", execSession.streamId, ex.getMessage());
        } finally {
            execSession.sendLock.unlock();
        }
    }

    private void cancelUnderlyingConnection(String streamId) {
        ActiveStreamRegistry registry = activeStreamRegistryProvider != null
                ? activeStreamRegistryProvider.getIfAvailable()
                : null;
        if (registry != null) {
            registry.cancel(streamId);
        }
    }

    private void cleanupStreamResources(String streamId) {
        streamCancelCoordinator.unregisterLocal(streamId);
        streamOwnershipStore.remove(streamId);
        ActiveStreamRegistry registry = activeStreamRegistryProvider != null
                ? activeStreamRegistryProvider.getIfAvailable()
                : null;
        if (registry != null) {
            registry.unregister(streamId);
        }
    }

    private int clampHistoryTurns(Integer raw) {
        int maxTurns = properties != null && properties.getChat() != null
                && properties.getChat().getMaxHistoryTurns() > 0
                ? properties.getChat().getMaxHistoryTurns()
                : 20;
        int val = raw != null ? raw : 6;
        return Math.max(0, Math.min(val, maxTurns));
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            return "{}";
        }
    }

    private static String buildAutoSessionTitle(String question) {
        String singleLine = question.replaceAll("[\\r\\n\\t]+", " ").trim();
        if (singleLine.length() <= 40) {
            return singleLine;
        }
        return singleLine.substring(0, 37) + "...";
    }

    private static String resolveTraceId() {
        String mdcTrace = AiContextSupport.trimToNull(MDC.get("traceId"));
        return mdcTrace != null ? mdcTrace : IdUtil.fastSimpleUUID();
    }

    private static String resolveSafeErrorMessage(Throwable error) {
        if (error == null) {
            return "流式对话服务暂时不可用";
        }
        String msg = AiContextSupport.trimToNull(error.getMessage());
        return msg != null ? msg : error.getClass().getSimpleName();
    }

    /**
     * 已就绪命名 SSE 流包装结果（供控制器构建带抗缓冲头的 {@code ResponseEntity<SseEmitter>}）。
     */
    public record PreparedStreamResult(
            String streamId,
            Long sessionId,
            SseEmitter emitter,
            AtengAiStreamingProperties streamingProperties
    ) {
    }

    private static final class StreamExecutionSession {

        final String streamId;
        final String traceId;
        final Long tenantId;
        final Long userId;
        final String username;
        final Long sessionId;
        final Long assistantId;
        final Long assistantMessageId;
        final ExtAiModel model;
        final String rawPrompt;
        final int estimatedPromptTokens;
        final List<AiRagRetrievalService.AiRagHit> ragHits;
        final AiConversationHelper.RagPromptBundle ragBundle;
        final SseEmitter emitter;
        final boolean regenerated;
        final long startNs = System.nanoTime();
        final AtomicLong firstTokenNs = new AtomicLong(-1L);
        final AtomicBoolean finalized = new AtomicBoolean(false);
        final AtomicBoolean explicitCancelled = new AtomicBoolean(false);
        final AtomicBoolean emitterClosed = new AtomicBoolean(false);
        final ReentrantLock sendLock = new ReentrantLock();
        final ReasonerTokenExtractor extractor = new ReasonerTokenExtractor();
        final StringBuilder textBuf = new StringBuilder();
        final StringBuilder reasoningBuf = new StringBuilder();

        StreamExecutionSession(
                String streamId,
                String traceId,
                Long tenantId,
                Long userId,
                String username,
                Long sessionId,
                Long assistantId,
                Long assistantMessageId,
                ExtAiModel model,
                String rawPrompt,
                int estimatedPromptTokens,
                List<AiRagRetrievalService.AiRagHit> ragHits,
                AiConversationHelper.RagPromptBundle ragBundle,
                SseEmitter emitter,
                boolean regenerated
        ) {
            this.streamId = streamId;
            this.traceId = traceId;
            this.tenantId = tenantId;
            this.userId = userId;
            this.username = username;
            this.sessionId = sessionId;
            this.assistantId = assistantId;
            this.assistantMessageId = assistantMessageId;
            this.model = model;
            this.rawPrompt = rawPrompt;
            this.estimatedPromptTokens = estimatedPromptTokens;
            this.ragHits = ragHits;
            this.ragBundle = ragBundle;
            this.emitter = emitter;
            this.regenerated = regenerated;
        }

        void markFirstTokenIfAbsent() {
            firstTokenNs.compareAndSet(-1L, System.nanoTime());
        }

        Long firstTokenMsOrNull() {
            long val = firstTokenNs.get();
            if (val <= 0L) {
                return null;
            }
            return Math.max(0L, (val - startNs) / 1_000_000L);
        }

        long elapsedMs() {
            return Math.max(1L, (System.nanoTime() - startNs) / 1_000_000L);
        }
    }
}
