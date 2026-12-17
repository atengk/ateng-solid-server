package io.github.atengk.solid.ext.ai.service;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiEmbeddingModel;
import dev.langchain4j.model.output.Response;
import io.github.atengk.boot.ai.factory.OpenAiModelFactory;
import io.github.atengk.boot.ai.properties.AiModelConfig;
import io.github.atengk.boot.ai.rag.rerank.OpenAiCompatibleReranker;
import io.github.atengk.boot.ai.rag.rerank.RerankProtocol;
import io.github.atengk.boot.ai.rag.rerank.RerankResult;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.ai.entity.ExtAiModel;
import io.github.atengk.solid.ext.ai.enums.AiModelType;
import io.github.atengk.solid.ext.ai.enums.ExtAiResultCode;
import io.github.atengk.solid.ext.ai.support.AiContextSupport;
import io.github.atengk.solid.ext.ai.support.AiModelSecretCodec;
import io.github.atengk.solid.ext.ai.vo.AiModelTestResultVO;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 已落库 AI 模型最小化受限连通性探活执行器（支持 {@code CHAT}/{@code EMBEDDING}/{@code RERANK} 与百炼重排协议，禁重定向、强限超时并回收连接池）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RequiredArgsConstructor
public class AiModelProbeExecutor {

    private static final String PROBE_PING_TEXT = "ping";

    private final AiModelSecretCodec secretCodec;

    /**
     * 对已落库模型执行最小 1-token / 单句探活，探测完成后立即释放底层 HTTP 客户端资源。
     *
     * @param model             已持久化模型实体（密钥已透明解密）
     * @param normalizedBaseUrl 已通过 SSRF 双检的基址 URL
     * @param timeout           强限超时时间（<= 10s）
     * @return 探活结果视图
     */
    public AiModelTestResultVO probe(ExtAiModel model, String normalizedBaseUrl, Duration timeout) {
        AiModelType modelType = AiModelType.valueOf(model.getModelType());
        Duration effectiveTimeout = timeout != null && !timeout.isNegative() && !timeout.isZero()
                ? timeout
                : Duration.ofSeconds(10);
        long startNanos = System.nanoTime();
        try {
            return switch (modelType) {
                case CHAT -> probeChat(model, normalizedBaseUrl, effectiveTimeout, startNanos);
                case EMBEDDING -> probeEmbedding(model, normalizedBaseUrl, effectiveTimeout, startNanos);
                case RERANK -> probeRerank(model, normalizedBaseUrl, effectiveTimeout, startNanos);
            };
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            String detail = sanitizeErrorDetail(ex, model.getApiKeyEncrypted());
            throw new BusinessException(
                    ExtAiResultCode.AI_MODEL_TEST_FAILED,
                    "模型连通性探测失败: " + detail,
                    ex
            );
        }
    }

    private AiModelTestResultVO probeChat(
            ExtAiModel model,
            String normalizedBaseUrl,
            Duration timeout,
            long startNanos
    ) {
        AiModelConfig config = buildModelConfig(model, normalizedBaseUrl, timeout);
        config.setMaxTokens(1);
        OpenAiChatModel chatModel = OpenAiModelFactory.createChatModel(config);
        try {
            var response = chatModel.generate(UserMessage.from(PROBE_PING_TEXT));
            if (response == null || response.content() == null) {
                throw new BusinessException(ExtAiResultCode.AI_MODEL_TEST_FAILED, "上游对话模型未返回有效响应内容");
            }
            long latencyMs = elapsedMillis(startNanos);
            return AiModelTestResultVO.builder()
                    .modelId(model.getId())
                    .modelCode(model.getModelCode())
                    .modelType(model.getModelType())
                    .reachable(Boolean.TRUE)
                    .latencyMs(latencyMs)
                    .message("对话模型连通性探测成功")
                    .build();
        } finally {
            OpenAiModelFactory.closeModel(chatModel);
        }
    }

