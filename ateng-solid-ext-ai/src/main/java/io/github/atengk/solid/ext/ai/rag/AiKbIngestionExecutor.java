package io.github.atengk.solid.ext.ai.rag;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import io.github.atengk.boot.ai.registry.EmbeddingModelRegistry;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.ai.audit.AiAuditService;
import io.github.atengk.solid.ext.ai.audit.AiAuditWriteCommand;
import io.github.atengk.solid.ext.ai.entity.ExtAiKb;
import io.github.atengk.solid.ext.ai.entity.ExtAiKbChunk;
import io.github.atengk.solid.ext.ai.entity.ExtAiKbDoc;
import io.github.atengk.solid.ext.ai.entity.ExtAiModel;
import io.github.atengk.solid.ext.ai.enums.AiAuditInvokeSource;
import io.github.atengk.solid.ext.ai.enums.AiAuditStatus;
import io.github.atengk.solid.ext.ai.enums.AiKbDocParseStatus;
import io.github.atengk.solid.ext.ai.enums.AiKbDocSourceType;
import io.github.atengk.solid.ext.ai.enums.AiKbFileFormat;
import io.github.atengk.solid.ext.ai.enums.AiKbRebuildStatus;
import io.github.atengk.solid.ext.ai.enums.AiKbRetrievalMode;
import io.github.atengk.solid.ext.ai.enums.AiKbSplitterType;
import io.github.atengk.solid.ext.ai.enums.AiModelType;
import io.github.atengk.solid.ext.ai.enums.ExtAiResultCode;
import io.github.atengk.solid.ext.ai.mapper.ExtAiKbChunkMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiKbDocMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiKbMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiModelMapper;
import io.github.atengk.solid.ext.ai.properties.SolidExtAiProperties;
import io.github.atengk.solid.ext.ai.provider.ExtAiModelProvider;
import io.github.atengk.solid.ext.ai.support.AiKbDocSecurityGuard;
import io.github.atengk.solid.ext.ai.support.ExtAiCacheCoordinator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.io.InputStream;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * 知识库文档受控有界异步摄取、单切片嵌入重算、双版本索引原子重建与回收执行器。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Slf4j
public class AiKbIngestionExecutor {

    private static final int EMBED_BATCH_SIZE = 32;

    private final ThreadPoolTaskExecutor ingestExecutor;
    private final ExtAiKbMapper kbMapper;
    private final ExtAiKbDocMapper docMapper;
    private final ExtAiKbChunkMapper chunkMapper;
    private final ExtAiModelMapper modelMapper;
    private final AiKbDocumentParserAndSplitter parserAndSplitter;
    private final AiKbDocSecurityGuard securityGuard;
    private final DbBoundedVectorIndexCache dbIndexCache;
    private final MilvusKbVectorStoreAdapter milvusAdapter;
    private final ExtAiCacheCoordinator cacheCoordinator;
    private final SolidExtAiProperties properties;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<StorageOperations> storageOperationsProvider;
    private final ObjectProvider<EmbeddingModelRegistry> embeddingRegistryProvider;
    private final ObjectProvider<AiAuditService> auditServiceProvider;
    private final String nodeId = "kb-node-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);

    /**
     * 向后兼容 14 参数构造方法。
     */
    public AiKbIngestionExecutor(
            ThreadPoolTaskExecutor ingestExecutor,
            ExtAiKbMapper kbMapper,
            ExtAiKbDocMapper docMapper,
            ExtAiKbChunkMapper chunkMapper,
            ExtAiModelMapper modelMapper,
            AiKbDocumentParserAndSplitter parserAndSplitter,
            AiKbDocSecurityGuard securityGuard,
            DbBoundedVectorIndexCache dbIndexCache,
            MilvusKbVectorStoreAdapter milvusAdapter,
            ExtAiCacheCoordinator cacheCoordinator,
            SolidExtAiProperties properties,
            ObjectMapper objectMapper,
            ObjectProvider<StorageOperations> storageOperationsProvider,
            ObjectProvider<EmbeddingModelRegistry> embeddingRegistryProvider
    ) {
        this(
                ingestExecutor,
                kbMapper,
                docMapper,
                chunkMapper,
                modelMapper,
                parserAndSplitter,
                securityGuard,
                dbIndexCache,
                milvusAdapter,
                cacheCoordinator,
                properties,
                objectMapper,
                storageOperationsProvider,
                embeddingRegistryProvider,
                null
        );
    }

