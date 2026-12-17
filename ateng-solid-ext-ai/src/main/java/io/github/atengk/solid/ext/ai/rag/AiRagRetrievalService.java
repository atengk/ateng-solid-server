package io.github.atengk.solid.ext.ai.rag;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.query.Query;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import io.github.atengk.boot.ai.rag.fusion.ReciprocalRankFuser;
import io.github.atengk.boot.ai.rag.rerank.OpenAiCompatibleReranker;
import io.github.atengk.boot.ai.rag.rerank.RerankProtocol;
import io.github.atengk.boot.ai.rag.rerank.RerankResult;
import io.github.atengk.boot.ai.registry.EmbeddingModelRegistry;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.ai.entity.ExtAiKb;
import io.github.atengk.solid.ext.ai.entity.ExtAiModel;
import io.github.atengk.solid.ext.ai.enums.AiKbRetrievalMode;
import io.github.atengk.solid.ext.ai.enums.AiModelType;
import io.github.atengk.solid.ext.ai.enums.ExtAiResultCode;
import io.github.atengk.solid.ext.ai.mapper.ExtAiKbMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiModelMapper;
import io.github.atengk.solid.ext.ai.provider.ExtAiModelProvider;
import io.github.atengk.solid.ext.ai.support.AiContextSupport;
import io.github.atengk.solid.ext.ai.support.AiEndpointSsrfGuard;
import io.github.atengk.solid.ext.ai.support.AiVisibilityEvaluator;
import lombok.Builder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * 双模 RAG 混合召回、异构多知识库按模型分组向量化与 RRF / Reranker 融合精排核心引擎。
 * <p>
 * 复用统一入口服务于单库命中测试、企业助手多库协同对话及 {@code SolidAiService} SPI 知识检索。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Slf4j
@RequiredArgsConstructor
public class AiRagRetrievalService {

    private static final int DEFAULT_TOP_K = 5;
    private static final double DEFAULT_MIN_SCORE = 0.0d;

    private final ExtAiKbMapper kbMapper;
    private final ExtAiModelMapper modelMapper;
    private final DbBoundedVectorIndexCache dbIndexCache;
    private final MilvusKbVectorStoreAdapter milvusAdapter;
    private final EmbeddingModelRegistry embeddingModelRegistry;
    private final AiVisibilityEvaluator visibilityEvaluator;
    private final AiEndpointSsrfGuard ssrfGuard;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<EmbeddingModelRegistry> embeddingRegistryProvider;

    /**
     * 构造简化版本（复用已装配的 {@link EmbeddingModelRegistry}）。
     */
    public AiRagRetrievalService(
            ExtAiKbMapper kbMapper,
            ExtAiModelMapper modelMapper,
            DbBoundedVectorIndexCache dbIndexCache,
            MilvusKbVectorStoreAdapter milvusAdapter,
            EmbeddingModelRegistry embeddingModelRegistry,
            AiVisibilityEvaluator visibilityEvaluator,
            AiEndpointSsrfGuard ssrfGuard,
            ObjectMapper objectMapper
    ) {
        this(
                kbMapper,
                modelMapper,
                dbIndexCache,
                milvusAdapter,
                embeddingModelRegistry,
                visibilityEvaluator,
                ssrfGuard,
                objectMapper,
                null
        );
    }