    private AiModelTestResultVO probeEmbedding(
            ExtAiModel model,
            String normalizedBaseUrl,
            Duration timeout,
            long startNanos
    ) {
        AiModelConfig config = buildModelConfig(model, normalizedBaseUrl, timeout);
        config.setDimensions(model.getEmbeddingDimension());
        OpenAiEmbeddingModel embeddingModel = OpenAiModelFactory.createEmbeddingModel(
                config, model.getEmbeddingDimension()
        );
        try {
            Response<Embedding> response = embeddingModel.embed(PROBE_PING_TEXT);
            Embedding embedding = response != null ? response.content() : null;
            if (embedding == null || embedding.vector() == null || embedding.vector().length == 0) {
                throw new BusinessException(ExtAiResultCode.AI_MODEL_TEST_FAILED, "上游嵌入模型未返回有效向量");
            }
            int actualDim = embedding.vector().length;
            Integer expectedDim = model.getEmbeddingDimension();
            if (expectedDim != null && expectedDim > 0 && actualDim != expectedDim) {
                throw new BusinessException(
                        ExtAiResultCode.AI_MODEL_TEST_FAILED,
                        "嵌入向量维度不匹配：预期 " + expectedDim + " 维，实际返回 " + actualDim + " 维"
                );
            }
            long latencyMs = elapsedMillis(startNanos);
            return AiModelTestResultVO.builder()
                    .modelId(model.getId())
                    .modelCode(model.getModelCode())
                    .modelType(model.getModelType())
                    .reachable(Boolean.TRUE)
                    .latencyMs(latencyMs)
                    .detectedDimension(actualDim)
                    .message("嵌入模型连通性及维度探测成功")
                    .build();
        } finally {
            OpenAiModelFactory.closeModel(embeddingModel);
        }
    }

    private AiModelTestResultVO probeRerank(
            ExtAiModel model,
            String normalizedBaseUrl,
            Duration timeout,
            long startNanos
    ) {
        RerankProtocol protocol = resolveRerankProtocol(model.getRerankProtocol());
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(timeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        OpenAiCompatibleReranker reranker = new OpenAiCompatibleReranker(
                normalizedBaseUrl,
                model.getApiKeyEncrypted(),
                model.getModelIdentifier(),
                timeout,
                null,
                protocol,
                httpClient
        );
        List<RerankResult> results = reranker.rerank(PROBE_PING_TEXT, List.of(TextSegment.from("pong")), 1);
        if (results == null || results.isEmpty()) {
            throw new BusinessException(ExtAiResultCode.AI_MODEL_TEST_FAILED, "上游重排模型未返回有效评分结果");
        }
        long latencyMs = elapsedMillis(startNanos);
        return AiModelTestResultVO.builder()
                .modelId(model.getId())
                .modelCode(model.getModelCode())
                .modelType(model.getModelType())
                .reachable(Boolean.TRUE)
                .latencyMs(latencyMs)
                .message("重排模型连通性探测成功")
                .build();
    }

    private AiModelConfig buildModelConfig(ExtAiModel model, String normalizedBaseUrl, Duration timeout) {
        AiModelConfig config = new AiModelConfig();
        config.setBaseUrl(normalizedBaseUrl);
        config.setApiKey(model.getApiKeyEncrypted());
        config.setModelName(model.getModelIdentifier());
        config.setTimeout(timeout);
        config.setTotalTimeout(timeout);
        config.setMaxRetries(0);
        Map<String, String> headers = secretCodec.decodeCustomHeaders(model.getCustomHeadersEncrypted());
        if (!headers.isEmpty()) {
            config.setCustomHeaders(headers);
        }
        return config;
    }

    private static RerankProtocol resolveRerankProtocol(String rawProtocol) {
        String trimmed = AiContextSupport.trimToNull(rawProtocol);
        if (trimmed == null) {
            return RerankProtocol.AUTO;
        }
        return RerankProtocol.valueOf(trimmed.toUpperCase(Locale.ROOT));
    }

    private static long elapsedMillis(long startNanos) {
        return Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
    }

    private static String sanitizeErrorDetail(Throwable throwable, String rawSecret) {
        Throwable cursor = throwable;
        String message = throwable.getMessage();
        while (cursor != null && !StringUtils.hasText(message)) {
            cursor = cursor.getCause();
            if (cursor != null) {
                message = cursor.getMessage();
            }
        }
        if (!StringUtils.hasText(message)) {
            return throwable.getClass().getSimpleName();
        }
        String sanitized = message;
        if (StringUtils.hasText(rawSecret)) {
            sanitized = sanitized.replace(rawSecret, "****");
        }
        return sanitized.length() > 240 ? sanitized.substring(0, 240) + "..." : sanitized;
    }
}
