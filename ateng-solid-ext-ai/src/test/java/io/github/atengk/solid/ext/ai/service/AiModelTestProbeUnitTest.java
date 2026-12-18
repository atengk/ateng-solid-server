package io.github.atengk.solid.ext.ai.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.ai.entity.ExtAiModel;
import io.github.atengk.solid.ext.ai.enums.ExtAiResultCode;
import io.github.atengk.solid.ext.ai.support.AiModelSecretCodec;
import io.github.atengk.solid.ext.ai.vo.AiModelTestResultVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link AiModelProbeExecutor} 基于本地离线 {@link HttpServer} 的三类模型与百炼重排探活单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class AiModelTestProbeUnitTest {

    @Test
    @DisplayName("离线仿真 CHAT / EMBEDDING / OpenAI RERANK / DashScope RERANK 探活与维度失配拦截")
    void shouldProbeChatEmbeddingAndDualRerankProtocols() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            server.createContext("/v1/chat/completions", exchange -> writeJson(exchange, 200, """
                    {
                      "id": "chatcmpl-test",
                      "object": "chat.completion",
                      "created": 1700000000,
                      "model": "gpt-4o-mini",
                      "choices": [{
                        "index": 0,
                        "message": {"role": "assistant", "content": "ok"},
                        "finish_reason": "stop"
                      }],
                      "usage": {"prompt_tokens": 2, "completion_tokens": 1, "total_tokens": 3}
                    }
                    """));
            server.createContext("/v1/embeddings", exchange -> writeJson(exchange, 200, """
                    {
                      "object": "list",
                      "data": [{"object": "embedding", "index": 0, "embedding": [0.25, 0.5, 0.75, 0.1]}],
                      "model": "bge-m3",
                      "usage": {"prompt_tokens": 1, "total_tokens": 1}
                    }
                    """));
            server.createContext("/v1/rerank", exchange -> writeJson(exchange, 200, """
                    {
                      "id": "rerank-openai-1",
                      "results": [{"index": 0, "relevance_score": 0.96}]
                    }
                    """));
            server.createContext("/api/v1/services/rerank/text-rerank/text-rerank", exchange -> writeJson(exchange, 200, """
                    {
                      "request_id": "req-ds-1",
                      "output": {
                        "results": [{"index": 0, "relevance_score": 0.91}]
                      }
                    }
                    """));
            server.start();

            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            AiModelProbeExecutor executor = new AiModelProbeExecutor(new AiModelSecretCodec(new ObjectMapper()));

            ExtAiModel chat = baseModel(1L, "chat-test", "CHAT", baseUrl + "/v1", "gpt-4o-mini");
            AiModelTestResultVO chatRes = executor.probe(chat, chat.getBaseUrl(), Duration.ofSeconds(5));
            assertThat(chatRes.getReachable()).isTrue();

            ExtAiModel embOk = baseModel(2L, "emb-ok", "EMBEDDING", baseUrl + "/v1", "bge-m3");
            embOk.setEmbeddingDimension(4);
            AiModelTestResultVO embRes = executor.probe(embOk, embOk.getBaseUrl(), Duration.ofSeconds(5));
            assertThat(embRes.getReachable()).isTrue();
            assertThat(embRes.getDetectedDimension()).isEqualTo(4);

            // 维度不匹配应报错 123007
            ExtAiModel embMismatch = baseModel(3L, "emb-bad", "EMBEDDING", baseUrl + "/v1", "bge-m3");
            embMismatch.setEmbeddingDimension(1024);
            assertThatThrownBy(() -> executor.probe(embMismatch, embMismatch.getBaseUrl(), Duration.ofSeconds(5)))
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getCode())
                    .isEqualTo(ExtAiResultCode.AI_MODEL_TEST_FAILED.getCode());

            ExtAiModel rerankOpenAi = baseModel(4L, "rerank-oa", "RERANK", baseUrl + "/v1", "bge-reranker");
            rerankOpenAi.setRerankProtocol("OPENAI_COMPATIBLE");
            assertThat(executor.probe(rerankOpenAi, rerankOpenAi.getBaseUrl(), Duration.ofSeconds(5)).getReachable())
                    .isTrue();

            ExtAiModel rerankDashScope = baseModel(
                    5L, "rerank-ds", "RERANK",
                    baseUrl + "/api/v1/services/rerank/text-rerank/text-rerank", "gte-rerank"
            );
            rerankDashScope.setRerankProtocol("DASHSCOPE");
            assertThat(executor.probe(rerankDashScope, rerankDashScope.getBaseUrl(), Duration.ofSeconds(5)).getReachable())
                    .isTrue();
        } finally {
            server.stop(0);
        }
    }

    private static ExtAiModel baseModel(Long id, String code, String type, String baseUrl, String identifier) {
        ExtAiModel model = new ExtAiModel();
        model.setId(id);
        model.setModelCode(code);
        model.setModelType(type);
        model.setBaseUrl(baseUrl);
        model.setModelIdentifier(identifier);
        model.setApiKeyEncrypted("sk-mock-secret-value");
        return model;
    }

    private static void writeJson(com.sun.net.httpserver.HttpExchange exchange, int status, String body)
            throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }
}
