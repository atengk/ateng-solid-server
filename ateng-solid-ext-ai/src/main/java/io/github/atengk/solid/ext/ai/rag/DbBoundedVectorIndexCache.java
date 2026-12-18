package io.github.atengk.solid.ext.ai.rag;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.segment.TextSegment;
import io.github.atengk.boot.ai.rag.fusion.Bm25KeywordRetriever;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.ai.entity.ExtAiKbChunk;
import io.github.atengk.solid.ext.ai.entity.ExtAiKbDoc;
import io.github.atengk.solid.ext.ai.enums.ExtAiResultCode;
import io.github.atengk.solid.ext.ai.mapper.ExtAiKbChunkMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiKbDocMapper;
import io.github.atengk.solid.ext.ai.properties.SolidExtAiProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;

/**
 * {@code db} 模式有界内存向量与 BM25 分片索引缓存。
 * <p>
 * 按 {@code (tenantId, kbId, indexVersion)} 懒加载持久化的 {@code ext_ai_kb_chunk} 正文与小端 {@code float32[]} 向量，
 * 并施加单库切片上限（默认 {@code 20,000}）、单节点全局切片预算 LRU 驱逐（默认 {@code 100,000}）及空闲 TTL（默认 {@code 600s}）三重防 OOM 守卫。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Slf4j
@RequiredArgsConstructor
public class DbBoundedVectorIndexCache {

    private static final int BM25_DEFAULT_TOP_K = 200;
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final ExtAiKbChunkMapper chunkMapper;
    private final ExtAiKbDocMapper docMapper;
    private final SolidExtAiProperties properties;
    private final ObjectMapper objectMapper;

    private final ReentrantLock lock = new ReentrantLock();
    private final Map<KbCacheKey, KbIndexShard> lruCache = new LinkedHashMap<>(64, 0.75f, true);
    private int globalChunkCount = 0;

    /**
     * 在写切片或触发重建前预检 {@code db} 模式下单个知识库允许的最大切片上限（默认 20,000）。
     *
     * @param projectedChunkCount 预计落库后该知识库激活版本总切片数
     */
    public void assertDbKbCapacity(int projectedChunkCount) {
        if (!isDbMode()) {
            return;
        }
        int maxPerKb = getMaxChunksPerKb();
        int maxTotal = getMaxTotalChunks();
        if (projectedChunkCount > maxPerKb || projectedChunkCount > maxTotal) {
            throw new BusinessException(
                    ExtAiResultCode.AI_KB_CAPACITY_EXCEEDED,
                    "知识库预计切片数（" + projectedChunkCount + "）超出 db 模式容量上限（单库上限 "
                            + maxPerKb + " / 节点上限 " + maxTotal + "），请精简文档或切换 Milvus 模式"
            );
        }
    }

    /**
     * 获取或从持久库懒加载指定知识库激活版本的有界内存索引分片（缓存被清理或节点重启后自动恢复）。
     *
     * @param tenantId     所属租户主键
     * @param kbId         知识库主键
     * @param indexVersion 目标索引版本号
     * @return 索引分片快照
     */
    public KbIndexShard getOrLoadShard(Long tenantId, Long kbId, int indexVersion) {
        if (tenantId == null || kbId == null || indexVersion <= 0) {
            return emptyShard(0L, 0L, Math.max(1, indexVersion));
        }
        KbCacheKey key = new KbCacheKey(tenantId, kbId, indexVersion);
        long now = System.currentTimeMillis();
        long ttlMillis = getCacheTtlMillis();

        lock.lock();
        try {
            KbIndexShard existing = lruCache.get(key);
            if (existing != null) {
                if (now - existing.lastAccessMillis() <= ttlMillis) {
                    KbIndexShard refreshed = existing.touch(now);
                    lruCache.put(key, refreshed);
                    return refreshed;
                }
                removeEntryLocked(key);
            }
        } finally {
            lock.unlock();
        }

        // 在锁外加载 DB 避免阻塞其他租户或知识库检索请求
        KbIndexShard loaded = loadShardFromDb(tenantId, kbId, indexVersion, now);
        if (loaded.chunkCount() > getMaxChunksPerKb() || loaded.chunkCount() > getMaxTotalChunks()) {
            throw new BusinessException(
                    ExtAiResultCode.AI_KB_CAPACITY_EXCEEDED,
                    "知识库当前有效切片数（" + loaded.chunkCount() + "）超出 db 模式单库/节点预算上限，请切换 Milvus 向量库"
            );
        }

        lock.lock();
        try {
            KbIndexShard doubleChecked = lruCache.get(key);
            if (doubleChecked != null && System.currentTimeMillis() - doubleChecked.lastAccessMillis() <= ttlMillis) {
                return doubleChecked;
            }
            if (doubleChecked != null) {
                removeEntryLocked(key);
            }
            putAndEvictOverflowLocked(key, loaded);
            return loaded;
        } finally {
            lock.unlock();
        }
    }

    /**
     * 驱逐指定知识库下全部分索引版本在内存缓存的分片（当切片增删改、文档删除或原子切版后调用）。
     *
     * @param tenantId 所属租户主键
     * @param kbId     知识库主键
     */
    public void evictKb(Long tenantId, Long kbId) {
        if (tenantId == null || kbId == null) {
            return;
        }
        lock.lock();
        try {
            Iterator<Map.Entry<KbCacheKey, KbIndexShard>> it = lruCache.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<KbCacheKey, KbIndexShard> entry = it.next();
                if (entry.getKey().tenantId() == tenantId && entry.getKey().kbId() == kbId) {
                    globalChunkCount = Math.max(0, globalChunkCount - entry.getValue().chunkCount());
                    it.remove();
                }
            }
        } finally {
            lock.unlock();
        }
    }

    /**
     * 清空当前节点全部内存向量分片缓存（用于运维清理或模拟进程重启后懒加载验证）。
     */
    public void evictAll() {
        lock.lock();
        try {
            lruCache.clear();
            globalChunkCount = 0;
        } finally {
            lock.unlock();
        }
    }

    /**
     * 查询当前节点缓存在内存中的总切片数量（用于观测与测试校验有界 LRU 预算）。
     *
     * @return 全局内存缓存切片总数
     */
    public int getGlobalCachedChunkCount() {
        lock.lock();
        try {
            return globalChunkCount;
        } finally {
            lock.unlock();
        }
    }

    /**
     * 查询指定知识库当前驻留内存缓存的分片数（为 0 表示未驻留或已被驱逐）。
     *
     * @param tenantId 所属租户主键
     * @param kbId     知识库主键
     * @return 驻留缓存中的切片数
     */
    public int getCachedChunkCount(Long tenantId, Long kbId) {
        if (tenantId == null || kbId == null) {
            return 0;
        }
        lock.lock();
        try {
            int total = 0;
            for (Map.Entry<KbCacheKey, KbIndexShard> entry : lruCache.entrySet()) {
                if (entry.getKey().tenantId() == tenantId && entry.getKey().kbId() == kbId) {
                    total += entry.getValue().chunkCount();
                }
            }
            return total;
        } finally {
            lock.unlock();
        }
    }

    private void putAndEvictOverflowLocked(KbCacheKey key, KbIndexShard shard) {
        int budget = getMaxTotalChunks();
        lruCache.put(key, shard);
        globalChunkCount += shard.chunkCount();
        if (globalChunkCount <= budget) {
            return;
        }
        Iterator<Map.Entry<KbCacheKey, KbIndexShard>> it = lruCache.entrySet().iterator();
        while (globalChunkCount > budget && it.hasNext()) {
            Map.Entry<KbCacheKey, KbIndexShard> eldest = it.next();
            if (eldest.getKey().equals(key) && lruCache.size() == 1) {
                break;
            }
            globalChunkCount = Math.max(0, globalChunkCount - eldest.getValue().chunkCount());
            it.remove();
            log.debug("触发 db 模式全局向量缓存 LRU 淘汰: evictedKey={}, remainingChunks={}", eldest.getKey(), globalChunkCount);
        }
    }

    private void removeEntryLocked(KbCacheKey key) {
        KbIndexShard removed = lruCache.remove(key);
        if (removed != null) {
            globalChunkCount = Math.max(0, globalChunkCount - removed.chunkCount());
        }
    }

    private KbIndexShard loadShardFromDb(Long tenantId, Long kbId, int indexVersion, long loadedAtMillis) {
        List<ExtAiKbChunk> rows = chunkMapper.selectEnabledByKbAndVersion(tenantId, kbId, indexVersion);
        if (CollectionUtils.isEmpty(rows)) {
            return new KbIndexShard(tenantId, kbId, indexVersion, Collections.emptyList(), new Bm25KeywordRetriever(BM25_DEFAULT_TOP_K), loadedAtMillis);
        }
        int maxPerKb = getMaxChunksPerKb();
        int maxTotal = getMaxTotalChunks();
        if (isDbMode() && (rows.size() > maxPerKb || rows.size() > maxTotal)) {
            throw new BusinessException(
                    ExtAiResultCode.AI_KB_CAPACITY_EXCEEDED,
                    "知识库有效切片数（" + rows.size() + "）已超出 db 模式预算上限，请精简文档或启用 Milvus 模式"
            );
        }

        // 批量加载所属文档名称映射（零 N+1 查询）
        Set<Long> docIds = new LinkedHashSet<>();
        for (ExtAiKbChunk row : rows) {
            if (row.getDocId() != null) {
                docIds.add(row.getDocId());
            }
        }
        Map<Long, String> docNameMap = loadDocNames(tenantId, docIds);

        List<CachedChunkEntry> entries = new ArrayList<>(rows.size());
        List<TextSegment> segments = new ArrayList<>(rows.size());
        for (ExtAiKbChunk row : rows) {
            String docName = docNameMap.getOrDefault(row.getDocId(), "未命名文档");
            float[] vector = decodeVectorSafely(row);
            Map<String, Object> metadataMap = parseMetadata(row.getMetadataJson());
            metadataMap.put("id", String.valueOf(row.getId()));
            // DynamicFilterContextHolder 与 Bm25KeywordRetriever 均按 String 匹配 tenant_id
            metadataMap.put("tenant_id", String.valueOf(tenantId));
            metadataMap.put("kb_id", kbId);
            metadataMap.put("doc_id", row.getDocId());
            metadataMap.put("doc_name", docName);
            metadataMap.put("index_version", indexVersion);
            metadataMap.put("chunk_id", row.getId());
            metadataMap.put("chunk_no", row.getChunkNo());
            metadataMap.put("chunk_index", row.getChunkNo());

            TextSegment segment = TextSegment.from(row.getContent(), Metadata.from(metadataMap));
            segments.add(segment);
            entries.add(new CachedChunkEntry(
                    row.getId(),
                    row.getDocId(),
                    docName,
                    row.getChunkNo(),
                    row.getContent(),
                    vector,
                    row.getEmbeddingDimension() != null ? row.getEmbeddingDimension() : vector.length,
                    Collections.unmodifiableMap(metadataMap),
                    segment
            ));
        }

        Bm25KeywordRetriever bm25 = new Bm25KeywordRetriever(BM25_DEFAULT_TOP_K);
        bm25.loadAll(segments);
        return new KbIndexShard(tenantId, kbId, indexVersion, Collections.unmodifiableList(entries), bm25, loadedAtMillis);
    }

    private Map<Long, String> loadDocNames(Long tenantId, Set<Long> docIds) {
        if (CollectionUtils.isEmpty(docIds)) {
            return Collections.emptyMap();
        }
        LambdaQueryWrapper<ExtAiKbDoc> query = Wrappers.<ExtAiKbDoc>lambdaQuery()
                .select(ExtAiKbDoc::getId, ExtAiKbDoc::getDocName)
                .eq(ExtAiKbDoc::getTenantId, tenantId)
                .in(ExtAiKbDoc::getId, docIds);
        List<ExtAiKbDoc> docs = TenantContextHolder.runWithTenant(tenantId, () -> docMapper.selectList(query));
        if (CollectionUtils.isEmpty(docs)) {
            return Collections.emptyMap();
        }
        Map<Long, String> map = new HashMap<>(docs.size());
        for (ExtAiKbDoc doc : docs) {
            if (doc.getId() != null && StringUtils.hasText(doc.getDocName())) {
                map.put(doc.getId(), doc.getDocName());
            }
        }
        return map;
    }

    private float[] decodeVectorSafely(ExtAiKbChunk row) {
        if (!StringUtils.hasText(row.getEmbeddingVectorB64())) {
            return new float[0];
        }
        try {
            return AiVectorCodec.decodeFloat32Base64(row.getEmbeddingVectorB64());
        } catch (IllegalArgumentException ex) {
            log.warn("解码知识切片持久向量载荷失败，降级为空向量: chunkId={}, error={}", row.getId(), ex.getMessage());
            return new float[0];
        }
    }

    private Map<String, Object> parseMetadata(String rawJson) {
        if (objectMapper == null || !StringUtils.hasText(rawJson)) {
            return new LinkedHashMap<>();
        }
        try {
            Map<String, Object> map = objectMapper.readValue(rawJson, MAP_TYPE);
            return map != null ? new LinkedHashMap<>(map) : new LinkedHashMap<>();
        } catch (Exception ex) {
            return new LinkedHashMap<>();
        }
    }

    private boolean isDbMode() {
        return properties == null
                || properties.getVectorStore() == null
                || properties.getVectorStore().getMode() == null
                || properties.getVectorStore().getMode() == io.github.atengk.solid.ext.ai.enums.AiVectorStoreMode.DB;
    }

    private int getMaxChunksPerKb() {
        int configured = properties != null && properties.getVectorStore() != null
                ? properties.getVectorStore().getDbMaxChunksPerKb()
                : 20_000;
        return configured > 0 ? configured : 20_000;
    }

    private int getMaxTotalChunks() {
        int configured = properties != null && properties.getVectorStore() != null
                ? properties.getVectorStore().getDbMaxTotalChunks()
                : 100_000;
        return configured > 0 ? configured : 100_000;
    }

    private long getCacheTtlMillis() {
        int seconds = properties != null && properties.getVectorStore() != null
                ? properties.getVectorStore().getDbCacheTtlSeconds()
                : 600;
        return Math.max(10L, seconds) * 1000L;
    }

    private static KbIndexShard emptyShard(long tenantId, long kbId, int indexVersion) {
        return new KbIndexShard(
                tenantId,
                kbId,
                indexVersion,
                Collections.emptyList(),
                new Bm25KeywordRetriever(BM25_DEFAULT_TOP_K),
                System.currentTimeMillis()
        );
    }

    /**
     * 知识库分片缓存键。
     *
     * @param tenantId     租户主键
     * @param kbId         知识库主键
     * @param indexVersion 索引版本号
     */
    public record KbCacheKey(long tenantId, long kbId, int indexVersion) {
    }

    /**
     * 缓存中的单个知识切片载体。
     *
     * @param chunkId     切片主键
     * @param docId       所属文档主键
     * @param docName     所属文档标题
     * @param chunkNo     文档内切片序号
     * @param content     切片正文
     * @param vector      小端 {@code float32[]} 内存向量（BM25_ONLY 模式为空数组）
     * @param dimension   向量维度
     * @param metadata    只读元数据映射
     * @param textSegment 预构造的 LangChain4j {@link TextSegment}
     */
    public record CachedChunkEntry(
            long chunkId,
            long docId,
            String docName,
            int chunkNo,
            String content,
            float[] vector,
            int dimension,
            Map<String, Object> metadata,
            TextSegment textSegment
    ) {
    }

    /**
     * 单个知识库单个索引版本在进程内的检索索引分片快照。
     *
     * @param tenantId         租户主键
     * @param kbId             知识库主键
     * @param indexVersion     索引版本号
     * @param entries          全部启用切片不可变列表
     * @param bm25Retriever    切片正文 BM25 检索器
     * @param lastAccessMillis 最近访问时刻（毫秒）
     */
    public record KbIndexShard(
            long tenantId,
            long kbId,
            int indexVersion,
            List<CachedChunkEntry> entries,
            Bm25KeywordRetriever bm25Retriever,
            long lastAccessMillis
    ) {

        /**
         * 返回本分片包含的有效切片数量。
         *
         * @return 切片数
         */
        public int chunkCount() {
            return entries != null ? entries.size() : 0;
        }

        private KbIndexShard touch(long nowMillis) {
            return new KbIndexShard(tenantId, kbId, indexVersion, entries, bm25Retriever, nowMillis);
        }
    }
}