    public AiKbIngestionExecutor(
            ThreadPoolTaskExecutor ingestExecutor,
            ExtAiKbMapper kbMapper,
            ExtAiKbDocMapper docMapper,
            ExtAiKbChunkMapper chunkMapper,
            ExtAiModelMapper modelMapper,
            AiKbDocumentParserAndSplitter parserAndSplitter,
            AiKbDocSecurityGuard securityGuard,
            DbBoundedVectorIndexCache dbIndexCache,
            MilvusKbVectorStoreAdapter milvusAdapter,
            ExtAiCacheCoordinator cacheCoordinator,
            SolidExtAiProperties properties,
            ObjectMapper objectMapper,
            ObjectProvider<StorageOperations> storageOperationsProvider,
            ObjectProvider<EmbeddingModelRegistry> embeddingRegistryProvider,
            ObjectProvider<AiAuditService> auditServiceProvider
    ) {
        this.ingestExecutor = ingestExecutor;
        this.kbMapper = kbMapper;
        this.docMapper = docMapper;
        this.chunkMapper = chunkMapper;
        this.modelMapper = modelMapper;
        this.parserAndSplitter = parserAndSplitter;
        this.securityGuard = securityGuard;
        this.dbIndexCache = dbIndexCache;
        this.milvusAdapter = milvusAdapter;
        this.cacheCoordinator = cacheCoordinator;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.storageOperationsProvider = storageOperationsProvider;
        this.embeddingRegistryProvider = embeddingRegistryProvider;
        this.auditServiceProvider = auditServiceProvider;
    }

    /**
     * 在写请求入库前校验有界摄取队列余量，防止上游突发流量堆积 OOM。
     */
    public void assertQueueAvailable() {
        if (ingestExecutor == null || ingestExecutor.getThreadPoolExecutor() == null) {
            return;
        }
        var pool = ingestExecutor.getThreadPoolExecutor();
        if (pool.getQueue().remainingCapacity() <= 0 && pool.getActiveCount() >= pool.getMaximumPoolSize()) {
            throw new BusinessException(ExtAiResultCode.AI_KB_DOC_INDEXING_CONFLICT, "知识库摄取任务队列已满，请稍后重试");
        }
    }

    /**
     * 在当前事务提交后（无活跃事务时立即）异步投递单文档解析、切片与向量摄取任务。
     *
     * @param tenantId 所属租户主键
     * @param kbId     知识库主键
     * @param docId    文档主键
     */
    public void submitDocumentIngestAfterCommit(Long tenantId, Long kbId, Long docId) {
        if (tenantId == null || kbId == null || docId == null) {
            return;
        }
        submitAfterCommit(() -> runDocIngest(tenantId, kbId, docId));
    }

    /**
     * 在当前事务提交后（无活跃事务时立即）投递知识库下一索引版本异步换模重建任务。
     *
     * @param tenantId        所属租户主键
     * @param kbId            知识库主键
     * @param oldVersion      原线上激活索引版本
     * @param targetVersion   新建目标索引版本
     * @param targetMode      目标检索模式
     * @param targetModelId   目标嵌入模型主键（BM25_ONLY 为空）
     * @param targetDimension 目标向量维度（BM25_ONLY 为 0）
     */
    public void submitKbRebuildAfterCommit(
            Long tenantId,
            Long kbId,
            int oldVersion,
            int targetVersion,
            AiKbRetrievalMode targetMode,
            Long targetModelId,
            int targetDimension,
            AiKbRetrievalMode oldMode,
            int oldDimension
    ) {
        if (tenantId == null || kbId == null) {
            return;
        }
        submitAfterCommit(() -> runKbRebuild(
                tenantId, kbId, oldVersion, targetVersion, targetMode, targetModelId, targetDimension, oldMode, oldDimension
        ));
    }

    /**
     * 在当前事务提交后（无活跃事务时立即）异步清理被删除知识库的切片、Milvus 向量、归档原文件与内存缓存。
     *
     * @param tenantId          所属租户主键
     * @param kbId              知识库主键
     * @param activeVersion     被删前激活版本号
     * @param rebuildingVersion 被删前重建版本号（可空）
     * @param dimension         原向量维度
     * @param objectKeys        归档源文件存储对象键列表
     */
    public void submitKbDeleteCleanupAfterCommit(
            Long tenantId,
            Long kbId,
            int activeVersion,
            Integer rebuildingVersion,
            int dimension,
            List<String> objectKeys
    ) {
        if (tenantId == null || kbId == null) {
            return;
        }
        submitAfterCommit(() -> runKbDeleteCleanup(tenantId, kbId, activeVersion, rebuildingVersion, dimension, objectKeys));
    }

    /**
     * 对单条切片正文同步计算一次向量（供单切片在线正文编辑实时更新使用）。
     *
     * @param tenantId          所属租户主键
     * @param embeddingModelId  嵌入模型主键
     * @param expectedDimension 知识库锁定的向量维度
     * @param content           切片正文
     * @return 单精度浮点向量
     */
    public float[] embedSingleText(Long tenantId, Long embeddingModelId, int expectedDimension, String content) {
        EmbeddingModel model = resolveActiveEmbeddingModel(tenantId, embeddingModelId);
        Response<Embedding> response = model.embed(content);
        Embedding embedding = response != null ? response.content() : null;
        if (embedding == null || embedding.vector() == null || embedding.vector().length == 0) {
            throw new BusinessException(ExtAiResultCode.AI_MODEL_UNAVAILABLE, "嵌入模型未返回有效向量");
        }
        if (expectedDimension > 0 && embedding.vector().length != expectedDimension) {
            throw new BusinessException(
                    ExtAiResultCode.AI_MODEL_UNAVAILABLE,
                    "嵌入模型维度（" + embedding.vector().length + "）与知识库锁定维度（" + expectedDimension + "）不一致"
            );
        }
        return embedding.vector();
    }