    /**
     * 对一组异构知识库执行权限交集裁剪、按嵌入模型分组向量化、BM25+向量混合召回、RRF 倒数融合及可选精排模型重排。
     *
     * @param command 检索指令
     * @return 结构化召回与精排结果
     */
    public AiRagRetrieveResult retrieve(AiRagRetrieveCommand command) {
        if (command == null || command.tenantId() == null || !StringUtils.hasText(command.query())
                || CollectionUtils.isEmpty(command.kbIds())) {
            return new AiRagRetrieveResult(Collections.emptyList(), Collections.emptyList(), false);
        }

        int topK = command.topK() > 0 ? Math.min(command.topK(), 50) : DEFAULT_TOP_K;
        double minScore = command.minScore() != null ? Math.max(0.0d, Math.min(1.0d, command.minScore())) : DEFAULT_MIN_SCORE;
        int effectiveRerankTopN = command.rerankTopN() != null && command.rerankTopN() > 0
                ? Math.min(command.rerankTopN(), topK)
                : topK;

        // 1. 查询并交集裁剪调用人当前有权访问的启用态知识库
        List<Long> targetKbIds = AiContextSupport.normalizePositiveIds(command.kbIds());
        if (targetKbIds.isEmpty()) {
            return new AiRagRetrieveResult(Collections.emptyList(), Collections.emptyList(), false);
        }
        List<ExtAiKb> candidateKbs = TenantContextHolder.runWithTenant(
                command.tenantId(),
                () -> kbMapper.selectBatchIds(targetKbIds)
        );
        if (CollectionUtils.isEmpty(candidateKbs)) {
            return new AiRagRetrieveResult(Collections.emptyList(), Collections.emptyList(), false);
        }

        List<ExtAiKb> visibleActiveKbs = filterVisibleActiveKbs(command, candidateKbs);
        if (visibleActiveKbs.isEmpty()) {
            return new AiRagRetrieveResult(Collections.emptyList(), Collections.emptyList(), false);
        }

        // 2. 预检是否启用合法 Rerank 模型，计算候选放宽额度
        ExtAiModel rerankModel = resolveVisibleRerankModel(command.tenantId(), command.rerankModelId());
        int perListCandidateLimit = rerankModel != null
                ? Math.max(Math.max(topK, effectiveRerankTopN) * 4, 24)
                : Math.max(topK * 3, 18);

        // 3. 按 (retrievalMode, embeddingModelId) 对异构知识库分组（同模型仅调用 1 次 embed）
        Map<EmbeddingGroupKey, List<ExtAiKb>> groupedKbs = new LinkedHashMap<>();
        for (ExtAiKb kb : visibleActiveKbs) {
            AiKbRetrievalMode mode = parseRetrievalMode(kb.getRetrievalMode());
            Long embModelId = mode == AiKbRetrievalMode.HYBRID ? kb.getEmbeddingModelId() : null;
            groupedKbs.computeIfAbsent(new EmbeddingGroupKey(mode, embModelId), ignored -> new ArrayList<>()).add(kb);
        }

        Map<Long, String> kbNameMap = new HashMap<>(visibleActiveKbs.size());
        Map<Long, Integer> kbVersionMap = new HashMap<>(visibleActiveKbs.size());
        for (ExtAiKb kb : visibleActiveKbs) {
            kbNameMap.put(kb.getId(), kb.getKbName());
            kbVersionMap.put(kb.getId(), kb.getActiveIndexVersion() != null ? kb.getActiveIndexVersion() : 1);
        }

        List<List<Content>> rankedLists = new ArrayList<>();
        Map<String, Double> vectorScoreByDocKey = new HashMap<>();
        Map<String, Double> bm25ScoreByDocKey = new HashMap<>();

        for (Map.Entry<EmbeddingGroupKey, List<ExtAiKb>> groupEntry : groupedKbs.entrySet()) {
            EmbeddingGroupKey group = groupEntry.getKey();
            float[] queryVector = null;
            if (group.mode() == AiKbRetrievalMode.HYBRID) {
                queryVector = embedQueryForGroup(command.tenantId(), group.embeddingModelId(), command.query().trim());
            }

            for (ExtAiKb kb : groupEntry.getValue()) {
                int version = kbVersionMap.get(kb.getId());
                DbBoundedVectorIndexCache.KbIndexShard shard = dbIndexCache.getOrLoadShard(
                        command.tenantId(), kb.getId(), version
                );
                if (shard.chunkCount() <= 0) {
                    continue;
                }

                // 3a. 向量相似度召回（HYBRID 模式：milvus 或 db 内存精确余弦）
                if (group.mode() == AiKbRetrievalMode.HYBRID && queryVector != null && queryVector.length > 0) {
                    int lockedDim = kb.getEmbeddingDimension() != null ? kb.getEmbeddingDimension() : 0;
                    if (lockedDim > 0 && queryVector.length != lockedDim) {
                        throw new BusinessException(
                                ExtAiResultCode.AI_MODEL_UNAVAILABLE,
                                "嵌入模型输出维度（" + queryVector.length + "）与知识库 [" + kb.getKbName()
                                        + "] 锁定维度（" + lockedDim + "）不匹配，请触发索引重建"
                        );
                    }
                    List<Content> vectorContents = searchVectorBranch(
                            command.tenantId(), kb.getId(), version, queryVector, shard, perListCandidateLimit, vectorScoreByDocKey
                    );
                    if (!vectorContents.isEmpty()) {
                        rankedLists.add(vectorContents);
                    }
                }

                // 3b. BM25 关键词召回（所有模式均启用）
                List<Content> bm25Contents = searchBm25Branch(shard, command.query().trim(), perListCandidateLimit, bm25ScoreByDocKey);
                if (!bm25Contents.isEmpty()) {
                    rankedLists.add(bm25Contents);
                }
            }
        }

        if (rankedLists.isEmpty()) {
            return new AiRagRetrieveResult(
                    Collections.emptyList(),
                    visibleActiveKbs.stream().map(ExtAiKb::getId).toList(),
                    rerankModel != null
            );
        }

        // 4. RRF 倒数排名融合（支持单库多路及跨维度异构多库统一合并去重）
        int fuseCandidateLimit = rerankModel != null ? perListCandidateLimit : Math.max(topK * 2, topK);
        List<ReciprocalRankFuser.ScoredContent> fused = ReciprocalRankFuser.fuseWithScores(
                rankedLists,
                null,
                fuseCandidateLimit,
                ReciprocalRankFuser.DEFAULT_RRF_K
        );
        if (CollectionUtils.isEmpty(fused)) {
            return new AiRagRetrieveResult(
                    Collections.emptyList(),
                    visibleActiveKbs.stream().map(ExtAiKb::getId).toList(),
                    rerankModel != null
            );
        }

        // 5. 若配置并启用 RERANK 模型，调用 OpenAI/DashScope 精排并截断；否则按 RRF 与相关度滤波截断
        List<AiRagHit> finalHits = rerankModel != null
                ? applyReranker(command.query().trim(), fused, rerankModel, effectiveRerankTopN, minScore, kbNameMap, vectorScoreByDocKey, bm25ScoreByDocKey)
                : finalizeWithoutRerank(fused, topK, minScore, kbNameMap, vectorScoreByDocKey, bm25ScoreByDocKey);

        return new AiRagRetrieveResult(
                finalHits,
                visibleActiveKbs.stream().map(ExtAiKb::getId).toList(),
                rerankModel != null
        );
    }

