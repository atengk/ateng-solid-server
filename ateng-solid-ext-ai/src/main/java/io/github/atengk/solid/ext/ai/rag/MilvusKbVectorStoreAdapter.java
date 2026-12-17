package io.github.atengk.solid.ext.ai.rag;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.EmbeddingSearchResult;
import dev.langchain4j.store.embedding.filter.Filter;
import dev.langchain4j.store.embedding.filter.MetadataFilterBuilder;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.milvus.langchain4j.MilvusEmbeddingStore;
import io.github.atengk.boot.milvus.langchain4j.MilvusEmbeddingStoreFactory;
import io.github.atengk.solid.ext.ai.enums.AiVectorStoreMode;
import io.github.atengk.solid.ext.ai.properties.SolidExtAiProperties;
import io.milvus.v2.common.IndexParam;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code milvus} 模式动态多维集合向量存储适配器（基于 {@code MilvusEmbeddingStoreFactory} 按维度与索引版本隔离集合，默认启用原生 {@code tenant_id} 分区键）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Slf4j
@RequiredArgsConstructor
public class MilvusKbVectorStoreAdapter {

    private final SolidExtAiProperties properties;
    private final ObjectProvider<MilvusEmbeddingStoreFactory> milvusStoreFactoryProvider;

    /**
     * 判断当前是否处于 {@code milvus} 向量库模式且工厂 Bean 可用。
     *
     * @return 若启用 Milvus 且工厂可用返回 {@code true}
     */
    public boolean isMilvusActive() {
        return properties != null
                && properties.getVectorStore() != null
                && properties.getVectorStore().getMode() == AiVectorStoreMode.MILVUS
                && milvusStoreFactoryProvider != null
                && milvusStoreFactoryProvider.getIfAvailable() != null;
    }

    /**
     * 计算按向量维度与索引版本隔离的 Milvus 集合名：{@code {prefix}d{dimension}_v{indexVersion}}。
     *
     * @param dimension    向量维度
     * @param indexVersion 索引版本号
     * @return Milvus 集合名称
     */
    public String collectionName(int dimension, int indexVersion) {
        String prefix = properties != null && properties.getVectorStore() != null
                && StringUtils.hasText(properties.getVectorStore().getMilvusCollectionPrefix())
                ? properties.getVectorStore().getMilvusCollectionPrefix().trim()
                : "ext_ai_kb_";
        return prefix + "d" + dimension + "_v" + Math.max(1, indexVersion);
    }

    /**
     * 获取或自动创建对应维度与索引版本的 {@link MilvusEmbeddingStore}（开启原生静态 {@code PartitionKey}）。
     *
     * @param dimension    向量维度
     * @param indexVersion 索引版本号
     * @return {@link MilvusEmbeddingStore} 实例；未启用 Milvus 返回 {@code null}
     */
    public MilvusEmbeddingStore resolveStore(int dimension, int indexVersion) {
        if (!isMilvusActive() || dimension <= 0) {
            return null;
        }
        MilvusEmbeddingStoreFactory factory = milvusStoreFactoryProvider.getIfAvailable();
        if (factory == null) {
            return null;
        }
        boolean enablePartitionKey = properties.getVectorStore().isMilvusEnableTenantPartitionKey();
        return factory.getOrCreate(
                collectionName(dimension, indexVersion),
                dimension,
                IndexParam.MetricType.COSINE,
                IndexParam.IndexType.HNSW,
                enablePartitionKey
        );
    }