    /**
     * 刷新知识库冗余有效文档数及激活版本有效切片数。
     *
     * @param tenantId      所属租户主键
     * @param kbId          知识库主键
     * @param activeVersion 当前激活索引版本号
     */
    public void refreshKbCounts(Long tenantId, Long kbId, int activeVersion) {
        if (tenantId == null || kbId == null) {
            return;
        }
        Long docCountLong = TenantContextHolder.runWithTenant(tenantId, () -> docMapper.selectCount(
                Wrappers.<ExtAiKbDoc>lambdaQuery()
                        .eq(ExtAiKbDoc::getTenantId, tenantId)
                        .eq(ExtAiKbDoc::getKbId, kbId)
        ));
        int docCount = docCountLong != null ? docCountLong.intValue() : 0;
        int chunkCount = chunkMapper.countEnabledByKbAndVersion(tenantId, kbId, activeVersion);
        kbMapper.refreshCounts(kbId, tenantId, docCount, chunkCount, LocalDateTime.now());
    }

    void runDocIngest(Long tenantId, Long kbId, Long docId) {
        TenantContextHolder.runWithTenant(tenantId, () -> doRunDocIngest(tenantId, kbId, docId));
    }

    private void doRunDocIngest(Long tenantId, Long kbId, Long docId) {
        long startNs = System.nanoTime();
        LocalDateTime now = LocalDateTime.now();
        int leaseSeconds = getLeaseSeconds();
        int acquired = docMapper.tryAcquireIndexingLease(docId, tenantId, nodeId, now.plusSeconds(leaseSeconds), now);
        if (acquired <= 0) {
            return;
        }

        ExtAiKb kb = null;
        ExtAiKbDoc doc = null;
        int totalIngestTokens = 0;
        try {
            kb = kbMapper.selectById(kbId);
            doc = docMapper.selectById(docId);
            if (kb == null || doc == null) {
                return;
            }
            if (AiKbRebuildStatus.REBUILDING.name().equals(kb.getRebuildStatus())) {
                throw new BusinessException(ExtAiResultCode.AI_KB_NOT_FOUND_OR_REBUILDING, "知识库正在重建索引，请待重建完成后重试");
            }

            int activeVersion = kb.getActiveIndexVersion() != null ? kb.getActiveIndexVersion() : 1;
            AiKbDocumentParserAndSplitter.ParsedSplitResult parsed = parseAndSplitDoc(kb, doc);
            List<AiKbDocumentParserAndSplitter.SplitChunk> chunks = parsed.chunks();
            if (CollectionUtils.isEmpty(chunks)) {
                throw new BusinessException(ExtAiResultCode.AI_KB_DOC_FORMAT_INVALID, "未能从文档中提取有效文本切片");
            }

            // 预检 db 模式单库切片容量硬上限
            int existingKbCount = chunkMapper.countByKbAndVersion(tenantId, kbId, activeVersion);
            List<Long> oldDocChunkIds = chunkMapper.selectIdsByDocAndVersion(tenantId, docId, activeVersion);
            int projectedTotal = Math.max(0, existingKbCount - oldDocChunkIds.size()) + chunks.size();
            dbIndexCache.assertDbKbCapacity(projectedTotal);

            AiKbRetrievalMode mode = parseRetrievalMode(kb.getRetrievalMode());
            int expectedDim = kb.getEmbeddingDimension() != null ? kb.getEmbeddingDimension() : 0;
            List<float[]> vectors = Collections.emptyList();
            if (mode == AiKbRetrievalMode.HYBRID) {
                vectors = embedChunksInBatches(tenantId, kb.getEmbeddingModelId(), expectedDim, chunks);
            }

            // 幂等替换旧切片并持久化写入 ext_ai_kb_chunk
            chunkMapper.deleteByDocAndVersion(tenantId, docId, activeVersion);
            LocalDateTime writeTime = LocalDateTime.now();
            List<MilvusKbVectorStoreAdapter.ChunkVectorPayload> milvusPayloads = new ArrayList<>(chunks.size());

            for (int i = 0; i < chunks.size(); i++) {
                AiKbDocumentParserAndSplitter.SplitChunk item = chunks.get(i);
                float[] vec = mode == AiKbRetrievalMode.HYBRID ? vectors.get(i) : new float[0];
                int chunkTokens = AiVectorCodec.estimateTokens(item.content());
                totalIngestTokens += chunkTokens;
                ExtAiKbChunk entity = new ExtAiKbChunk();
                entity.setTenantId(tenantId);
                entity.setKbId(kbId);
                entity.setDocId(docId);
                entity.setIndexVersion(activeVersion);
                entity.setChunkNo(item.chunkNo());
                entity.setContent(item.content());
                entity.setTokenCount(chunkTokens);
                entity.setEmbeddingDimension(vec.length);
                entity.setEmbeddingVectorB64(vec.length > 0 ? AiVectorCodec.encodeFloat32Base64(vec) : null);
                entity.setMetadataJson(serializeMetadata(item.metadata()));
                entity.setEnabled(1);
                entity.setCreateTime(writeTime);
                entity.setUpdateTime(writeTime);
                chunkMapper.insert(entity);

                if (mode == AiKbRetrievalMode.HYBRID && vec.length > 0) {
                    milvusPayloads.add(new MilvusKbVectorStoreAdapter.ChunkVectorPayload(
                            entity.getId(),
                            docId,
                            doc.getDocName(),
                            item.chunkNo(),
                            item.content(),
                            vec,
                            item.metadata()
                    ));
                }
            }

            if (mode == AiKbRetrievalMode.HYBRID && milvusAdapter != null && milvusAdapter.isMilvusActive()) {
                if (!oldDocChunkIds.isEmpty() && expectedDim > 0) {
                    milvusAdapter.removeChunks(tenantId, activeVersion, expectedDim, oldDocChunkIds);
                }
                milvusAdapter.upsertChunks(tenantId, kbId, activeVersion, expectedDim, milvusPayloads);
            }

            markDocReady(tenantId, docId, activeVersion, chunks.size());
            refreshKbCounts(tenantId, kbId, activeVersion);
            cacheCoordinator.evictKbAfterCommit(tenantId, kbId);
            recordKbIngestAudit(tenantId, kb, doc, chunks.size(), totalIngestTokens, startNs, null);
        } catch (Exception ex) {
            log.warn("知识库文档异步摄取失败: tenantId={}, kbId={}, docId={}, error={}", tenantId, kbId, docId, ex.getMessage());
            String errorMsg = truncateErrorMessage(ex);
            markDocFailed(tenantId, docId, errorMsg);
            recordKbIngestAudit(tenantId, kb, doc, 0, totalIngestTokens, startNs, errorMsg);
        }
    }

