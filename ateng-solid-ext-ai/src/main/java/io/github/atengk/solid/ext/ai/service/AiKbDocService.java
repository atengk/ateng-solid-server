package io.github.atengk.solid.ext.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.solid.ext.ai.entity.ExtAiKb;
import io.github.atengk.solid.ext.ai.entity.ExtAiKbChunk;
import io.github.atengk.solid.ext.ai.entity.ExtAiKbDoc;
import io.github.atengk.solid.ext.ai.enums.AiKbDocParseStatus;
import io.github.atengk.solid.ext.ai.enums.AiKbDocSourceType;
import io.github.atengk.solid.ext.ai.enums.AiKbFileFormat;
import io.github.atengk.solid.ext.ai.enums.AiKbRetrievalMode;
import io.github.atengk.solid.ext.ai.enums.ExtAiResultCode;
import io.github.atengk.solid.ext.ai.mapper.ExtAiKbChunkMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiKbDocMapper;
import io.github.atengk.solid.ext.ai.rag.AiKbIngestionExecutor;
import io.github.atengk.solid.ext.ai.rag.AiVectorCodec;
import io.github.atengk.solid.ext.ai.rag.MilvusKbVectorStoreAdapter;
import io.github.atengk.solid.ext.ai.request.AiKbChunkPageQuery;
import io.github.atengk.solid.ext.ai.request.AiKbChunkUpdateRequest;
import io.github.atengk.solid.ext.ai.request.AiKbDocPageQuery;
import io.github.atengk.solid.ext.ai.request.AiKbDocUploadCommitRequest;
import io.github.atengk.solid.ext.ai.request.AiKbDocUploadInitRequest;
import io.github.atengk.solid.ext.ai.request.AiKbManualDocCreateRequest;
import io.github.atengk.solid.ext.ai.support.AiContextSupport;
import io.github.atengk.solid.ext.ai.support.AiKbObjectKeySupport;
import io.github.atengk.solid.ext.ai.support.AiOperatorContext;
import io.github.atengk.solid.ext.ai.support.ExtAiCacheCoordinator;
import io.github.atengk.solid.ext.ai.vo.AiKbChunkVO;
import io.github.atengk.solid.ext.ai.vo.AiKbDocVO;
import io.github.atengk.solid.ext.ai.vo.AiKbUploadInitVO;
import io.github.atengk.solid.ext.ai.vo.AiKbUploadPartVO;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * 知识库文档生命周期（上传初始化/代理分片/一步消费排重归档/手工 FAQ）、失败手动重试与单切片在线微调重算服务。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RequiredArgsConstructor
public class AiKbDocService {

    private final AiKbService kbService;
    private final AiKbUploadService uploadService;
    private final ExtAiKbDocMapper docMapper;
    private final ExtAiKbChunkMapper chunkMapper;
    private final AiKbIngestionExecutor ingestionExecutor;
    private final MilvusKbVectorStoreAdapter milvusAdapter;
    private final ExtAiCacheCoordinator cacheCoordinator;

    /**
     * 初始化知识库文档三模上传会话（检查重建锁互斥及 5 类格式与 20MB 体积上限）。
     *
     * @param kbId     目标知识库主键
     * @param request  初始化参数
     * @param operator 当前操作人上下文
     * @return 上传会话初始化回执
     */
    public AiKbUploadInitVO initDocUpload(Long kbId, AiKbDocUploadInitRequest request, AiOperatorContext operator) {
        ExtAiKb kb = kbService.requireManageableKb(kbId, operator);
        kbService.assertNotRebuilding(kb);
        ingestionExecutor.assertQueueAvailable();
        return uploadService.initUpload(operator, kb.getId(), request);
    }

    /**
     * 接收 {@code SERVER_PROXY} 模式原始二进制流分片上传。
     *
     * @param uploadToken         上传令牌
     * @param partNumber          分片序号（1-based）
     * @param contentLengthHeader HTTP 声明分片长度
     * @param bodyStream          请求二进制流
     * @param operator            当前操作人上下文
     * @return 分片回执
     */
    public AiKbUploadPartVO uploadProxyPart(
            String uploadToken,
            int partNumber,
            long contentLengthHeader,
            InputStream bodyStream,
            AiOperatorContext operator
    ) {
        return uploadService.uploadProxyPart(operator, uploadToken, partNumber, contentLengthHeader, bodyStream);
    }