    /**
     * 在显式租户上下文中将指定知识库切片向量批量写入对应维度版本的 Milvus 集合。
     *
     * @param tenantId     所属租户主键
     * @param kbId         知识库主键
     * @param indexVersion 索引版本号
     * @param dimension    向量维度
     * @param payloads     待写入向量切片列表
     */
    public void upsertChunks(
            Long tenantId,
            Long kbId,
            int indexVersion,
            int dimension,
            List<ChunkVectorPayload> payloads
    ) {
        if (!isMilvusActive() || tenantId == null || kbId == null || dimension <= 0 || CollectionUtils.isEmpty(payloads)) {
            return;
        }
        MilvusEmbeddingStore store = resolveStore(dimension, indexVersion);
        if (store == null) {
            return;
        }
        TenantContextHolder.runWithTenant(tenantId, () -> {
            for (ChunkVectorPayload item : payloads) {
                if (item == null || item.vector() == null || item.vector().length != dimension) {
                    continue;
                }
                Map<String, Object> metadataMap = new LinkedHashMap<>();
                if (item.metadata() != null) {
                    metadataMap.putAll(item.metadata());
                }
                metadataMap.put("id", String.valueOf(item.chunkId()));
                metadataMap.put("tenant_id", tenantId);
                metadataMap.put("kb_id", kbId);
                metadataMap.put("doc_id", item.docId());
                metadataMap.put("doc_name", item.docName());
                metadataMap.put("index_version", indexVersion);
                metadataMap.put("chunk_id", item.chunkId());
                metadataMap.put("chunk_no", item.chunkNo());
                metadataMap.put("chunk_index", item.chunkNo());
                store.add(
                        String.valueOf(item.chunkId()),
                        Embedding.from(item.vector()),
                        TextSegment.from(item.content(), Metadata.from(metadataMap))
                );
            }
        });
    }

    /**
     * 按切片主键集合从对应维度与版本的 Milvus 集合中精确删除向量记录（不破坏同维度其他知识库共享集合）。
     *
     * @param tenantId     所属租户主键
     * @param indexVersion 索引版本号
     * @param dimension    向量维度
     * @param chunkIds     待删除的切片主键集合
     */
    public void removeChunks(Long tenantId, int indexVersion, int dimension, Collection<Long> chunkIds) {
        if (!isMilvusActive() || tenantId == null || dimension <= 0 || CollectionUtils.isEmpty(chunkIds)) {
            return;
        }
        MilvusEmbeddingStore store = resolveStore(dimension, indexVersion);
        if (store == null) {
            return;
        }
        List<String> idStrings = new ArrayList<>(chunkIds.size());
        for (Long id : chunkIds) {
            if (id != null && id > 0L) {
                idStrings.add(String.valueOf(id));
            }
        }
        if (idStrings.isEmpty()) {
            return;
        }
        TenantContextHolder.runWithTenant(tenantId, () -> store.removeAll(idStrings));
    }

    /**
     * 在显式租户与元数据双重隔离过滤下检索单个知识库特定索引版本的相似切片向量。
     *
     * @param tenantId     所属租户主键
     * @param kbId         知识库主键
     * @param indexVersion 目标激活索引版本号
     * @param dimension    向量维度
     * @param queryVector  查询向量
     * @param maxResults   最大召回条数
     * @return 匹配结果列表
     */
    public List<EmbeddingMatch<TextSegment>> search(
            Long tenantId,
            Long kbId,
            int indexVersion,
            int dimension,
            float[] queryVector,
            int maxResults
    ) {
        if (!isMilvusActive() || tenantId == null || kbId == null || dimension <= 0
                || queryVector == null || queryVector.length != dimension || maxResults <= 0) {
            return Collections.emptyList();
        }
        MilvusEmbeddingStore store = resolveStore(dimension, indexVersion);
        if (store == null) {
            return Collections.emptyList();
        }
        Filter filter = MetadataFilterBuilder.metadataKey("kb_id").isEqualTo(kbId.longValue())
                .and(MetadataFilterBuilder.metadataKey("index_version").isEqualTo(indexVersion))
                .and(MetadataFilterBuilder.metadataKey("tenant_id").isEqualTo(tenantId.longValue()));
        EmbeddingSearchRequest request = EmbeddingSearchRequest.builder()
                .queryEmbedding(Embedding.from(queryVector))
                .maxResults(maxResults)
                .minScore(0.0d)
                .filter(filter)
                .build();
        EmbeddingSearchResult<TextSegment> result = TenantContextHolder.runWithTenant(
                tenantId,
                () -> store.search(request)
        );
        return result != null && !CollectionUtils.isEmpty(result.matches())
                ? result.matches()
                : Collections.emptyList();
    }

    /**
     * 写 Milvus 的切片向量与元数据载荷载体。
     *
     * @param chunkId  切片主键
     * @param docId    所属文档主键
     * @param docName  所属文档名
     * @param chunkNo  文档内切片序号
     * @param content  切片正文
     * @param vector   向量浮点数组
     * @param metadata 附加元数据映射
     */
    public record ChunkVectorPayload(
            long chunkId,
            long docId,
            String docName,
            int chunkNo,
            String content,
            float[] vector,
            Map<String, Object> metadata
    ) {
    }
}