    private void recordKbIngestAudit(
            Long tenantId,
            ExtAiKb kb,
            ExtAiKbDoc doc,
            int chunkCount,
            int estimatedTokens,
            long startNs,
            String errorMessage
    ) {
        AiAuditService auditService = auditServiceProvider != null ? auditServiceProvider.getIfAvailable() : null;
        if (auditService == null || tenantId == null) {
            return;
        }
        Long embModelId = kb != null ? kb.getEmbeddingModelId() : null;
        ExtAiModel embModel = embModelId != null && embModelId > 0L
                ? modelMapper.selectActiveByIdWithoutTenant(embModelId)
                : null;
        long durationMs = Math.max(1L, (System.nanoTime() - startNs) / 1_000_000L);
        String docLabel = doc != null ? doc.getDocName() : "";
        boolean ok = !StringUtils.hasText(errorMessage);
        auditService.recordAudit(AiAuditWriteCommand.builder()
                .tenantId(tenantId)
                .userId(kb != null && kb.getOwnerUserId() != null ? kb.getOwnerUserId() : 0L)
                .username(doc != null && StringUtils.hasText(doc.getCreateBy()) ? doc.getCreateBy() : "SYSTEM")
                .invokeSource(AiAuditInvokeSource.KB_INGEST)
                .modelId(embModel != null ? embModel.getId() : embModelId)
                .modelCode(embModel != null ? embModel.getModelCode() : null)
                .modelType(embModel != null ? embModel.getModelType() : AiModelType.EMBEDDING.name())
                .inputPricePerMillion(embModel != null ? embModel.getInputPricePerMillion() : null)
                .rawPrompt("KB_INGEST:" + (kb != null ? kb.getKbCode() : "") + "/" + docLabel)
                .rawResponse(ok ? ("chunks=" + chunkCount) : null)
                .promptTokens(estimatedTokens)
                .completionTokens(0)
                .totalTokens(estimatedTokens)
                .estimated(true)
                .durationMs(durationMs)
                .status(ok ? AiAuditStatus.SUCCESS : AiAuditStatus.ERROR)
                .errorMessage(errorMessage)
                .build());
    }

    void runKbRebuild(
            Long tenantId,
            Long kbId,
            int oldVersion,
            int targetVersion,
            AiKbRetrievalMode targetMode,
            Long targetModelId,
            int targetDimension,
            AiKbRetrievalMode oldMode,
            int oldDimension
    ) {
        TenantContextHolder.runWithTenant(tenantId, () -> doRunKbRebuild(
                tenantId, kbId, oldVersion, targetVersion, targetMode, targetModelId, targetDimension, oldMode, oldDimension
        ));
    }