    /**
     * 一步原子消费上传会话：校验 20MB / 8KB 魔数 / Zip 炸弹，库内 SHA-256 排重，归档 {@code ext-ai/kb/} 并清除暂存 {@code ext-ai/tmp/} 后入队摄取。
     *
     * @param kbId     目标知识库主键
     * @param request  提交参数
     * @param operator 当前操作人上下文
     * @return 新建文档记录视图（初始态 {@code PENDING}）
     */
    @Transactional(rollbackFor = Exception.class)
    public AiKbDocVO commitDocUpload(Long kbId, AiKbDocUploadCommitRequest request, AiOperatorContext operator) {
        ExtAiKb kb = kbService.requireManageableKb(kbId, operator);
        kbService.assertNotRebuilding(kb);
        ingestionExecutor.assertQueueAvailable();

        Long workTenantId = operator.workTenantId();
        AiKbUploadService.ConsumedKbUpload consumed = uploadService.consumeAndValidate(
                operator, kbId, request.getUploadToken()
        );
        String tmpObjectKey = consumed.tmpObjectKey();
        String formalObjectKey = null;

        try {
            // 1. 校验同知识库 SHA-256 去重（仅匹配未删除有效文档）
            Long duplicateCount = TenantContextHolder.runWithTenant(workTenantId, () -> docMapper.selectCount(
                    Wrappers.<ExtAiKbDoc>lambdaQuery()
                            .eq(ExtAiKbDoc::getTenantId, workTenantId)
                            .eq(ExtAiKbDoc::getKbId, kbId)
                            .eq(ExtAiKbDoc::getDocHash, consumed.validated().sha256())
            ));
            if (duplicateCount != null && duplicateCount > 0L) {
                throw new BusinessException(ExtAiResultCode.AI_KB_DOC_DUPLICATE);
            }

            // 2. 转存正式归档前缀 ext-ai/kb/{tenantId}/{kbId}/{uuid}.{ext}
            formalObjectKey = AiKbObjectKeySupport.buildFormalObjectKey(
                    workTenantId, kbId, consumed.validated().format()
            );
            uploadService.uploadFormalArchive(
                    formalObjectKey, consumed.fileBytes(), consumed.validated().canonicalContentType()
            );

            String docName = StringUtils.hasText(request.getDocName())
                    ? AiContextSupport.requireNonBlankText(request.getDocName(), 255, "文档标题")
                    : consumed.validated().safeFilename();

            ExtAiKbDoc entity = new ExtAiKbDoc();
            entity.setTenantId(workTenantId);
            entity.setKbId(kbId);
            entity.setSourceType(AiKbDocSourceType.FILE.name());
            entity.setDocName(docName);
            entity.setFileFormat(consumed.validated().format().name());
            entity.setObjectKey(formalObjectKey);
            entity.setFileSize(consumed.validated().fileSize());
            entity.setDocHash(consumed.validated().sha256());
            entity.setManualContent(null);
            entity.setParseStatus(AiKbDocParseStatus.PENDING.name());
            entity.setChunkCount(0);
            entity.setErrorMessage(null);
            entity.setIndexVersion(kb.getActiveIndexVersion() != null ? kb.getActiveIndexVersion() : 1);

            TenantContextHolder.runWithTenant(workTenantId, () -> docMapper.insert(entity));
            ingestionExecutor.refreshKbCounts(workTenantId, kbId, entity.getIndexVersion());
            ingestionExecutor.submitDocumentIngestAfterCommit(workTenantId, kbId, entity.getId());
            return toDocVO(entity);
        } catch (DuplicateKeyException ex) {
            uploadService.deleteObjectQuietly(formalObjectKey);
            throw new BusinessException(ExtAiResultCode.AI_KB_DOC_DUPLICATE, ex);
        } catch (RuntimeException ex) {
            uploadService.deleteObjectQuietly(formalObjectKey);
            throw ex;
        } finally {
            uploadService.deleteObjectQuietly(tmpObjectKey);
        }
    }