    private List<ExtAiKb> filterVisibleActiveKbs(AiRagRetrieveCommand command, List<ExtAiKb> candidateKbs) {
        AiVisibilityEvaluator.UserVisibilityContext userCtx = command.bypassVisibilityCheck()
                ? null
                : visibilityEvaluator.resolveUserScope(command.tenantId(), command.userId(), command.superAdmin());

        List<ExtAiKb> result = new ArrayList<>(candidateKbs.size());
        for (ExtAiKb kb : candidateKbs) {
            if (kb == null || !Integer.valueOf(0).equals(kb.getStatus())) {
                continue;
            }
            if (!Objects.equals(kb.getTenantId(), command.tenantId())) {
                continue;
            }
            if (userCtx != null) {
                List<Long> depts = AiContextSupport.parseIdListJson(objectMapper, kb.getVisibilityDeptIdsJson());
                List<Long> roles = AiContextSupport.parseIdListJson(objectMapper, kb.getVisibilityRoleIdsJson());
                if (!visibilityEvaluator.isVisible(
                        userCtx, kb.getTenantId(), kb.getVisibilityScope(), depts, roles, kb.getOwnerUserId())) {
                    continue;
                }
            }
            result.add(kb);
        }
        return result;
    }

    private float[] embedQueryForGroup(Long tenantId, Long embeddingModelId, String queryText) {
        if (embeddingModelId == null || embeddingModelId <= 0L) {
            throw new BusinessException(ExtAiResultCode.AI_MODEL_UNAVAILABLE, "HYBRID 知识库未绑定有效嵌入模型");
        }
        ExtAiModel model = modelMapper.selectActiveByIdWithoutTenant(embeddingModelId);
        if (model == null
                || !Integer.valueOf(0).equals(model.getStatus())
                || !AiModelType.EMBEDDING.name().equals(model.getModelType())
                || (!Objects.equals(model.getTenantId(), tenantId)
                && !(SolidConstants.PLATFORM_TENANT_ID.equals(model.getTenantId()) && Integer.valueOf(1).equals(model.getPlatformShared())))) {
            throw new BusinessException(ExtAiResultCode.AI_MODEL_UNAVAILABLE, "知识库绑定的嵌入模型不存在、已停用或无权访问");
        }
        EmbeddingModelRegistry registry = resolveEmbeddingRegistry();
        if (registry == null) {
            throw new BusinessException(ExtAiResultCode.AI_MODEL_UNAVAILABLE, "向量嵌入注册表未就绪");
        }
        EmbeddingModel embeddingModel = registry.getModel(ExtAiModelProvider.registryKey(embeddingModelId));
        if (embeddingModel == null) {
            throw new BusinessException(ExtAiResultCode.AI_MODEL_UNAVAILABLE, "嵌入模型初始化失败或已停用");
        }
        Embedding embedded = embeddingModel.embed(queryText).content();
        if (embedded == null || embedded.vector() == null || embedded.vector().length == 0) {
            throw new BusinessException(ExtAiResultCode.AI_MODEL_UNAVAILABLE, "嵌入模型未返回有效向量");
        }
        return embedded.vector();
    }

