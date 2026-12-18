package io.github.atengk.solid.ext.ai.rag;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import io.github.atengk.boot.ai.registry.EmbeddingModelRegistry;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.ai.entity.ExtAiKb;
import io.github.atengk.solid.ext.ai.entity.ExtAiKbChunk;
import io.github.atengk.solid.ext.ai.entity.ExtAiKbDoc;
import io.github.atengk.solid.ext.ai.entity.ExtAiModel;
import io.github.atengk.solid.ext.ai.enums.AiKbRetrievalMode;
import io.github.atengk.solid.ext.ai.enums.AiModelType;
import io.github.atengk.solid.ext.ai.enums.AiVisibilityScope;
import io.github.atengk.solid.ext.ai.enums.ExtAiResultCode;
import io.github.atengk.solid.ext.ai.mapper.ExtAiKbChunkMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiKbDocMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiKbMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiModelMapper;
import io.github.atengk.solid.ext.ai.properties.SolidExtAiProperties;
import io.github.atengk.solid.ext.ai.support.AiEndpointSsrfGuard;
import io.github.atengk.solid.ext.ai.support.AiVisibilityEvaluator;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.env.MockEnvironment;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link AiVectorCodec}、{@link DbBoundedVectorIndexCache} 有界 LRU 预算、
 * 缓存清空懒加载重建及 {@link AiRagRetrievalService} 异构多库 RRF + 重排融合单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class DbBoundedVectorIndexCacheAndFusionTest {

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        for (Class<?> entityClass : List.of(
                ExtAiKbDoc.class, ExtAiKb.class, ExtAiKbChunk.class, ExtAiModel.class)) {
            if (TableInfoHelper.getTableInfo(entityClass) == null) {
                TableInfoHelper.initTableInfo(assistant, entityClass);
            }
        }
    }

    @Test
    @DisplayName("小端 float32 Base64 往返精确还原且 db 有界缓存严格拦截超限与执行 LRU 淘汰及懒加载重建")
    void shouldEncodeDecodeVectorsEnforceBoundsAndLazyReload() {
        float[] original = new float[]{0.8f, -0.2f, 0.5f, 0.1f};
        String b64 = AiVectorCodec.encodeFloat32Base64(original);
        float[] decoded = AiVectorCodec.decodeFloat32Base64(b64);
        assertThat(decoded).containsExactly(original);
        assertThat(AiVectorCodec.cosineSimilarity(original, decoded)).isCloseTo(1.0d, within(1e-6));

        ExtAiKbChunkMapper chunkMapper = mock(ExtAiKbChunkMapper.class);
        ExtAiKbDocMapper docMapper = mock(ExtAiKbDocMapper.class);
        SolidExtAiProperties props = new SolidExtAiProperties();
        props.getVectorStore().setDbMaxChunksPerKb(3);
        props.getVectorStore().setDbMaxTotalChunks(4);
        props.getVectorStore().setDbCacheTtlSeconds(600);

        DbBoundedVectorIndexCache cache = new DbBoundedVectorIndexCache(chunkMapper, docMapper, props, new ObjectMapper());

        // 1. 单库超出 3 切片硬上限抛 123012
        assertThatThrownBy(() -> cache.assertDbKbCapacity(4))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ExtAiResultCode.AI_KB_CAPACITY_EXCEEDED.getCode());

        // 2. 先后加载两座各 3 切片的知识库 -> 全局预算 4 触发 LRU 淘汰最早的知识库 10L
        when(chunkMapper.selectEnabledByKbAndVersion(1L, 10L, 1)).thenReturn(List.of(
                chunk(1001L, 1L, 10L, 100L, 1, 1, "报销标准说明", new float[]{1f, 0f}),
                chunk(1002L, 1L, 10L, 100L, 1, 2, "住宿费标准", new float[]{0f, 1f}),
                chunk(1003L, 1L, 10L, 100L, 1, 3, "交通费报销", new float[]{0.8f, 0.2f})
        ));
        when(chunkMapper.selectEnabledByKbAndVersion(1L, 20L, 1)).thenReturn(List.of(
                chunk(2001L, 1L, 20L, 200L, 1, 1, "年假规定", new float[]{1f, 0f}),
                chunk(2002L, 1L, 20L, 200L, 1, 2, "病假规定", new float[]{0f, 1f}),
                chunk(2003L, 1L, 20L, 200L, 1, 3, "调休制度", new float[]{0.5f, 0.5f})
        ));
        ExtAiKbDoc docA = new ExtAiKbDoc();
        docA.setId(100L);
        docA.setDocName("财务制度.md");
        ExtAiKbDoc docB = new ExtAiKbDoc();
        docB.setId(200L);
        docB.setDocName("考勤制度.md");
        when(docMapper.selectList(any())).thenReturn(List.of(docA, docB));

        cache.getOrLoadShard(1L, 10L, 1);
        assertThat(cache.getGlobalCachedChunkCount()).isEqualTo(3);

        cache.getOrLoadShard(1L, 20L, 1);
        assertThat(cache.getGlobalCachedChunkCount()).isLessThanOrEqualTo(4);
        assertThat(cache.getCachedChunkCount(1L, 10L)).isZero();
        assertThat(cache.getCachedChunkCount(1L, 20L)).isEqualTo(3);

        // 3. 清空缓存模拟重启后，仍可透明懒加载还原分片
        cache.evictAll();
        assertThat(cache.getGlobalCachedChunkCount()).isZero();
        DbBoundedVectorIndexCache.KbIndexShard reloaded = cache.getOrLoadShard(1L, 10L, 1);
        assertThat(reloaded.chunkCount()).isEqualTo(3);
        assertThat(reloaded.entries().get(0).docName()).isEqualTo("财务制度.md");
    }

    @Test
    @DisplayName("异构多库按模型分组仅调 1 次嵌入并融合 RRF 与百炼/OpenAI 重排")
    void shouldFuseHeterogeneousKbsAndApplyRerank() throws IOException {
        HttpServer rerankServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        rerankServer.createContext("/api/v1/services/rerank/text-rerank/text-rerank", exchange -> {
            byte[] reqBytes = exchange.getRequestBody().readAllBytes();
            String reqStr = new String(reqBytes, StandardCharsets.UTF_8);
            // 解析请求文档顺序给含“差旅报销”或“多维向量”文档更高重排分数
            var reqNode = new ObjectMapper().readTree(reqStr);
            var docs = reqNode.path("input").path("documents");
            StringBuilder resultsJson = new StringBuilder("[");
            for (int i = 0; i < docs.size(); i++) {
                String txt = docs.get(i).asText();
                double score = txt.contains("差旅报销") ? 0.96 : (txt.contains("8维") ? 0.88 : 0.40);
                if (i > 0) {
                    resultsJson.append(",");
                }
                resultsJson.append("{\"index\":").append(i).append(",\"relevance_score\":").append(score).append("}");
            }
            resultsJson.append("]");
            String resp = "{\"request_id\":\"unit-rr-1\",\"output\":{\"results\":" + resultsJson + "}}";
            byte[] out = resp.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, out.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(out);
            }
        });
        rerankServer.start();

        try {
            ExtAiKbMapper kbMapper = mock(ExtAiKbMapper.class);
            ExtAiModelMapper modelMapper = mock(ExtAiModelMapper.class);
            ExtAiKbChunkMapper chunkMapper = mock(ExtAiKbChunkMapper.class);
            ExtAiKbDocMapper docMapper = mock(ExtAiKbDocMapper.class);
            EmbeddingModelRegistry embRegistry = mock(EmbeddingModelRegistry.class);
            SolidExtAiProperties props = new SolidExtAiProperties();
            props.getAllowedInternalHosts().add("127.0.0.1");
            ObjectMapper om = new ObjectMapper();

            DbBoundedVectorIndexCache cache = new DbBoundedVectorIndexCache(chunkMapper, docMapper, props, om);
            AiEndpointSsrfGuard ssrfGuard = new AiEndpointSsrfGuard(props, new MockEnvironment());
            AiVisibilityEvaluator visEval = new AiVisibilityEvaluator(emptyProvider(), emptyProvider());

            AiRagRetrievalService retrievalService = new AiRagRetrievalService(
                    kbMapper, modelMapper, cache, null, embRegistry, visEval, ssrfGuard, om
            );

            // KB1(4d, model=101), KB2(4d, model=101 复用同组嵌入), KB3(8d, model=102)
            ExtAiKb kb1 = buildKb(10L, 1L, "KB-4D-A", AiKbRetrievalMode.HYBRID, 101L, 4);
            ExtAiKb kb2 = buildKb(20L, 1L, "KB-4D-B", AiKbRetrievalMode.HYBRID, 101L, 4);
            ExtAiKb kb3 = buildKb(30L, 1L, "KB-8D-C", AiKbRetrievalMode.HYBRID, 102L, 8);
            when(kbMapper.selectBatchIds(any())).thenReturn(List.of(kb1, kb2, kb3));

            ExtAiModel m101 = buildModel(101L, 1L, AiModelType.EMBEDDING, "http://127.0.0.1/v1", 4, null);
            ExtAiModel m102 = buildModel(102L, 1L, AiModelType.EMBEDDING, "http://127.0.0.1/v1", 8, null);
            ExtAiModel mRerank = buildModel(
                    103L, 1L, AiModelType.RERANK,
                    "http://127.0.0.1:" + rerankServer.getAddress().getPort()
                            + "/api/v1/services/rerank/text-rerank/text-rerank",
                    null, "DASHSCOPE"
            );
            when(modelMapper.selectActiveByIdWithoutTenant(101L)).thenReturn(m101);
            when(modelMapper.selectActiveByIdWithoutTenant(102L)).thenReturn(m102);
            when(modelMapper.selectActiveByIdWithoutTenant(103L)).thenReturn(mRerank);

            AtomicInteger model101Calls = new AtomicInteger(0);
            AtomicInteger model102Calls = new AtomicInteger(0);
            EmbeddingModel emb101 = new FixedEmbeddingModel(new float[]{1f, 0f, 0f, 0f}, model101Calls);
            EmbeddingModel emb102 = new FixedEmbeddingModel(new float[]{1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f}, model102Calls);
            when(embRegistry.getModel("m:101")).thenReturn(emb101);
            when(embRegistry.getModel("m:102")).thenReturn(emb102);

            when(chunkMapper.selectEnabledByKbAndVersion(1L, 10L, 1)).thenReturn(List.of(
                    chunk(1001L, 1L, 10L, 501L, 1, 1, "差旅报销餐饮补贴规则", new float[]{0.9f, 0.1f, 0f, 0f})
            ));
            when(chunkMapper.selectEnabledByKbAndVersion(1L, 20L, 1)).thenReturn(List.of(
                    chunk(2001L, 1L, 20L, 502L, 1, 1, "办公用品申请普通说明", new float[]{0.7f, 0.2f, 0f, 0f})
            ));
            when(chunkMapper.selectEnabledByKbAndVersion(1L, 30L, 1)).thenReturn(List.of(
                    chunk(3001L, 1L, 30L, 503L, 1, 1, "8维向量检索专项手册", new float[]{0.95f, 0f, 0f, 0f, 0f, 0f, 0f, 0f})
            ));
            when(docMapper.selectList(any())).thenReturn(List.of());

            AiRagRetrievalService.AiRagRetrieveResult result = retrievalService.retrieve(
                    AiRagRetrievalService.AiRagRetrieveCommand.builder()
                            .tenantId(1L)
                            .userId(9L)
                            .superAdmin(false)
                            .kbIds(List.of(10L, 20L, 30L))
                            .query("差旅报销补贴和向量规范")
                            .topK(3)
                            .minScore(0.50d)
                            .rerankModelId(103L)
                            .rerankTopN(3)
                            .build()
            );

            // 同嵌入模型(101)被 KB1 与 KB2 共享，整个查询过程仅调用 1 次 embed；异构 8d 模型(102)调用 1 次
            assertThat(model101Calls.get()).isEqualTo(1);
            assertThat(model102Calls.get()).isEqualTo(1);
            assertThat(result.reranked()).isTrue();
            assertThat(result.effectiveKbIds()).containsExactlyInAnyOrder(10L, 20L, 30L);
            // minScore=0.50 滤除分数 0.40 的普通片段，仅保留 Top1 0.96 与 Top2 0.88
            assertThat(result.hits()).hasSize(2);
            assertThat(result.hits().get(0).chunkId()).isEqualTo(1001L);
            assertThat(result.hits().get(0).rerankScore()).isCloseTo(0.96d, within(1e-3));
            assertThat(result.hits().get(1).chunkId()).isEqualTo(3001L);
        } finally {
            rerankServer.stop(0);
        }
    }

    private static ExtAiKb buildKb(
            long kbId,
            long tenantId,
            String name,
            AiKbRetrievalMode mode,
            Long modelId,
            int dim
    ) {
        ExtAiKb kb = new ExtAiKb();
        kb.setId(kbId);
        kb.setTenantId(tenantId);
        kb.setKbCode("code-" + kbId);
        kb.setKbName(name);
        kb.setRetrievalMode(mode.name());
        kb.setEmbeddingModelId(modelId);
        kb.setEmbeddingDimension(dim);
        kb.setActiveIndexVersion(1);
        kb.setVisibilityScope(AiVisibilityScope.ALL_TENANT.name());
        kb.setOwnerUserId(9L);
        kb.setStatus(0);
        return kb;
    }

    private static ExtAiModel buildModel(
            long id,
            long tenantId,
            AiModelType type,
            String baseUrl,
            Integer dim,
            String rerankProtocol
    ) {
        ExtAiModel model = new ExtAiModel();
        model.setId(id);
        model.setTenantId(tenantId);
        model.setModelCode("m-" + id);
        model.setModelName("model-" + id);
        model.setModelType(type.name());
        model.setBaseUrl(baseUrl);
        model.setModelIdentifier("mock-model-" + id);
        model.setApiKeyEncrypted("sk-mock-secret-" + id);
        model.setEmbeddingDimension(dim);
        model.setRerankProtocol(rerankProtocol);
        model.setStatus(0);
        model.setPlatformShared(0);
        return model;
    }

    private static ExtAiKbChunk chunk(
            long id,
            long tenantId,
            long kbId,
            long docId,
            int ver,
            int chunkNo,
            String content,
            float[] vector
    ) {
        ExtAiKbChunk c = new ExtAiKbChunk();
        c.setId(id);
        c.setTenantId(tenantId);
        c.setKbId(kbId);
        c.setDocId(docId);
        c.setIndexVersion(ver);
        c.setChunkNo(chunkNo);
        c.setContent(content);
        c.setEmbeddingDimension(vector.length);
        c.setEmbeddingVectorB64(AiVectorCodec.encodeFloat32Base64(vector));
        c.setEnabled(1);
        return c;
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> emptyProvider() {
        return mock(ObjectProvider.class);
    }

    private record FixedEmbeddingModel(float[] fixedVector, AtomicInteger calls) implements EmbeddingModel {

        @Override
        public Response<List<Embedding>> embedAll(List<dev.langchain4j.data.segment.TextSegment> segments) {
            calls.incrementAndGet();
            List<Embedding> list = segments.stream().map(s -> Embedding.from(fixedVector)).toList();
            return Response.from(list);
        }
    }
}