    /**
     * 直接创建纯文本 / Markdown 手工 FAQ 文档（跳过文件上传并自动执行 SHA-256 防重与入队分块）。
     *
     * @param kbId     目标知识库主键
     * @param request  手工文本录入参数
     * @param operator 当前操作人上下文
     * @return 新建文档记录视图
     */
    @Transactional(rollbackFor = Exception.class)
    public AiKbDocVO createManualDoc(Long kbId, AiKbManualDocCreateRequest request, AiOperatorContext operator) {
        ExtAiKb kb = kbService.requireManageableKb(kbId, operator);
        kbService.assertNotRebuilding(kb);
        ingestionExecutor.assertQueueAvailable();

        Long workTenantId = operator.workTenantId();
        String safeDocName = AiContextSupport.requireNonBlankText(request.getDocName(), 255, "文档标题");
        AiKbFileFormat format = resolveManualFormat(request.getFileFormat());
        String normalizedContent = request.getContent().trim();
        byte[] contentBytes = normalizedContent.getBytes(StandardCharsets.UTF_8);
        String docHash = AiContextSupport.sha256Hex(contentBytes);

        Long duplicateCount = TenantContextHolder.runWithTenant(workTenantId, () -> docMapper.selectCount(
                Wrappers.<ExtAiKbDoc>lambdaQuery()
                        .eq(ExtAiKbDoc::getTenantId, workTenantId)
                        .eq(ExtAiKbDoc::getKbId, kbId)
                        .eq(ExtAiKbDoc::getDocHash, docHash)
        ));
        if (duplicateCount != null && duplicateCount > 0L) {
            throw new BusinessException(ExtAiResultCode.AI_KB_DOC_DUPLICATE);
        }

        ExtAiKbDoc entity = new ExtAiKbDoc();
        entity.setTenantId(workTenantId);
        entity.setKbId(kbId);
        entity.setSourceType(AiKbDocSourceType.MANUAL_TEXT.name());
        entity.setDocName(safeDocName);
        entity.setFileFormat(format.name());
        entity.setObjectKey(null);
        entity.setFileSize((long) contentBytes.length);
        entity.setDocHash(docHash);
        entity.setManualContent(normalizedContent);
        entity.setParseStatus(AiKbDocParseStatus.PENDING.name());
        entity.setChunkCount(0);
        entity.setErrorMessage(null);
        entity.setIndexVersion(kb.getActiveIndexVersion() != null ? kb.getActiveIndexVersion() : 1);

        try {
            TenantContextHolder.runWithTenant(workTenantId, () -> docMapper.insert(entity));
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(ExtAiResultCode.AI_KB_DOC_DUPLICATE, ex);
        }
        ingestionExecutor.refreshKbCounts(workTenantId, kbId, entity.getIndexVersion());
        ingestionExecutor.submitDocumentIngestAfterCommit(workTenantId, kbId, entity.getId());
        return toDocVO(entity);
    }

    /**
     * 分页查询指定可见知识库下的文档及解析状态。
     *
     * @param kbId     知识库主键
     * @param query    分页及筛选参数
     * @param operator 当前操作人上下文
     * @return 标准分页结果
     */
    public PageResult<AiKbDocVO> pageDocs(Long kbId, AiKbDocPageQuery query, AiOperatorContext operator) {
        ExtAiKb kb = kbService.requireVisibleKb(kbId, operator);
        AiKbDocPageQuery safeQuery = query != null ? query : new AiKbDocPageQuery();
        long current = Math.max(1L, safeQuery.getCurrent());
        long size = Math.min(100L, Math.max(1L, safeQuery.getSize()));
        Long workTenantId = operator.workTenantId();

        LambdaQueryWrapper<ExtAiKbDoc> wrapper = Wrappers.<ExtAiKbDoc>lambdaQuery()
                .eq(ExtAiKbDoc::getTenantId, workTenantId)
                .eq(ExtAiKbDoc::getKbId, kb.getId());
        AiContextSupport.applyContainsLike(wrapper, ExtAiKbDoc::getDocName, safeQuery.getDocName());
        if (StringUtils.hasText(safeQuery.getSourceType())) {
            wrapper.eq(ExtAiKbDoc::getSourceType, safeQuery.getSourceType().trim().toUpperCase(Locale.ROOT));
        }
        if (StringUtils.hasText(safeQuery.getParseStatus())) {
            wrapper.eq(ExtAiKbDoc::getParseStatus, safeQuery.getParseStatus().trim().toUpperCase(Locale.ROOT));
        }
        wrapper.orderByDesc(ExtAiKbDoc::getCreateTime).orderByDesc(ExtAiKbDoc::getId);

        Page<ExtAiKbDoc> page = TenantContextHolder.runWithTenant(
                workTenantId,
                () -> docMapper.selectPage(new Page<>(current, size), wrapper)
        );
        return AiContextSupport.toPageResult(page, AiKbDocService::toDocVO);
    }