    private void doRunKbRebuild(
            Long tenantId,
            Long kbId,
            int oldVersion,
            int targetVersion,
            AiKbRetrievalMode targetMode,
            Long targetModelId,
            int targetDimension,
            AiKbRetrievalMode oldMode,
            int oldDimension
    ) {
        try {
            ExtAiKb kb = kbMapper.selectById(kbId);
            if (kb == null) {
                return;
            }
            LambdaQueryWrapper<ExtAiKbDoc> query = Wrappers.<ExtAiKbDoc>lambdaQuery()
                    .eq(ExtAiKbDoc::getTenantId, tenantId)
                    .eq(ExtAiKbDoc::getKbId, kbId)
                    .orderByAsc(ExtAiKbDoc::getId);
            List<ExtAiKbDoc> docs = docMapper.selectList(query);
            if (docs == null) {
                docs = Collections.emptyList();
            }

            // 1. 解析全库全部未删除文档切片并汇总新版本容量预算
            List<DocPreparedChunks> preparedDocs = new ArrayList<>(docs.size());
            int totalNewChunks = 0;
            for (ExtAiKbDoc doc : docs) {
                AiKbDocumentParserAndSplitter.ParsedSplitResult parsed = parseAndSplitDoc(kb, doc);
                List<AiKbDocumentParserAndSplitter.SplitChunk> docChunks = parsed.chunks() != null
                        ? parsed.chunks()
                        : Collections.emptyList();
                totalNewChunks += docChunks.size();
                preparedDocs.add(new DocPreparedChunks(doc, docChunks));
            }
            dbIndexCache.assertDbKbCapacity(totalNewChunks);

            // 2. 如目标为 HYBRID，使用新嵌入模型批量向量化（期间旧版切片与缓存完全不受干扰）
            List<List<float[]>> allVectors = new ArrayList<>(preparedDocs.size());
            if (targetMode == AiKbRetrievalMode.HYBRID) {
                for (DocPreparedChunks prepared : preparedDocs) {
                    if (prepared.chunks().isEmpty()) {
                        allVectors.add(Collections.emptyList());
                    } else {
                        allVectors.add(embedChunksInBatches(tenantId, targetModelId, targetDimension, prepared.chunks()));
                    }
                }
            }

            // 3. 写入新版切片至 DB（index_version = targetVersion）及可选 Milvus 新版集合
            LocalDateTime writeTime = LocalDateTime.now();
            List<MilvusKbVectorStoreAdapter.ChunkVectorPayload> milvusBatch = new ArrayList<>(totalNewChunks);
            for (int d = 0; d < preparedDocs.size(); d++) {
                DocPreparedChunks prepared = preparedDocs.get(d);
                List<float[]> docVecs = targetMode == AiKbRetrievalMode.HYBRID ? allVectors.get(d) : Collections.emptyList();
                for (int i = 0; i < prepared.chunks().size(); i++) {
                    AiKbDocumentParserAndSplitter.SplitChunk item = prepared.chunks().get(i);
                    float[] vec = targetMode == AiKbRetrievalMode.HYBRID ? docVecs.get(i) : new float[0];
                    ExtAiKbChunk entity = new ExtAiKbChunk();
                    entity.setTenantId(tenantId);
                    entity.setKbId(kbId);
                    entity.setDocId(prepared.doc().getId());
                    entity.setIndexVersion(targetVersion);
                    entity.setChunkNo(item.chunkNo());
                    entity.setContent(item.content());
                    entity.setTokenCount(AiVectorCodec.estimateTokens(item.content()));
                    entity.setEmbeddingDimension(vec.length);
                    entity.setEmbeddingVectorB64(vec.length > 0 ? AiVectorCodec.encodeFloat32Base64(vec) : null);
                    entity.setMetadataJson(serializeMetadata(item.metadata()));
                    entity.setEnabled(1);
                    entity.setCreateTime(writeTime);
                    entity.setUpdateTime(writeTime);
                    chunkMapper.insert(entity);

                    if (targetMode == AiKbRetrievalMode.HYBRID && vec.length > 0) {
                        milvusBatch.add(new MilvusKbVectorStoreAdapter.ChunkVectorPayload(
                                entity.getId(),
                                prepared.doc().getId(),
                                prepared.doc().getDocName(),
                                item.chunkNo(),
                                item.content(),
                                vec,
                                item.metadata()
                        ));
                    }
                }
            }

            if (targetMode == AiKbRetrievalMode.HYBRID
                    && milvusAdapter != null
                    && milvusAdapter.isMilvusActive()
                    && !milvusBatch.isEmpty()) {
                milvusAdapter.upsertChunks(tenantId, kbId, targetVersion, targetDimension, milvusBatch);
            }

            // 4. 原子切换知识库激活版本、模型快照与状态，同步刷新全部文档新版本
            int updated = kbMapper.finishRebuildAtomically(
                    kbId,
                    tenantId,
                    targetVersion,
                    targetMode.name(),
                    targetModelId,
                    targetDimension,
                    preparedDocs.size(),
                    totalNewChunks,
                    LocalDateTime.now()
            );
            if (updated <= 0) {
                throw new IllegalStateException("原子切换知识库索引版本冲突或知识库已被删除");
            }
            for (DocPreparedChunks prepared : preparedDocs) {
                docMapper.update(null, Wrappers.<ExtAiKbDoc>lambdaUpdate()
                        .eq(ExtAiKbDoc::getId, prepared.doc().getId())
                        .eq(ExtAiKbDoc::getTenantId, tenantId)
                        .set(ExtAiKbDoc::getIndexVersion, targetVersion)
                        .set(ExtAiKbDoc::getChunkCount, prepared.chunks().size())
                        .set(ExtAiKbDoc::getParseStatus, AiKbDocParseStatus.READY.name())
                        .set(ExtAiKbDoc::getErrorMessage, null)
                        .set(ExtAiKbDoc::getLeaseOwner, null)
                        .set(ExtAiKbDoc::getLeaseExpireAt, null));
            }
            cacheCoordinator.evictKbAfterCommit(tenantId, kbId);

            // 5. 安全回收旧版本切片及 Milvus 旧向量
            if (oldVersion > 0 && oldVersion != targetVersion) {
                cleanupVersionChunksQuietly(tenantId, kbId, oldVersion, oldMode, oldDimension);
            }
        } catch (Exception ex) {
            log.warn("知识库索引异步重建失败，保留旧版本继续在线服务: tenantId={}, kbId={}, targetVersion={}, error={}",
                    tenantId, kbId, targetVersion, ex.getMessage());
            cleanupVersionChunksQuietly(tenantId, kbId, targetVersion, targetMode, targetDimension);
            kbMapper.markRebuildFailed(kbId, tenantId, targetVersion, LocalDateTime.now());
        }
    }