    private List<Content> searchVectorBranch(
            Long tenantId,
            Long kbId,
            int indexVersion,
            float[] queryVector,
            DbBoundedVectorIndexCache.KbIndexShard shard,
            int limit,
            Map<String, Double> vectorScoreByDocKey
    ) {
        if (milvusAdapter != null && milvusAdapter.isMilvusActive()) {
            int dim = queryVector.length;
            List<EmbeddingMatch<TextSegment>> matches = milvusAdapter.search(
                    tenantId, kbId, indexVersion, dim, queryVector, limit
            );
            if (CollectionUtils.isEmpty(matches)) {
                return Collections.emptyList();
            }
            List<Content> contents = new ArrayList<>(matches.size());
            for (EmbeddingMatch<TextSegment> match : matches) {
                if (match == null || match.embedded() == null) {
                    continue;
                }
                double score = match.score() != null ? match.score() : 0.0d;
                Content content = Content.from(match.embedded());
                String key = ReciprocalRankFuser.extractDocumentKey(content);
                vectorScoreByDocKey.merge(key, score, Math::max);
                contents.add(content);
            }
            return contents;
        }

        // 默认 db 模式：直接基于进程内有界分片计算 float32[] 余弦相似度
        List<ScoredShardEntry> scored = new ArrayList<>();
        for (DbBoundedVectorIndexCache.CachedChunkEntry entry : shard.entries()) {
            if (entry.vector() == null || entry.vector().length == 0) {
                continue;
            }
            double cos = AiVectorCodec.cosineSimilarity(queryVector, entry.vector());
            if (cos > 0.0d) {
                scored.add(new ScoredShardEntry(entry, cos));
            }
        }
        if (scored.isEmpty()) {
            return Collections.emptyList();
        }
        scored.sort(Comparator.comparingDouble(ScoredShardEntry::score).reversed());
        int cut = Math.min(limit, scored.size());
        List<Content> contents = new ArrayList<>(cut);
        for (int i = 0; i < cut; i++) {
            ScoredShardEntry item = scored.get(i);
            Content content = Content.from(item.entry().textSegment());
            String key = ReciprocalRankFuser.extractDocumentKey(content);
            vectorScoreByDocKey.merge(key, item.score(), Math::max);
            contents.add(content);
        }
        return contents;
    }