    /**
     * 手动重试处于 {@code FAILED} 状态的文档摄取任务（禁自动死循环重跑）。
     *
     * @param docId    文档主键
     * @param operator 当前操作人上下文
     * @return 重置为 {@code PENDING} 态的文档视图
     */
    @Transactional(rollbackFor = Exception.class)
    public AiKbDocVO retryDoc(Long docId, AiOperatorContext operator) {
        ExtAiKbDoc doc = requireManageableDoc(docId, operator);
        ExtAiKb kb = kbService.requireManageableKb(doc.getKbId(), operator);
        kbService.assertNotRebuilding(kb);
        if (!AiKbDocParseStatus.FAILED.name().equals(doc.getParseStatus())) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "仅允许对摄取失败（FAILED）的文档发起手动重试");
        }
        ingestionExecutor.assertQueueAvailable();

        doc.setParseStatus(AiKbDocParseStatus.PENDING.name());
        doc.setErrorMessage(null);
        doc.setLeaseOwner(null);
        doc.setLeaseExpireAt(null);
        TenantContextHolder.runWithTenant(operator.workTenantId(), () -> docMapper.updateById(doc));

        ingestionExecutor.submitDocumentIngestAfterCommit(operator.workTenantId(), kb.getId(), doc.getId());
        return toDocVO(doc);
    }

    /**
     * 软删知识库文档并清除其对应索引版本切片、Milvus 向量、归档原文件及内存缓存。
     *
     * @param docId    文档主键
     * @param operator 当前操作人上下文
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteDoc(Long docId, AiOperatorContext operator) {
        ExtAiKbDoc doc = requireManageableDoc(docId, operator);
        ExtAiKb kb = kbService.requireManageableKb(doc.getKbId(), operator);
        kbService.assertNotRebuilding(kb);

        if (AiKbDocParseStatus.INDEXING.name().equals(doc.getParseStatus())
                && doc.getLeaseExpireAt() != null
                && doc.getLeaseExpireAt().isAfter(LocalDateTime.now())) {
            throw new BusinessException(ExtAiResultCode.AI_KB_DOC_INDEXING_CONFLICT);
        }

        Long workTenantId = operator.workTenantId();
        int activeVersion = kb.getActiveIndexVersion() != null ? kb.getActiveIndexVersion() : 1;
        List<Long> chunkIds = chunkMapper.selectIdsByDocAndVersion(workTenantId, docId, activeVersion);
        if (!CollectionUtils.isEmpty(chunkIds)
                && AiKbRetrievalMode.HYBRID.name().equals(kb.getRetrievalMode())
                && milvusAdapter != null
                && milvusAdapter.isMilvusActive()
                && kb.getEmbeddingDimension() != null
                && kb.getEmbeddingDimension() > 0) {
            milvusAdapter.removeChunks(workTenantId, activeVersion, kb.getEmbeddingDimension(), chunkIds);
        }
        chunkMapper.deleteByDoc(workTenantId, docId);
        TenantContextHolder.runWithTenant(workTenantId, () -> docMapper.deleteById(docId));
        ingestionExecutor.refreshKbCounts(workTenantId, kb.getId(), activeVersion);
        cacheCoordinator.evictKbAfterCommit(workTenantId, kb.getId());

        if (StringUtils.hasText(doc.getObjectKey())) {
            uploadService.deleteObjectQuietly(doc.getObjectKey());
        }
    }

    /**
     * 分页查询指定文档在当前知识库激活索引版本下的切片清单。
     *
     * @param docId    文档主键
     * @param query    分页与过滤参数
     * @param operator 当前操作人上下文
     * @return 标准分页结果
     */
    public PageResult<AiKbChunkVO> pageChunks(Long docId, AiKbChunkPageQuery query, AiOperatorContext operator) {
        ExtAiKbDoc doc = requireVisibleDoc(docId, operator);
        ExtAiKb kb = kbService.requireVisibleKb(doc.getKbId(), operator);
        AiKbChunkPageQuery safeQuery = query != null ? query : new AiKbChunkPageQuery();
        long current = Math.max(1L, safeQuery.getCurrent());
        long size = Math.min(100L, Math.max(1L, safeQuery.getSize()));
        Long workTenantId = operator.workTenantId();
        int activeVersion = kb.getActiveIndexVersion() != null ? kb.getActiveIndexVersion() : 1;

        LambdaQueryWrapper<ExtAiKbChunk> wrapper = Wrappers.<ExtAiKbChunk>lambdaQuery()
                .eq(ExtAiKbChunk::getTenantId, workTenantId)
                .eq(ExtAiKbChunk::getKbId, kb.getId())
                .eq(ExtAiKbChunk::getDocId, doc.getId())
                .eq(ExtAiKbChunk::getIndexVersion, activeVersion);
        AiContextSupport.applyContainsLike(wrapper, ExtAiKbChunk::getContent, safeQuery.getKeyword());
        if (safeQuery.getEnabled() != null) {
            wrapper.eq(ExtAiKbChunk::getEnabled, safeQuery.getEnabled());
        }
        wrapper.orderByAsc(ExtAiKbChunk::getChunkNo).orderByAsc(ExtAiKbChunk::getId);

        Page<ExtAiKbChunk> page = TenantContextHolder.runWithTenant(
                workTenantId,
                () -> chunkMapper.selectPage(new Page<>(current, size), wrapper)
        );
        return AiContextSupport.toPageResult(page, AiKbDocService::toChunkVO);
    }

    /**
     * 在线修改单条切片正文或启停态：正文变更时立即同步重算嵌入向量并更新存储与广播缓存驱逐。
     *
     * @param chunkId  切片主键
     * @param request  更新参数
     * @param operator 当前操作人上下文
     * @return 更新后的切片视图
     */
    @Transactional(rollbackFor = Exception.class)
    public AiKbChunkVO updateChunk(Long chunkId, AiKbChunkUpdateRequest request, AiOperatorContext operator) {
        if (chunkId == null || chunkId <= 0L) {
            throw new BusinessException(CommonResultCode.NOT_FOUND, "知识切片不存在");
        }
        Long workTenantId = operator.workTenantId();
        ExtAiKbChunk chunk = TenantContextHolder.runWithTenant(workTenantId, () -> chunkMapper.selectById(chunkId));
        if (chunk == null || !Objects.equals(chunk.getTenantId(), workTenantId)) {
            throw new BusinessException(CommonResultCode.NOT_FOUND, "知识切片不存在或无权访问");
        }
        ExtAiKb kb = kbService.requireManageableKb(chunk.getKbId(), operator);
        kbService.assertNotRebuilding(kb);
        ExtAiKbDoc doc = requireManageableDoc(chunk.getDocId(), operator);

        int activeVersion = kb.getActiveIndexVersion() != null ? kb.getActiveIndexVersion() : 1;
        if (!Integer.valueOf(activeVersion).equals(chunk.getIndexVersion())) {
            throw new BusinessException(ExtAiResultCode.AI_KB_NOT_FOUND_OR_REBUILDING, "仅允许修改当前在线激活索引版本的切片");
        }

        boolean hasContentEdit = StringUtils.hasText(request.getContent());
        boolean hasEnabledEdit = request.getEnabled() != null;
        if (!hasContentEdit && !hasEnabledEdit) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "请至少提交切片正文或启用状态变更");
        }

        boolean isHybrid = AiKbRetrievalMode.HYBRID.name().equals(kb.getRetrievalMode());
        int expectedDim = kb.getEmbeddingDimension() != null ? kb.getEmbeddingDimension() : 0;
        float[] effectiveVector = null;

        if (hasContentEdit) {
            String trimmedContent = request.getContent().trim();
            chunk.setContent(trimmedContent);
            chunk.setTokenCount(AiVectorCodec.estimateTokens(trimmedContent));
            if (isHybrid) {
                effectiveVector = ingestionExecutor.embedSingleText(
                        workTenantId, kb.getEmbeddingModelId(), expectedDim, trimmedContent
                );
                chunk.setEmbeddingDimension(effectiveVector.length);
                chunk.setEmbeddingVectorB64(AiVectorCodec.encodeFloat32Base64(effectiveVector));
            }
        }
        if (hasEnabledEdit) {
            chunk.setEnabled(Boolean.TRUE.equals(request.getEnabled()) ? 1 : 0);
        }
        chunk.setUpdateTime(LocalDateTime.now());
        TenantContextHolder.runWithTenant(workTenantId, () -> chunkMapper.updateById(chunk));

        // 同步更新 Milvus 向量状态：禁用则移除向量防止被检出；启用且 HYBRID 则写入最新向量
        if (isHybrid && milvusAdapter != null && milvusAdapter.isMilvusActive() && expectedDim > 0) {
            if (!Integer.valueOf(1).equals(chunk.getEnabled())) {
                milvusAdapter.removeChunks(workTenantId, activeVersion, expectedDim, List.of(chunk.getId()));
            } else {
                float[] vecToUpsert = effectiveVector != null
                        ? effectiveVector
                        : AiVectorCodec.decodeFloat32Base64(chunk.getEmbeddingVectorB64());
                if (vecToUpsert.length == expectedDim) {
                    milvusAdapter.upsertChunks(
                            workTenantId,
                            kb.getId(),
                            activeVersion,
                            expectedDim,
                            List.of(new MilvusKbVectorStoreAdapter.ChunkVectorPayload(
                                    chunk.getId(),
                                    doc.getId(),
                                    doc.getDocName(),
                                    chunk.getChunkNo(),
                                    chunk.getContent(),
                                    vecToUpsert,
                                    Collections.emptyMap()
                            ))
                    );
                }
            }
        }

        ingestionExecutor.refreshKbCounts(workTenantId, kb.getId(), activeVersion);
        cacheCoordinator.evictKbAfterCommit(workTenantId, kb.getId());
        return toChunkVO(chunk);
    }

    private ExtAiKbDoc requireVisibleDoc(Long docId, AiOperatorContext operator) {
        if (docId == null || docId <= 0L) {
            throw new BusinessException(CommonResultCode.NOT_FOUND, "文档不存在");
        }
        Long workTenantId = operator.workTenantId();
        ExtAiKbDoc doc = TenantContextHolder.runWithTenant(workTenantId, () -> docMapper.selectById(docId));
        if (doc == null || !Objects.equals(doc.getTenantId(), workTenantId)) {
            throw new BusinessException(CommonResultCode.NOT_FOUND, "文档不存在或无权访问");
        }
        kbService.requireVisibleKb(doc.getKbId(), operator);
        return doc;
    }

    private ExtAiKbDoc requireManageableDoc(Long docId, AiOperatorContext operator) {
        return requireVisibleDoc(docId, operator);
    }

    private static AiKbFileFormat resolveManualFormat(String rawFormat) {
        if (!StringUtils.hasText(rawFormat)) {
            return AiKbFileFormat.MD;
        }
        AiKbFileFormat parsed = AiKbFileFormat.fromExtension(rawFormat);
        if (parsed != AiKbFileFormat.TXT && parsed != AiKbFileFormat.MD) {
            throw new BusinessException(ExtAiResultCode.AI_KB_DOC_FORMAT_INVALID, "手工 FAQ 仅支持 TXT 或 MD 纯文本格式");
        }
        return parsed;
    }

    private static AiKbDocVO toDocVO(ExtAiKbDoc entity) {
        return AiKbDocVO.builder()
                .id(entity.getId())
                .tenantId(entity.getTenantId())
                .kbId(entity.getKbId())
                .sourceType(entity.getSourceType())
                .docName(entity.getDocName())
                .fileFormat(entity.getFileFormat())
                .objectKey(entity.getObjectKey())
                .fileSize(entity.getFileSize())
                .docHash(entity.getDocHash())
                .parseStatus(entity.getParseStatus())
                .chunkCount(entity.getChunkCount())
                .errorMessage(entity.getErrorMessage())
                .indexVersion(entity.getIndexVersion())
                .leaseExpireAt(entity.getLeaseExpireAt())
                .createBy(entity.getCreateBy())
                .createTime(entity.getCreateTime())
                .updateTime(entity.getUpdateTime())
                .build();
    }

    private static AiKbChunkVO toChunkVO(ExtAiKbChunk entity) {
        return AiKbChunkVO.builder()
                .id(entity.getId())
                .kbId(entity.getKbId())
                .docId(entity.getDocId())
                .indexVersion(entity.getIndexVersion())
                .chunkNo(entity.getChunkNo())
                .content(entity.getContent())
                .tokenCount(entity.getTokenCount())
                .embeddingDimension(entity.getEmbeddingDimension())
                .hasVector(StringUtils.hasText(entity.getEmbeddingVectorB64()))
                .metadataJson(entity.getMetadataJson())
                .enabled(Integer.valueOf(1).equals(entity.getEnabled()))
                .createTime(entity.getCreateTime())
                .updateTime(entity.getUpdateTime())
                .build();
    }
}