    private void runKbDeleteCleanup(
            Long tenantId,
            Long kbId,
            int activeVersion,
            Integer rebuildingVersion,
            int dimension,
            List<String> objectKeys
    ) {
        TenantContextHolder.runWithTenant(tenantId, () -> {
            if (milvusAdapter != null && milvusAdapter.isMilvusActive() && dimension > 0) {
                try {
                    List<Long> activeIds = chunkMapper.selectIdsByKbAndVersion(tenantId, kbId, activeVersion);
                    milvusAdapter.removeChunks(tenantId, activeVersion, dimension, activeIds);
                    if (rebuildingVersion != null && rebuildingVersion > 0) {
                        List<Long> rebuildIds = chunkMapper.selectIdsByKbAndVersion(tenantId, kbId, rebuildingVersion);
                        milvusAdapter.removeChunks(tenantId, rebuildingVersion, dimension, rebuildIds);
                    }
                } catch (Exception ex) {
                    log.warn("删除知识库清理 Milvus 向量失败: kbId={}, error={}", kbId, ex.getMessage());
                }
            }
            chunkMapper.deleteByKb(tenantId, kbId);
            StorageOperations storage = storageOperationsProvider != null ? storageOperationsProvider.getIfAvailable() : null;
            if (storage != null && !CollectionUtils.isEmpty(objectKeys)) {
                for (String key : objectKeys) {
                    if (!StringUtils.hasText(key)) {
                        continue;
                    }
                    try {
                        storage.delete(key);
                    } catch (Exception ex) {
                        log.warn("删除知识库清理归档文件失败: objectKey={}, error={}", key, ex.getMessage());
                    }
                }
            }
            cacheCoordinator.evictKbAfterCommit(tenantId, kbId);
        });
    }

    private void cleanupVersionChunksQuietly(
            Long tenantId,
            Long kbId,
            int version,
            AiKbRetrievalMode mode,
            int dimension
    ) {
        try {
            if (mode == AiKbRetrievalMode.HYBRID && milvusAdapter != null && milvusAdapter.isMilvusActive() && dimension > 0) {
                List<Long> ids = chunkMapper.selectIdsByKbAndVersion(tenantId, kbId, version);
                if (!CollectionUtils.isEmpty(ids)) {
                    milvusAdapter.removeChunks(tenantId, version, dimension, ids);
                }
            }
            chunkMapper.deleteByKbAndVersion(tenantId, kbId, version);
        } catch (Exception ex) {
            log.warn("回收知识库指定索引版本切片失败: kbId={}, version={}, error={}", kbId, version, ex.getMessage());
        }
    }