    private List<Content> searchBm25Branch(
            DbBoundedVectorIndexCache.KbIndexShard shard,
            String queryText,
            int limit,
            Map<String, Double> bm25ScoreByDocKey
    ) {
        if (shard.bm25Retriever() == null) {
            return Collections.emptyList();
        }
        List<Content> raw = shard.bm25Retriever().retrieve(Query.from(queryText));
        if (CollectionUtils.isEmpty(raw)) {
            return Collections.emptyList();
        }
        int cut = Math.min(limit, raw.size());
        List<Content> result = new ArrayList<>(cut);
        for (int i = 0; i < cut; i++) {
            Content item = raw.get(i);
            if (item == null) {
                continue;
            }
            double rankReferenceScore = 1.0d / (i + 1);
            String key = ReciprocalRankFuser.extractDocumentKey(item);
            bm25ScoreByDocKey.merge(key, rankReferenceScore, Math::max);
            result.add(item);
        }
        return result;
    }

    private List<AiRagHit> applyReranker(
            String query,
            List<ReciprocalRankFuser.ScoredContent> fused,
            ExtAiModel rerankModel,
            int rerankTopN,
            double minScore,
            Map<Long, String> kbNameMap,
            Map<String, Double> vectorScoreByDocKey,
            Map<String, Double> bm25ScoreByDocKey
    ) {
        String normalizedBaseUrl = ssrfGuard.validateAndNormalizeBaseUrl(rerankModel.getBaseUrl());
        RerankProtocol protocol = parseRerankProtocol(rerankModel.getRerankProtocol());
        Duration timeout = Duration.ofSeconds(
                rerankModel.getTimeoutSeconds() != null && rerankModel.getTimeoutSeconds() > 0
                        ? rerankModel.getTimeoutSeconds()
                        : 30
        );

        HttpClient noRedirectClient = HttpClient.newBuilder()
                .connectTimeout(timeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        OpenAiCompatibleReranker reranker = new OpenAiCompatibleReranker(
                normalizedBaseUrl,
                rerankModel.getApiKeyEncrypted(),
                rerankModel.getModelIdentifier(),
                timeout,
                null,
                protocol,
                noRedirectClient
        );

        List<TextSegment> segments = new ArrayList<>(fused.size());
        Map<String, Double> rrfScoreByKey = new HashMap<>(fused.size());
        for (ReciprocalRankFuser.ScoredContent sc : fused) {
            if (sc != null && sc.content() != null && sc.content().textSegment() != null) {
                segments.add(sc.content().textSegment());
                String key = ReciprocalRankFuser.extractDocumentKey(sc.content());
                rrfScoreByKey.put(key, sc.rrfScore());
            }
        }
        if (segments.isEmpty()) {
            return Collections.emptyList();
        }

        List<RerankResult> reranked = reranker.rerank(query, segments, rerankTopN);
        if (CollectionUtils.isEmpty(reranked)) {
            return Collections.emptyList();
        }

        List<AiRagHit> hits = new ArrayList<>(reranked.size());
        for (RerankResult rr : reranked) {
            if (rr == null || rr.segment() == null) {
                continue;
            }
            double score = rr.score() != null ? rr.score() : 0.0d;
            if (score < minScore) {
                continue;
            }
            Content wrapper = Content.from(rr.segment());
            String docKey = ReciprocalRankFuser.extractDocumentKey(wrapper);
            hits.add(buildHit(
                    rr.segment(),
                    score,
                    vectorScoreByDocKey.get(docKey),
                    bm25ScoreByDocKey.get(docKey),
                    rrfScoreByKey.get(docKey),
                    score,
                    kbNameMap
            ));
        }
        return hits;
    }

    private List<AiRagHit> finalizeWithoutRerank(
            List<ReciprocalRankFuser.ScoredContent> fused,
            int topK,
            double minScore,
            Map<Long, String> kbNameMap,
            Map<String, Double> vectorScoreByDocKey,
            Map<String, Double> bm25ScoreByDocKey
    ) {
        List<AiRagHit> hits = new ArrayList<>(Math.min(topK, fused.size()));
        for (ReciprocalRankFuser.ScoredContent sc : fused) {
            if (sc == null || sc.content() == null || sc.content().textSegment() == null) {
                continue;
            }
            String docKey = ReciprocalRankFuser.extractDocumentKey(sc.content());
            Double vecScore = vectorScoreByDocKey.get(docKey);
            Double bm25Score = bm25ScoreByDocKey.get(docKey);
            double rrfScore = sc.rrfScore();
            // 将纯 RRF 倒数分归一化至 [0, 1] 相关度区间，并与向量余弦兼容以配合 minScore=0.35 默认阈值
            double normalizedRrfScore = Math.min(1.0d, rrfScore * ((ReciprocalRankFuser.DEFAULT_RRF_K + 1.0d) / 2.0d));
            double displayScore = vecScore != null && vecScore > 0.0d
                    ? vecScore
                    : normalizedRrfScore;
            if (displayScore < minScore) {
                continue;
            }
            hits.add(buildHit(
                    sc.content().textSegment(),
                    displayScore,
                    vecScore,
                    bm25Score,
                    rrfScore,
                    null,
                    kbNameMap
            ));
            if (hits.size() >= topK) {
                break;
            }
        }
        return hits;
    }

    private static AiRagHit buildHit(
            TextSegment segment,
            double finalScore,
            Double vectorScore,
            Double bm25Score,
            Double rrfScore,
            Double rerankScore,
            Map<Long, String> kbNameMap
    ) {
        Metadata meta = segment.metadata();
        Long kbId = meta != null ? meta.getLong("kb_id") : null;
        Long docId = meta != null ? meta.getLong("doc_id") : null;
        Long chunkId = meta != null ? meta.getLong("chunk_id") : null;
        Integer chunkNo = meta != null ? meta.getInteger("chunk_no") : null;
        Integer indexVersion = meta != null ? meta.getInteger("index_version") : null;
        String docName = meta != null ? meta.getString("doc_name") : null;
        String kbName = kbId != null ? kbNameMap.getOrDefault(kbId, "") : "";
        return AiRagHit.builder()
                .kbId(kbId)
                .kbName(kbName)
                .docId(docId)
                .docName(docName)
                .chunkId(chunkId)
                .chunkNo(chunkNo != null ? chunkNo : 0)
                .indexVersion(indexVersion != null ? indexVersion : 1)
                .content(segment.text())
                .score(round4(finalScore))
                .vectorScore(vectorScore != null ? round4(vectorScore) : null)
                .bm25Score(bm25Score != null ? round4(bm25Score) : null)
                .rrfScore(rrfScore != null ? round6(rrfScore) : null)
                .rerankScore(rerankScore != null ? round4(rerankScore) : null)
                .metadata(meta != null ? meta.toMap() : Collections.emptyMap())
                .build();
    }

    private ExtAiModel resolveVisibleRerankModel(Long tenantId, Long rerankModelId) {
        if (rerankModelId == null || rerankModelId <= 0L) {
            return null;
        }
        ExtAiModel model = modelMapper.selectActiveByIdWithoutTenant(rerankModelId);
        if (model == null
                || !Integer.valueOf(0).equals(model.getStatus())
                || !AiModelType.RERANK.name().equals(model.getModelType())) {
            throw new BusinessException(ExtAiResultCode.AI_MODEL_UNAVAILABLE, "指定的重排模型不存在或已停用");
        }
        boolean visible = Objects.equals(model.getTenantId(), tenantId)
                || (SolidConstants.PLATFORM_TENANT_ID.equals(model.getTenantId())
                && Integer.valueOf(1).equals(model.getPlatformShared()));
        if (!visible) {
            throw new BusinessException(ExtAiResultCode.AI_MODEL_UNAVAILABLE, "无权访问指定的重排模型");
        }
        return model;
    }

    private EmbeddingModelRegistry resolveEmbeddingRegistry() {
        if (embeddingModelRegistry != null) {
            return embeddingModelRegistry;
        }
        return embeddingRegistryProvider != null ? embeddingRegistryProvider.getIfAvailable() : null;
    }

    private static AiKbRetrievalMode parseRetrievalMode(String raw) {
        if (AiKbRetrievalMode.BM25_ONLY.name().equalsIgnoreCase(raw)) {
            return AiKbRetrievalMode.BM25_ONLY;
        }
        return AiKbRetrievalMode.HYBRID;
    }

    private static RerankProtocol parseRerankProtocol(String raw) {
        if (!StringUtils.hasText(raw)) {
            return RerankProtocol.AUTO;
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        for (RerankProtocol p : RerankProtocol.values()) {
            if (p.name().equals(upper)) {
                return p;
            }
        }
        return RerankProtocol.AUTO;
    }

    private static double round4(double val) {
        return Math.round(val * 10_000.0d) / 10_000.0d;
    }

    private static double round6(double val) {
        return Math.round(val * 1_000_000.0d) / 1_000_000.0d;
    }

    private record EmbeddingGroupKey(AiKbRetrievalMode mode, Long embeddingModelId) {
    }

    private record ScoredShardEntry(DbBoundedVectorIndexCache.CachedChunkEntry entry, double score) {
    }

    /**
     * 跨库融合检索入参指令。
     *
     * @param tenantId              生效工作租户主键
     * @param userId                调用用户主键
     * @param superAdmin            是否超级管理员
     * @param kbIds                 候选知识库主键集合
     * @param query                 检索提问文本
     * @param topK                  最终返回条数上限
     * @param minScore              最低相关度阈值（[0, 1]，可为空）
     * @param rerankModelId         可选精排模型主键
     * @param rerankTopN            精排后保留条数上限（可为空）
     * @param bypassVisibilityCheck 是否跳过成员可见性检查（供内部系统编排显式调用）
     */
    @Builder
    public record AiRagRetrieveCommand(
            Long tenantId,
            Long userId,
            boolean superAdmin,
            List<Long> kbIds,
            String query,
            int topK,
            Double minScore,
            Long rerankModelId,
            Integer rerankTopN,
            boolean bypassVisibilityCheck
    ) {
    }

    /**
     * 命中的知识切片结构化结果。
     */
    @Builder
    public record AiRagHit(
            Long kbId,
            String kbName,
            Long docId,
            String docName,
            Long chunkId,
            int chunkNo,
            int indexVersion,
            String content,
            double score,
            Double vectorScore,
            Double bm25Score,
            Double rrfScore,
            Double rerankScore,
            Map<String, Object> metadata
    ) {
    }

    /**
     * 融合检索最终聚合结果。
     *
     * @param hits             排序与阈值过滤后的命中切片列表
     * @param effectiveKbIds   实际参与检索的可见启用知识库主键列表
     * @param reranked         本次是否启用了重排模型精排
     */
    public record AiRagRetrieveResult(
            List<AiRagHit> hits,
            List<Long> effectiveKbIds,
            boolean reranked
    ) {
    }
}
