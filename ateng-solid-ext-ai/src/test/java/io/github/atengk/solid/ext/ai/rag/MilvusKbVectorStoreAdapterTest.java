package io.github.atengk.solid.ext.ai.rag;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.EmbeddingSearchResult;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.milvus.langchain4j.MilvusEmbeddingStore;
import io.github.atengk.boot.milvus.langchain4j.MilvusEmbeddingStoreFactory;
import io.github.atengk.solid.ext.ai.enums.AiVectorStoreMode;
import io.github.atengk.solid.ext.ai.properties.SolidExtAiProperties;
import io.milvus.v2.common.IndexParam;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.util.Collection;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link MilvusKbVectorStoreAdapter} 动态多维分版本集合命名、{@code PartitionKey} 透传及精准隔离检索与删除单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class MilvusKbVectorStoreAdapterTest {

    @AfterEach
    void cleanupTenantContext() {
        TenantContextHolder.clear();
    }

    @Test
    @DisplayName("Milvus 模式按维度与索引版本动态建集并启用 tenant_id 原生分区键与过滤删除")
    @SuppressWarnings("unchecked")
    void shouldRouteMilvusCollectionsByDimensionVersionAndTenantFilter() {
        SolidExtAiProperties props = new SolidExtAiProperties();
        props.getVectorStore().setMode(AiVectorStoreMode.MILVUS);
        props.getVectorStore().setMilvusCollectionPrefix("ext_ai_kb_");
        props.getVectorStore().setMilvusEnableTenantPartitionKey(true);

        MilvusEmbeddingStoreFactory factory = mock(MilvusEmbeddingStoreFactory.class);
        MilvusEmbeddingStore store = mock(MilvusEmbeddingStore.class);
        ObjectProvider<MilvusEmbeddingStoreFactory> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(factory);
        when(factory.getOrCreate("ext_ai_kb_d1024_v2", 1024, IndexParam.MetricType.COSINE, IndexParam.IndexType.HNSW, true))
                .thenReturn(store);

        MilvusKbVectorStoreAdapter adapter = new MilvusKbVectorStoreAdapter(props, provider);
        assertThat(adapter.isMilvusActive()).isTrue();
        assertThat(adapter.collectionName(1024, 2)).isEqualTo("ext_ai_kb_d1024_v2");

        // 1. 写入向量验证 tenant_id / kb_id / index_version 元数据附着
        float[] vec = new float[1024];
        vec[0] = 1.0f;
        adapter.upsertChunks(200L, 50L, 2, 1024, List.of(
                new MilvusKbVectorStoreAdapter.ChunkVectorPayload(
                        9001L, 700L, "制度.pdf", 1, "核心条款正文", vec, Map.of("page_count", 2)
                )
        ));

        ArgumentCaptor<TextSegment> segCaptor = ArgumentCaptor.forClass(TextSegment.class);
        verify(store, times(1)).add(eq("9001"), any(Embedding.class), segCaptor.capture());
        Metadata savedMeta = segCaptor.getValue().metadata();
        assertThat(savedMeta.getLong("tenant_id")).isEqualTo(200L);
        assertThat(savedMeta.getLong("kb_id")).isEqualTo(50L);
        assertThat(savedMeta.getInteger("index_version")).isEqualTo(2);
        assertThat(savedMeta.getInteger("chunk_index")).isEqualTo(1);

        // 2. 检索验证过滤条件与返回值透传
        EmbeddingMatch<TextSegment> match = new EmbeddingMatch<>(0.92d, "9001", Embedding.from(vec), segCaptor.getValue());
        when(store.search(any(EmbeddingSearchRequest.class))).thenReturn(new EmbeddingSearchResult<>(List.of(match)));

        List<EmbeddingMatch<TextSegment>> hits = adapter.search(200L, 50L, 2, 1024, vec, 5);
        assertThat(hits).hasSize(1);
        ArgumentCaptor<EmbeddingSearchRequest> reqCaptor = ArgumentCaptor.forClass(EmbeddingSearchRequest.class);
        verify(store, times(1)).search(reqCaptor.capture());
        assertThat(reqCaptor.getValue().filter()).isNotNull();

        // 3. 删除验证按切片 ID 集合精确移除，避免整表误删同维度其他知识库
        adapter.removeChunks(200L, 2, 1024, List.of(9001L, 9002L));
        ArgumentCaptor<Collection<String>> removeCaptor = ArgumentCaptor.forClass(Collection.class);
        verify(store, times(1)).removeAll(removeCaptor.capture());
        assertThat(removeCaptor.getValue()).containsExactly("9001", "9002");
    }
}