    private AiKbDocumentParserAndSplitter.ParsedSplitResult parseAndSplitDoc(ExtAiKb kb, ExtAiKbDoc doc) {
        AiKbSplitterType splitter = parseSplitterType(kb.getSplitterType());
        int chunkSize = resolvePositiveOrDefault(kb.getChunkSize(), getDefaultChunkSize());
        int chunkOverlap = resolveNonNegativeOrDefault(kb.getChunkOverlap(), getDefaultChunkOverlap());

        if (AiKbDocSourceType.MANUAL_TEXT.name().equals(doc.getSourceType())) {
            return parserAndSplitter.splitManualText(
                    doc.getManualContent(), doc.getDocName(), splitter, chunkSize, chunkOverlap
            );
        }
        AiKbFileFormat format = AiKbFileFormat.fromExtension(doc.getFileFormat());
        if (format == null) {
            throw new BusinessException(ExtAiResultCode.AI_KB_DOC_FORMAT_INVALID, "不支持的文档格式: " + doc.getFileFormat());
        }
        byte[] bytes = downloadDocBytes(doc.getObjectKey());
        return parserAndSplitter.parseAndSplit(bytes, doc.getDocName(), format, splitter, chunkSize, chunkOverlap);
    }

    private byte[] downloadDocBytes(String objectKey) {
        if (!StringUtils.hasText(objectKey)) {
            throw new BusinessException(ExtAiResultCode.AI_KB_DOC_FORMAT_INVALID, "文档存储对象键缺失");
        }
        StorageOperations storage = storageOperationsProvider != null ? storageOperationsProvider.getIfAvailable() : null;
        if (storage == null) {
            throw new IllegalStateException("对象存储服务未就绪");
        }
        long maxBytes = properties != null && properties.getUpload() != null
                ? properties.getUpload().getMaxFileBytes()
                : 20_971_520L;
        try (InputStream in = storage.download(objectKey)) {
            return securityGuard.readBoundedBytes(in, maxBytes);
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("下载知识库源文件失败: " + ex.getMessage(), ex);
        }
    }

    private List<float[]> embedChunksInBatches(
            Long tenantId,
            Long embeddingModelId,
            int expectedDimension,
            List<AiKbDocumentParserAndSplitter.SplitChunk> chunks
    ) {
        EmbeddingModel model = resolveActiveEmbeddingModel(tenantId, embeddingModelId);
        List<float[]> vectors = new ArrayList<>(chunks.size());
        for (int start = 0; start < chunks.size(); start += EMBED_BATCH_SIZE) {
            int end = Math.min(chunks.size(), start + EMBED_BATCH_SIZE);
            List<TextSegment> batch = new ArrayList<>(end - start);
            for (int i = start; i < end; i++) {
                batch.add(TextSegment.from(chunks.get(i).content()));
            }
            Response<List<Embedding>> response = model.embedAll(batch);
            List<Embedding> batchEmbeddings = response != null ? response.content() : null;
            if (batchEmbeddings == null || batchEmbeddings.size() != batch.size()) {
                throw new BusinessException(ExtAiResultCode.AI_MODEL_UNAVAILABLE, "批量向量化返回数量与请求切片数不一致");
            }
            for (Embedding emb : batchEmbeddings) {
                if (emb == null || emb.vector() == null || emb.vector().length == 0) {
                    throw new BusinessException(ExtAiResultCode.AI_MODEL_UNAVAILABLE, "嵌入模型返回了空向量");
                }
                if (expectedDimension > 0 && emb.vector().length != expectedDimension) {
                    throw new BusinessException(
                            ExtAiResultCode.AI_MODEL_UNAVAILABLE,
                            "嵌入模型输出维度（" + emb.vector().length + "）与知识库锁定维度（" + expectedDimension + "）不一致"
                    );
                }
                vectors.add(emb.vector());
            }
        }
        return vectors;
    }

    private EmbeddingModel resolveActiveEmbeddingModel(Long tenantId, Long embeddingModelId) {
        if (embeddingModelId == null || embeddingModelId <= 0L) {
            throw new BusinessException(ExtAiResultCode.AI_MODEL_UNAVAILABLE, "知识库未配置嵌入模型");
        }
        ExtAiModel model = modelMapper.selectActiveByIdWithoutTenant(embeddingModelId);
        if (model == null
                || !Integer.valueOf(0).equals(model.getStatus())
                || !AiModelType.EMBEDDING.name().equals(model.getModelType())
                || (!Objects.equals(model.getTenantId(), tenantId)
                && !(SolidConstants.PLATFORM_TENANT_ID.equals(model.getTenantId()) && Integer.valueOf(1).equals(model.getPlatformShared())))) {
            throw new BusinessException(ExtAiResultCode.AI_MODEL_UNAVAILABLE, "绑定的嵌入模型不存在、已停用或无权访问");
        }
        EmbeddingModelRegistry registry = embeddingRegistryProvider != null ? embeddingRegistryProvider.getIfAvailable() : null;
        if (registry == null) {
            throw new BusinessException(ExtAiResultCode.AI_MODEL_UNAVAILABLE, "向量嵌入注册表未就绪");
        }
        EmbeddingModel resolved = registry.getModel(ExtAiModelProvider.registryKey(embeddingModelId));
        if (resolved == null) {
            throw new BusinessException(ExtAiResultCode.AI_MODEL_UNAVAILABLE, "嵌入模型解析不可用");
        }
        return resolved;
    }

    private void markDocReady(Long tenantId, Long docId, int indexVersion, int chunkCount) {
        LambdaUpdateWrapper<ExtAiKbDoc> update = Wrappers.<ExtAiKbDoc>lambdaUpdate()
                .eq(ExtAiKbDoc::getId, docId)
                .eq(ExtAiKbDoc::getTenantId, tenantId)
                .eq(ExtAiKbDoc::getParseStatus, AiKbDocParseStatus.INDEXING.name())
                .eq(ExtAiKbDoc::getLeaseOwner, nodeId)
                .set(ExtAiKbDoc::getParseStatus, AiKbDocParseStatus.READY.name())
                .set(ExtAiKbDoc::getIndexVersion, indexVersion)
                .set(ExtAiKbDoc::getChunkCount, chunkCount)
                .set(ExtAiKbDoc::getErrorMessage, null)
                .set(ExtAiKbDoc::getLeaseOwner, null)
                .set(ExtAiKbDoc::getLeaseExpireAt, null);
        docMapper.update(null, update);
    }

    private void markDocFailed(Long tenantId, Long docId, String errorMessage) {
        LambdaUpdateWrapper<ExtAiKbDoc> update = Wrappers.<ExtAiKbDoc>lambdaUpdate()
                .eq(ExtAiKbDoc::getId, docId)
                .eq(ExtAiKbDoc::getTenantId, tenantId)
                .set(ExtAiKbDoc::getParseStatus, AiKbDocParseStatus.FAILED.name())
                .set(ExtAiKbDoc::getErrorMessage, errorMessage)
                .set(ExtAiKbDoc::getLeaseOwner, null)
                .set(ExtAiKbDoc::getLeaseExpireAt, null);
        docMapper.update(null, update);
    }

    private void submitAfterCommit(Runnable runnable) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    dispatch(runnable);
                }
            });
            return;
        }
        dispatch(runnable);
    }

    private void dispatch(Runnable runnable) {
        if (ingestExecutor != null) {
            ingestExecutor.execute(runnable);
        } else {
            runnable.run();
        }
    }

    private String serializeMetadata(Map<String, Object> metadata) {
        if (objectMapper == null || CollectionUtils.isEmpty(metadata)) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(new LinkedHashMap<>(metadata));
        } catch (Exception ex) {
            return null;
        }
    }

    private int getLeaseSeconds() {
        return properties != null && properties.getIngest() != null && properties.getIngest().getLeaseSeconds() > 0
                ? properties.getIngest().getLeaseSeconds()
                : 300;
    }

    private int getDefaultChunkSize() {
        return properties != null && properties.getIngest() != null && properties.getIngest().getDefaultChunkSize() > 0
                ? properties.getIngest().getDefaultChunkSize()
                : 500;
    }

    private int getDefaultChunkOverlap() {
        return properties != null && properties.getIngest() != null && properties.getIngest().getDefaultChunkOverlap() >= 0
                ? properties.getIngest().getDefaultChunkOverlap()
                : 80;
    }

    private static AiKbRetrievalMode parseRetrievalMode(String raw) {
        return AiKbRetrievalMode.BM25_ONLY.name().equalsIgnoreCase(raw)
                ? AiKbRetrievalMode.BM25_ONLY
                : AiKbRetrievalMode.HYBRID;
    }

    private static AiKbSplitterType parseSplitterType(String raw) {
        return AiKbSplitterType.MARKDOWN_HEADER.name().equalsIgnoreCase(raw)
                ? AiKbSplitterType.MARKDOWN_HEADER
                : AiKbSplitterType.RECURSIVE;
    }

    private static int resolvePositiveOrDefault(Integer val, int fallback) {
        return val != null && val > 0 ? val : fallback;
    }

    private static int resolveNonNegativeOrDefault(Integer val, int fallback) {
        return val != null && val >= 0 ? val : fallback;
    }

    private static String truncateErrorMessage(Throwable ex) {
        String msg = ex != null ? ex.getMessage() : null;
        if (!StringUtils.hasText(msg) && ex != null) {
            msg = ex.getClass().getSimpleName();
        }
        if (!StringUtils.hasText(msg)) {
            return "文档解析或向量摄取失败";
        }
        String trimmed = msg.trim();
        return trimmed.length() > 480 ? trimmed.substring(0, 480) + "..." : trimmed;
    }

    private record DocPreparedChunks(
            ExtAiKbDoc doc,
            List<AiKbDocumentParserAndSplitter.SplitChunk> chunks
    ) {
    }
}
