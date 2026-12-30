package io.github.atengk.solid.ext.file.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.storage.exception.StorageException;
import io.github.atengk.boot.storage.model.HashAlgorithm;
import io.github.atengk.boot.storage.model.PresignedUploadRequest;
import io.github.atengk.boot.storage.model.PresignedUrl;
import io.github.atengk.boot.storage.model.StorageChunkPart;
import io.github.atengk.boot.storage.model.StorageObject;
import io.github.atengk.boot.storage.model.StorageUploadRequest;
import io.github.atengk.boot.storage.properties.StorageProperties;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.ext.file.entity.ExtFile;
import io.github.atengk.solid.ext.file.enums.ExtFileBizScope;
import io.github.atengk.solid.ext.file.enums.ExtFileResultCode;
import io.github.atengk.solid.ext.file.enums.FileAccessLevelEnum;
import io.github.atengk.solid.ext.file.enums.FileCategoryEnum;
import io.github.atengk.solid.ext.file.mapper.ExtFileMapper;
import io.github.atengk.solid.ext.file.properties.SolidExtFileProperties;
import io.github.atengk.solid.ext.file.request.FileUploadAbortRequest;
import io.github.atengk.solid.ext.file.request.FileUploadConfirmRequest;
import io.github.atengk.solid.ext.file.request.FileUploadInitRequest;
import io.github.atengk.solid.ext.file.session.FileUploadSession;
import io.github.atengk.solid.ext.file.session.FileUploadSessionStatus;
import io.github.atengk.solid.ext.file.session.FileUploadSessionStore;
import io.github.atengk.solid.ext.file.support.ExactLengthInputStream;
import io.github.atengk.solid.ext.file.support.ExtFileAccessControlSupport;
import io.github.atengk.solid.ext.file.support.ExtFileAccessUrlSupport;
import io.github.atengk.solid.ext.file.support.ExtFileContextSupport;
import io.github.atengk.solid.ext.file.support.ExtFileSecurityGuard;
import io.github.atengk.solid.ext.file.support.ExtFileUploadSupport;
import io.github.atengk.solid.ext.file.vo.ExtFileVO;
import io.github.atengk.solid.ext.file.vo.FileUploadInitVO;
import io.github.atengk.solid.ext.file.vo.FileUploadPartUrlVO;
import io.github.atengk.solid.ext.file.vo.FileUploadPartVO;
import io.github.atengk.solid.ext.file.vo.FileUploadSessionVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

/**
 * 附件三态自适应上传协议、断点续传会话查询与预签名续签、防 Hash-Oracle 作用域复制秒传及分层服务端验真确认服务。
 * <p>
 * 主流程概览：
 * 1. {@code init}：校验体积/扩展名/SHA-256 格式与租户套餐门控；携带摘要时按严格权限作用域匹配已验真源记录并执行 {@code storage.copy} 独立对象键一步秒传；
 *    未命中则按驱动与阈值裁决 {@code PRESIGNED_SINGLE} / {@code PRESIGNED_MULTIPART} / {@code SERVER_PROXY} 并签发绑定 {@code (tenantId, userId, bizScope)} 的会话令牌。
 * 2. {@code session}：按绑定上下文核验会话有效性，合并存储侧 {@code listUploadedChunks} 与会话分片号，在不延长原 {@code sessionTtl} 前提下为未传分片或单片续签预签名 URL。
 * 3. {@code confirm}：原子抢占 {@code CONFIRMING}，合并分片、核验真实字节与 8KB 魔数；{@code <= syncHashVerifyMaxSize} 同步实算 SHA-256 验真落库，超阈值交由受管有界线程池异步回填。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-04
 */
@Slf4j
public class ExtFileUploadService implements DisposableBean {

    private static final int READ_BUFFER_SIZE = 4096;
    private static final String PERM_FILE_DOWNLOAD = "ext:file:download";
    private static final Pattern SHA256_HEX_PATTERN = Pattern.compile("^[0-9a-f]{64}$");

    private final ExtFileMapper extFileMapper;
    private final SolidExtFileProperties extFileProperties;
    private final ExtFileSecurityGuard securityGuard;
    private final FileUploadSessionStore sessionStore;
    private final ExtFileAccessControlSupport accessControlSupport;
    private final ObjectProvider<StorageOperations> storageOperationsProvider;
    private final ObjectProvider<StorageProperties> storagePropertiesProvider;
    private final ExecutorService asyncHashExecutor;

    /**
     * 构造上传协议服务，初始化有界异步哈希回填线程池（仅用于超过同步验真阈值的大文件后台摘要回填）。
     *
     * @param extFileMapper             附件台账 Mapper
     * @param extFileProperties         文件中心强类型配置
     * @param securityGuard             扩展名与 8KB 魔数安全守卫
     * @param sessionStore              高可用上传会话存储
     * @param accessControlSupport      租户套餐与个人空间访问控制支撑
     * @param storageOperationsProvider 对象存储操作门面提供者
     * @param storagePropertiesProvider 底层存储属性提供者
     */
    public ExtFileUploadService(
            ExtFileMapper extFileMapper,
            SolidExtFileProperties extFileProperties,
            ExtFileSecurityGuard securityGuard,
            FileUploadSessionStore sessionStore,
            ExtFileAccessControlSupport accessControlSupport,
            ObjectProvider<StorageOperations> storageOperationsProvider,
            ObjectProvider<StorageProperties> storagePropertiesProvider
    ) {
        this.extFileMapper = extFileMapper;
        this.extFileProperties = extFileProperties;
        this.securityGuard = securityGuard;
        this.sessionStore = sessionStore;
        this.accessControlSupport = accessControlSupport;
        this.storageOperationsProvider = storageOperationsProvider;
        this.storagePropertiesProvider = storagePropertiesProvider;
        this.asyncHashExecutor = createAsyncHashExecutor();
    }

    @Override
    public void destroy() {
        asyncHashExecutor.shutdownNow();
    }

    // ==================== 对外管理台（LEDGER）上传入口 ====================

    /**
     * 管理台初始化文件上传会话（空间域 {@code LEDGER}，受工作租户与套餐门控约束）。
     *
     * @param request 上传初始化请求
     * @return 上传初始化响应（命中秒传时直接携带 {@code instantUploaded=true} 与 {@code file}）
     */
    public FileUploadInitVO initUpload(FileUploadInitRequest request) {
        Long tenantId = accessControlSupport.requireEffectiveTenantIdWithPackageGate();
        ExtFileUploadSupport.OperatorSnapshot operator = ExtFileUploadSupport.resolveCurrentOperator();
        boolean allowFullLedgerDedup = accessControlSupport.hasAdminPermission(PERM_FILE_DOWNLOAD);
        return doInitUpload(request, tenantId, operator, ExtFileBizScope.LEDGER, allowFullLedgerDedup);
    }

    /**
     * 管理台查询断点续传上传会话状态并按需续签剩余分片或单片预签名链接。
     *
     * @param uploadToken 上传会话令牌
     * @return 断点续传会话视图
     */
    public FileUploadSessionVO getUploadSession(String uploadToken) {
        Long tenantId = accessControlSupport.requireEffectiveTenantIdWithPackageGate();
        ExtFileUploadSupport.OperatorSnapshot operator = ExtFileUploadSupport.resolveCurrentOperator();
        return doGetUploadSession(uploadToken, tenantId, operator.userId(), ExtFileBizScope.LEDGER);
    }

    /**
     * 管理台接收原始二进制流执行 {@code SERVER_PROXY} 单片或分片代理上传。
     *
     * @param uploadToken         上传会话令牌
     * @param partNumber          1-based 分片序号
     * @param contentLengthHeader 请求声明长度（< 0 表示未知分块传输）
     * @param bodyStream          原始请求体流
     * @return 分片上传回执
     */
    public FileUploadPartVO uploadProxyPart(
            String uploadToken,
            int partNumber,
            long contentLengthHeader,
            InputStream bodyStream
    ) {
        Long tenantId = accessControlSupport.requireEffectiveTenantIdWithPackageGate();
        ExtFileUploadSupport.OperatorSnapshot operator = ExtFileUploadSupport.resolveCurrentOperator();
        return doUploadProxyPart(
                uploadToken, partNumber, contentLengthHeader, bodyStream,
                tenantId, operator.userId(), ExtFileBizScope.LEDGER
        );
    }

    /**
     * 管理台确认上传完成并执行四步安全闸与分层 SHA-256 验真入库。
     *
     * @param request 上传确认请求
     * @return 已入库的不可变附件视图
     */
    public ExtFileVO confirmUpload(FileUploadConfirmRequest request) {
        Long tenantId = accessControlSupport.requireEffectiveTenantIdWithPackageGate();
        ExtFileUploadSupport.OperatorSnapshot operator = ExtFileUploadSupport.resolveCurrentOperator();
        return doConfirmUpload(request, tenantId, operator.userId(), ExtFileBizScope.LEDGER);
    }

    /**
     * 管理台主动中止上传会话并清理残留分片或对象。
     *
     * @param request 主动中止请求
     */
    public void abortUpload(FileUploadAbortRequest request) {
        Long tenantId = accessControlSupport.requireEffectiveTenantIdWithPackageGate();
        ExtFileUploadSupport.OperatorSnapshot operator = ExtFileUploadSupport.resolveCurrentOperator();
        doAbortUpload(request, tenantId, operator.userId(), ExtFileBizScope.LEDGER);
    }

    // ==================== 对外个人快传空间（PERSONAL_DROP）上传入口 ====================

    /**
     * 个人空间初始化文件上传会话（空间域强锁 {@code PERSONAL_DROP} 与归属租户 {@code ownerTenantId}，秒传严限本人或公开文件）。
     *
     * @param request 上传初始化请求
     * @return 上传初始化响应
     */
    public FileUploadInitVO initPersonalUpload(FileUploadInitRequest request) {
        ExtFileAccessControlSupport.PersonalActor actor = accessControlSupport.requirePersonalActorWithPackageGate();
        ExtFileUploadSupport.OperatorSnapshot operator = new ExtFileUploadSupport.OperatorSnapshot(
                actor.userId(), actor.userName()
        );
        return doInitUpload(request, actor.ownerTenantId(), operator, ExtFileBizScope.PERSONAL_DROP, false);
    }

    /**
     * 个人空间查询断点续传会话状态并续签未传分片预签名链接。
     *
     * @param uploadToken 上传会话令牌
     * @return 断点续传会话视图
     */
    public FileUploadSessionVO getPersonalUploadSession(String uploadToken) {
        ExtFileAccessControlSupport.PersonalActor actor = accessControlSupport.requirePersonalActorWithPackageGate();
        return doGetUploadSession(uploadToken, actor.ownerTenantId(), actor.userId(), ExtFileBizScope.PERSONAL_DROP);
    }

    /**
     * 个人空间执行 {@code SERVER_PROXY} 原始二进制流分片代理上传。
     *
     * @param uploadToken         上传会话令牌
     * @param partNumber          1-based 分片序号
     * @param contentLengthHeader 请求声明长度
     * @param bodyStream          原始请求体流
     * @return 分片上传回执
     */
    public FileUploadPartVO uploadPersonalProxyPart(
            String uploadToken,
            int partNumber,
            long contentLengthHeader,
            InputStream bodyStream
    ) {
        ExtFileAccessControlSupport.PersonalActor actor = accessControlSupport.requirePersonalActorWithPackageGate();
        return doUploadProxyPart(
                uploadToken, partNumber, contentLengthHeader, bodyStream,
                actor.ownerTenantId(), actor.userId(), ExtFileBizScope.PERSONAL_DROP
        );
    }

    /**
     * 个人空间确认上传完成并落库 {@code PERSONAL_DROP} 档案。
     *
     * @param request 上传确认请求
     * @return 已入库的个人附件视图
     */
    public ExtFileVO confirmPersonalUpload(FileUploadConfirmRequest request) {
        ExtFileAccessControlSupport.PersonalActor actor = accessControlSupport.requirePersonalActorWithPackageGate();
        return doConfirmUpload(request, actor.ownerTenantId(), actor.userId(), ExtFileBizScope.PERSONAL_DROP);
    }

    /**
     * 个人空间主动中止上传会话。
     *
     * @param request 主动中止请求
     */
    public void abortPersonalUpload(FileUploadAbortRequest request) {
        ExtFileAccessControlSupport.PersonalActor actor = accessControlSupport.requirePersonalActorWithPackageGate();
        doAbortUpload(request, actor.ownerTenantId(), actor.userId(), ExtFileBizScope.PERSONAL_DROP);
    }

    // ==================== 核心上传状态机实现 ====================

    private FileUploadInitVO doInitUpload(
            FileUploadInitRequest request,
            Long tenantId,
            ExtFileUploadSupport.OperatorSnapshot operator,
            String bizScope,
            boolean allowFullLedgerDedup
    ) {
        // 1. 体积、安全白名单与可选 SHA-256 摘要格式前置校验
        Long fileSize = request != null ? request.getFileSize() : null;
        if (fileSize == null || fileSize < 1L || fileSize > extFileProperties.getMaxFileSize().toBytes()) {
            throw new BusinessException(
                    ExtFileResultCode.FILE_SIZE_INVALID,
                    "文件大小必须介于 1 字节与 " + extFileProperties.getMaxFileSize().toMegabytes() + "MB 之间"
            );
        }
        String declaredSha256 = normalizeOptionalSha256(request.getContentSha256());

        ExtFileSecurityGuard.ValidatedInitFile validated = securityGuard.validateInit(
                request.getOriginalName(),
                request.getContentType()
        );
        String accessLevel = ExtFileUploadSupport.normalizeAccessLevel(request.getAccessLevel());
        StorageOperations storage = requireStorageOperations();
        String storageType = resolveStorageType();
        String effectiveMode = ExtFileUploadSupport.resolveEffectiveUploadMode(
                extFileProperties,
                storageType,
                fileSize
        );
        String fileCategory = FileCategoryEnum.fromExtension(validated.fileExt()).getCode();

        // 2. 若携带内容摘要，在严格防 Hash-Oracle 作用域内尝试 storage.copy 一步复制秒传
        if (declaredSha256 != null) {
            FileUploadInitVO instantResult = tryInstantCopyUpload(
                    request, validated, accessLevel, tenantId, operator, bizScope,
                    allowFullLedgerDedup, storage, storageType, effectiveMode, fileCategory, fileSize, declaredSha256
            );
            if (instantResult != null) {
                return instantResult;
            }
        }

        // 3. 常规三态上传会话初始化与预签名签发
        String objectKey = ExtFileUploadSupport.generateObjectKey(accessLevel, tenantId, validated.fileExt());
        String uploadToken = UUID.randomUUID().toString().replace("-", "");

        long partSizeBytes;
        int totalParts;
        String chunkUploadId = null;
        String singleUploadUrl = null;
        Map<String, String> singleHeaders = Collections.emptyMap();
        List<FileUploadPartUrlVO> partUrls = Collections.emptyList();

        if (ExtFileUploadSupport.MODE_PRESIGNED_SINGLE.equals(effectiveMode)) {
            partSizeBytes = fileSize;
            totalParts = 1;
            try {
                PresignedUrl presigned = storage.getPresignedUploadUrl(
                        PresignedUploadRequest.builder()
                                .path(objectKey)
                                .duration(extFileProperties.getPresignedUploadTtl())
                                .contentType(validated.contentType())
                                .contentLength(fileSize)
                                .build()
                );
                singleUploadUrl = presigned.getUrl();
                singleHeaders = ExtFileUploadSupport.sanitizePresignedHeaders(presigned.getHeaders());
            } catch (StorageException ex) {
                throw new BusinessException(ExtFileResultCode.FILE_STORAGE_UNAVAILABLE, ex.getMsg(), ex);
            }
        } else if (ExtFileUploadSupport.MODE_PRESIGNED_MULTIPART.equals(effectiveMode)) {
            partSizeBytes = extFileProperties.getPartSize().toBytes();
            totalParts = calculateTotalParts(fileSize, partSizeBytes);
            try {
                chunkUploadId = storage.initiateChunkedUpload(objectKey);
                partUrls = presignPartRange(
                        storage, objectKey, chunkUploadId, totalParts,
                        Collections.emptySet(), extFileProperties.getPresignedUploadTtl()
                );
            } catch (RuntimeException ex) {
                abortChunkedQuietly(storage, chunkUploadId);
                if (ex instanceof StorageException storageEx) {
                    throw new BusinessException(ExtFileResultCode.FILE_STORAGE_UNAVAILABLE, storageEx.getMsg(), storageEx);
                }
                throw ex;
            }
        } else {
            partSizeBytes = extFileProperties.resolveEffectiveProxyPartSizeBytes();
            totalParts = calculateTotalParts(fileSize, partSizeBytes);
            if (totalParts > 1) {
                try {
                    chunkUploadId = storage.initiateChunkedUpload(objectKey);
                } catch (StorageException ex) {
                    throw new BusinessException(ExtFileResultCode.FILE_STORAGE_UNAVAILABLE, ex.getMsg(), ex);
                }
            }
        }

        FileUploadSession session = FileUploadSession.builder()
                .uploadToken(uploadToken)
                .tenantId(tenantId)
                .userId(operator.userId())
                .userName(operator.userName())
                .originalName(validated.originalName())
                .objectKey(objectKey)
                .storageType(storageType)
                .fileExt(validated.fileExt())
                .fileCategory(fileCategory)
                .contentType(validated.contentType())
                .fileSize(fileSize)
                .accessLevel(accessLevel)
                .uploadMode(effectiveMode)
                .partSize(partSizeBytes)
                .totalParts(totalParts)
                .chunkUploadId(chunkUploadId)
                .bizType(ExtFileContextSupport.trimToNull(request.getBizType()))
                .bizId(ExtFileContextSupport.trimToNull(request.getBizId()))
                .remark(ExtFileContextSupport.trimToNull(request.getRemark()))
                .bizScope(bizScope)
                .declaredSha256(declaredSha256)
                .build();

        try {
            sessionStore.create(session, extFileProperties.getSessionTtl());
        } catch (RuntimeException ex) {
            abortChunkedQuietly(storage, chunkUploadId);
            throw ex;
        }

        LocalDateTime expireAt = LocalDateTime.ofInstant(
                Instant.ofEpochMilli(session.getExpireAtEpochMs()),
                ExtFileAccessUrlSupport.SHANGHAI_ZONE
        );
        return FileUploadInitVO.builder()
                .uploadToken(uploadToken)
                .uploadMode(effectiveMode)
                .objectKey(objectKey)
                .partSize(partSizeBytes)
                .totalParts(totalParts)
                .uploadUrl(singleUploadUrl)
                .uploadHeaders(singleHeaders)
                .partUrls(partUrls)
                .expireAt(expireAt)
                .instantUploaded(Boolean.FALSE)
                .file(null)
                .build();
    }

    private FileUploadSessionVO doGetUploadSession(
            String uploadToken,
            Long tenantId,
            Long userId,
            String expectedBizScope
    ) {
        FileUploadSession session = requireOwnedUploadingSession(uploadToken, tenantId, userId, expectedBizScope);
        long nowMs = System.currentTimeMillis();
        long remainingMs = session.getExpireAtEpochMs() != null ? session.getExpireAtEpochMs() - nowMs : 0L;
        if (remainingMs <= 0L) {
            throw new BusinessException(ExtFileResultCode.UPLOAD_SESSION_INVALID);
        }

        // 续签预签名有效期绝不超过原会话剩余寿命，不延长 sessionTtl
        Duration renewTtl = Duration.ofMillis(
                Math.min(extFileProperties.getPresignedUploadTtl().toMillis(), remainingMs)
        );
        int totalParts = session.getTotalParts() != null ? session.getTotalParts() : 1;
        TreeSet<Integer> mergedUploadedParts = new TreeSet<>();
        if (session.getUploadedParts() != null) {
            for (Integer partNo : session.getUploadedParts()) {
                if (partNo != null && partNo >= 1 && partNo <= totalParts) {
                    mergedUploadedParts.add(partNo);
                }
            }
        }

        String renewedSingleUrl = null;
        Map<String, String> renewedSingleHeaders = Collections.emptyMap();
        List<FileUploadPartUrlVO> remainingPartUrls = Collections.emptyList();

        if (ExtFileUploadSupport.MODE_PRESIGNED_MULTIPART.equals(session.getUploadMode())) {
            StorageOperations storage = requireStorageOperations();
            try {
                List<StorageChunkPart> storageParts = storage.listUploadedChunks(session.getChunkUploadId());
                if (!CollectionUtils.isEmpty(storageParts)) {
                    for (StorageChunkPart part : storageParts) {
                        if (part != null && part.getChunkIndex() >= 1 && part.getChunkIndex() <= totalParts) {
                            mergedUploadedParts.add(part.getChunkIndex());
                        }
                    }
                }
                remainingPartUrls = presignPartRange(
                        storage,
                        session.getObjectKey(),
                        session.getChunkUploadId(),
                        totalParts,
                        mergedUploadedParts,
                        renewTtl
                );
            } catch (StorageException ex) {
                throw new BusinessException(ExtFileResultCode.FILE_STORAGE_UNAVAILABLE, ex.getMsg(), ex);
            }
        } else if (ExtFileUploadSupport.MODE_PRESIGNED_SINGLE.equals(session.getUploadMode())) {
            StorageOperations storage = requireStorageOperations();
            try {
                PresignedUrl presigned = storage.getPresignedUploadUrl(
                        PresignedUploadRequest.builder()
                                .path(session.getObjectKey())
                                .duration(renewTtl)
                                .contentType(session.getContentType())
                                .contentLength(session.getFileSize())
                                .build()
                );
                renewedSingleUrl = presigned.getUrl();
                renewedSingleHeaders = ExtFileUploadSupport.sanitizePresignedHeaders(presigned.getHeaders());
            } catch (StorageException ex) {
                throw new BusinessException(ExtFileResultCode.FILE_STORAGE_UNAVAILABLE, ex.getMsg(), ex);
            }
        }

        LocalDateTime expireAt = LocalDateTime.ofInstant(
                Instant.ofEpochMilli(session.getExpireAtEpochMs()),
                ExtFileAccessUrlSupport.SHANGHAI_ZONE
        );
        return FileUploadSessionVO.builder()
                .uploadToken(session.getUploadToken())
                .uploadMode(session.getUploadMode())
                .bizScope(ExtFileBizScope.normalizeOrDefault(session.getBizScope()))
                .objectKey(session.getObjectKey())
                .originalName(session.getOriginalName())
                .fileSize(session.getFileSize())
                .partSize(session.getPartSize())
                .totalParts(totalParts)
                .uploadedParts(List.copyOf(mergedUploadedParts))
                .uploadUrl(renewedSingleUrl)
                .uploadHeaders(renewedSingleHeaders)
                .remainingPartUrls(remainingPartUrls)
                .expireAt(expireAt)
                .build();
    }

    private FileUploadPartVO doUploadProxyPart(
            String uploadToken,
            int partNumber,
            long contentLengthHeader,
            InputStream bodyStream,
            Long tenantId,
            Long userId,
            String expectedBizScope
    ) {
        FileUploadSession session = requireOwnedUploadingSession(uploadToken, tenantId, userId, expectedBizScope);
        if (!ExtFileUploadSupport.MODE_SERVER_PROXY.equals(session.getUploadMode())) {
            throw new BusinessException(ExtFileResultCode.UPLOAD_SESSION_INVALID);
        }

        int totalParts = session.getTotalParts() != null ? session.getTotalParts() : 0;
        if (partNumber < 1 || partNumber > totalParts) {
            throw new BusinessException(ExtFileResultCode.UPLOAD_PART_INVALID, "上传分片序号越界: " + partNumber);
        }

        long expectedPartSize = computeExpectedPartSize(session, partNumber);
        if (contentLengthHeader >= 0L && contentLengthHeader != expectedPartSize) {
            throw new BusinessException(
                    ExtFileResultCode.UPLOAD_PART_INVALID,
                    "分片字节长度与声明不一致，预期: " + expectedPartSize
            );
        }

        StorageOperations storage = requireStorageOperations();
        ExactLengthInputStream boundedStream = new ExactLengthInputStream(bodyStream, expectedPartSize);
        try {
            if (totalParts == 1) {
                storage.upload(StorageUploadRequest.builder()
                        .path(session.getObjectKey())
                        .inputStream(boundedStream)
                        .contentType(session.getContentType())
                        .size(expectedPartSize)
                        .publicRead(false)
                        .overwrite(true)
                        .build());
            } else {
                storage.uploadChunk(session.getChunkUploadId(), partNumber, boundedStream, expectedPartSize);
            }
        } catch (RuntimeException ex) {
            BusinessException nested = findBusinessException(ex);
            if (nested != null) {
                throw nested;
            }
            if (ex instanceof StorageException storageEx) {
                throw new BusinessException(ExtFileResultCode.FILE_STORAGE_UNAVAILABLE, storageEx.getMsg(), storageEx);
            }
            throw ex;
        }

        sessionStore.markPartUploaded(uploadToken, partNumber, tenantId, userId);
        return FileUploadPartVO.builder()
                .uploadToken(uploadToken)
                .partNumber(partNumber)
                .partSize(expectedPartSize)
                .build();
    }

    private ExtFileVO doConfirmUpload(
            FileUploadConfirmRequest request,
            Long tenantId,
            Long userId,
            String expectedBizScope
    ) {
        // 0. 抢占前先行校验空间域归属，防止跨视角误消耗合法上传令牌
        requireOwnedUploadingSession(request.getUploadToken(), tenantId, userId, expectedBizScope);

        // 1. 原子抢占 CONFIRMING 状态并验证租户/操作人归属
        FileUploadSession session = sessionStore.tryAcquireConfirm(
                request.getUploadToken(),
                tenantId,
                userId
        );
        StorageOperations storage = requireStorageOperations();

        try {
            // 2. 多分片模式下触发存储侧主动列片合并（免除浏览器 ETag CORS 依赖）
            StorageObject mergedObj = null;
            if (session.getTotalParts() != null && session.getTotalParts() > 1) {
                mergedObj = storage.completeChunkedUpload(
                        session.getChunkUploadId(),
                        session.getObjectKey(),
                        session.getTotalParts()
                );
            }

            // 3. 核对存储层真实落盘字节与初始化声明一致
            StorageObject meta = storage.getMetadata(session.getObjectKey());
            if (meta == null || meta.getSize() == null || !Objects.equals(meta.getSize(), session.getFileSize())) {
                throw new BusinessException(
                        ExtFileResultCode.UPLOAD_CONFIRM_FAILED,
                        "对象实际落盘大小与初始化声明不一致"
                );
            }

            // 4. 区间读取前 8KB 头部字节执行魔数一致性与脚本伪装嗅探
            int rangeLen = (int) Math.min(meta.getSize(), ExtFileSecurityGuard.HEADER_SNIFF_BYTES);
            byte[] headerBytes = readObjectHeaderRange(storage, session.getObjectKey(), rangeLen);
            securityGuard.inspectHeaderBytes(session.getOriginalName(), headerBytes, session.getContentType());

            // 5. 分层服务端 SHA-256 验真：<= syncHashVerifyMaxSize 同步计算并核验声明摘要；超阈值提交后异步回填
            long syncThreshold = extFileProperties.getSyncHashVerifyMaxSize().toBytes();
            boolean shouldSyncVerify = meta.getSize() <= syncThreshold;
            String verifiedSha256 = null;
            if (shouldSyncVerify) {
                verifiedSha256 = computeSha256Hex(storage, session.getObjectKey());
                if (StringUtils.hasText(session.getDeclaredSha256())
                        && !session.getDeclaredSha256().equalsIgnoreCase(verifiedSha256)) {
                    throw new BusinessException(
                            ExtFileResultCode.UPLOAD_CONFIRM_FAILED,
                            "文件内容实际 SHA-256 与初始化声明不一致，已拒绝确认并清理对象"
                    );
                }
            }

            String etag = StringUtils.hasText(meta.getEtag())
                    ? meta.getEtag()
                    : (mergedObj != null ? mergedObj.getEtag() : null);
            String detectedType = StringUtils.hasText(meta.getContentType())
                    ? meta.getContentType()
                    : session.getContentType();

            ExtFile entity = new ExtFile();
            entity.setTenantId(session.getTenantId());
            entity.setOriginalName(session.getOriginalName());
            entity.setObjectKey(session.getObjectKey());
            entity.setStorageType(session.getStorageType());
            entity.setFileExt(session.getFileExt());
            entity.setFileCategory(session.getFileCategory());
            entity.setContentType(detectedType);
            entity.setFileSize(meta.getSize());
            entity.setAccessLevel(session.getAccessLevel());
            entity.setEtag(etag);
            entity.setContentSha256(verifiedSha256);
            entity.setBizScope(ExtFileBizScope.normalizeOrDefault(session.getBizScope()));
            entity.setUploadUserId(session.getUserId());
            entity.setUploadUserName(session.getUserName());
            entity.setBizType(session.getBizType());
            entity.setBizId(session.getBizId());
            entity.setRemark(session.getRemark());

            TenantContextHolder.runWithTenant(tenantId, () -> extFileMapper.insert(entity));
            sessionStore.markCompleted(session.getUploadToken());

            if (!shouldSyncVerify) {
                scheduleAsyncHashBackfill(storage, tenantId, entity.getId(), entity.getObjectKey());
            }
            return ExtFileService.toVO(entity);
        } catch (RuntimeException ex) {
            cleanupFailedConfirm(storage, session);
            if (ex instanceof StorageException storageEx) {
                throw new BusinessException(ExtFileResultCode.UPLOAD_CONFIRM_FAILED, storageEx.getMsg(), storageEx);
            }
            throw ex;
        }
    }

    private void doAbortUpload(
            FileUploadAbortRequest request,
            Long tenantId,
            Long userId,
            String expectedBizScope
    ) {
        requireOwnedUploadingSession(request.getUploadToken(), tenantId, userId, expectedBizScope);
        FileUploadSession session = sessionStore.tryAcquireAbort(
                request.getUploadToken(),
                tenantId,
                userId
        );
        StorageOperations storage = storageOperationsProvider.getIfAvailable();
        if (storage != null) {
            abortChunkedQuietly(storage, session.getChunkUploadId());
            deleteObjectQuietly(storage, session.getObjectKey());
        }
        sessionStore.delete(session.getUploadToken());
    }

    // ==================== 防 Hash-Oracle 作用域复制秒传与摘要验真 ====================

    private FileUploadInitVO tryInstantCopyUpload(
            FileUploadInitRequest request,
            ExtFileSecurityGuard.ValidatedInitFile validated,
            String accessLevel,
            Long tenantId,
            ExtFileUploadSupport.OperatorSnapshot operator,
            String bizScope,
            boolean allowFullLedgerDedup,
            StorageOperations storage,
            String storageType,
            String effectiveMode,
            String fileCategory,
            Long fileSize,
            String declaredSha256
    ) {
        ExtFile source = findVerifiedDedupSource(
                tenantId, operator.userId(), bizScope, allowFullLedgerDedup, declaredSha256, fileSize
        );
        if (source == null || !StringUtils.hasText(source.getObjectKey())) {
            return null;
        }

        String targetObjectKey = ExtFileUploadSupport.generateObjectKey(accessLevel, tenantId, validated.fileExt());
        boolean copied;
        try {
            copied = storage.copy(source.getObjectKey(), targetObjectKey);
        } catch (RuntimeException ex) {
            log.warn("秒传对象复制失败，将回退普通上传链路: sourceKey={}, targetKey={}",
                    source.getObjectKey(), targetObjectKey, ex);
            return null;
        }
        if (!copied) {
            return null;
        }

        try {
            // 严防借秒传将文本等源内容伪装成新扩展名（如 png）绕过魔数校验
            int rangeLen = (int) Math.min(fileSize, ExtFileSecurityGuard.HEADER_SNIFF_BYTES);
            byte[] headerBytes = readObjectHeaderRange(storage, targetObjectKey, rangeLen);
            securityGuard.inspectHeaderBytes(validated.originalName(), headerBytes, validated.contentType());

            ExtFile entity = new ExtFile();
            entity.setTenantId(tenantId);
            entity.setOriginalName(validated.originalName());
            entity.setObjectKey(targetObjectKey);
            entity.setStorageType(storageType);
            entity.setFileExt(validated.fileExt());
            entity.setFileCategory(fileCategory);
            entity.setContentType(validated.contentType());
            entity.setFileSize(fileSize);
            entity.setAccessLevel(accessLevel);
            entity.setEtag(source.getEtag());
            entity.setContentSha256(declaredSha256);
            entity.setBizScope(bizScope);
            entity.setUploadUserId(operator.userId());
            entity.setUploadUserName(operator.userName());
            entity.setBizType(ExtFileContextSupport.trimToNull(request.getBizType()));
            entity.setBizId(ExtFileContextSupport.trimToNull(request.getBizId()));
            entity.setRemark(ExtFileContextSupport.trimToNull(request.getRemark()));

            TenantContextHolder.runWithTenant(tenantId, () -> extFileMapper.insert(entity));
            return FileUploadInitVO.builder()
                    .uploadToken(null)
                    .uploadMode(effectiveMode)
                    .objectKey(targetObjectKey)
                    .partSize(fileSize)
                    .totalParts(1)
                    .uploadUrl(null)
                    .uploadHeaders(Collections.emptyMap())
                    .partUrls(Collections.emptyList())
                    .expireAt(null)
                    .instantUploaded(Boolean.TRUE)
                    .file(ExtFileService.toVO(entity))
                    .build();
        } catch (RuntimeException ex) {
            deleteObjectQuietly(storage, targetObjectKey);
            throw ex;
        }
    }

    private ExtFile findVerifiedDedupSource(
            Long tenantId,
            Long currentUserId,
            String bizScope,
            boolean allowFullLedgerDedup,
            String sha256Hex,
            Long fileSize
    ) {
        LambdaQueryWrapper<ExtFile> wrapper = Wrappers.<ExtFile>lambdaQuery()
                .select(ExtFile::getId, ExtFile::getObjectKey, ExtFile::getEtag, ExtFile::getFileExt)
                .eq(ExtFile::getTenantId, tenantId)
                .eq(ExtFile::getContentSha256, sha256Hex)
                .eq(ExtFile::getFileSize, fileSize);

        if (ExtFileBizScope.LEDGER.equals(bizScope) && allowFullLedgerDedup) {
            // 后台台账持有 ext:file:download 时放开同租户 LEDGER 全量匹配（兼顾本人/公开文件），仍严禁探测他人私有个人快传
            wrapper.and(w -> w.eq(ExtFile::getBizScope, ExtFileBizScope.LEDGER)
                    .or()
                    .eq(ExtFile::getUploadUserId, currentUserId)
                    .or()
                    .eq(ExtFile::getAccessLevel, FileAccessLevelEnum.PUBLIC.getCode()));
        } else {
            // 个人空间或无后台下载权限时，严限仅匹配本人上传或同租户 PUBLIC 文件，杜绝跨人 Hash-Oracle 窃密
            wrapper.and(w -> w.eq(ExtFile::getUploadUserId, currentUserId)
                    .or()
                    .eq(ExtFile::getAccessLevel, FileAccessLevelEnum.PUBLIC.getCode()));
        }
        wrapper.orderByDesc(ExtFile::getCreateTime).orderByDesc(ExtFile::getId).last("LIMIT 1");

        return TenantContextHolder.runWithTenant(tenantId, () -> extFileMapper.selectOne(wrapper));
    }

    private void scheduleAsyncHashBackfill(
            StorageOperations storage,
            Long tenantId,
            Long fileId,
            String objectKey
    ) {
        try {
            asyncHashExecutor.execute(() -> {
                try {
                    String computed = computeSha256Hex(storage, objectKey);
                    if (StringUtils.hasText(computed)) {
                        TenantContextHolder.runWithTenant(
                                tenantId,
                                () -> extFileMapper.updateContentSha256IfBlank(tenantId, fileId, computed)
                        );
                    }
                } catch (Throwable ex) {
                    log.warn("大文件异步回填 SHA-256 摘要失败（已忽略，不影响主流程）: tenantId={}, fileId={}, objectKey={}",
                            tenantId, fileId, objectKey, ex);
                }
            });
        } catch (RuntimeException ex) {
            log.warn("提交大文件异步 SHA-256 回填任务失败（已忽略）: tenantId={}, fileId={}", tenantId, fileId, ex);
        }
    }

    private String computeSha256Hex(StorageOperations storage, String objectKey) {
        try {
            String rawHash = storage.calculateHash(objectKey, HashAlgorithm.SHA256);
            if (!StringUtils.hasText(rawHash)) {
                throw new BusinessException(ExtFileResultCode.UPLOAD_CONFIRM_FAILED, "服务端未能计算对象 SHA-256 摘要");
            }
            String normalized = rawHash.trim().toLowerCase(Locale.ROOT);
            if (!SHA256_HEX_PATTERN.matcher(normalized).matches()) {
                throw new BusinessException(ExtFileResultCode.UPLOAD_CONFIRM_FAILED, "服务端计算的对象 SHA-256 格式异常");
            }
            return normalized;
        } catch (StorageException ex) {
            throw new BusinessException(ExtFileResultCode.UPLOAD_CONFIRM_FAILED, ex.getMsg(), ex);
        }
    }

    // ==================== 通用辅助方法 ====================

    private FileUploadSession requireOwnedUploadingSession(
            String uploadToken,
            Long tenantId,
            Long userId,
            String expectedBizScope
    ) {
        FileUploadSession session = sessionStore.get(uploadToken);
        String actualScope = session != null ? ExtFileBizScope.normalizeOrDefault(session.getBizScope()) : null;
        if (session == null
                || session.getStatus() != FileUploadSessionStatus.UPLOADING
                || !Objects.equals(session.getTenantId(), tenantId)
                || !Objects.equals(session.getUserId(), userId)
                || !Objects.equals(actualScope, expectedBizScope)) {
            throw new BusinessException(ExtFileResultCode.UPLOAD_SESSION_INVALID);
        }
        return session;
    }

    private List<FileUploadPartUrlVO> presignPartRange(
            StorageOperations storage,
            String objectKey,
            String chunkUploadId,
            int totalParts,
            Set<Integer> skipParts,
            Duration presignTtl
    ) {
        List<FileUploadPartUrlVO> partUrls = new ArrayList<>(Math.max(0, totalParts - skipParts.size()));
        for (int partNumber = 1; partNumber <= totalParts; partNumber++) {
            if (skipParts.contains(partNumber)) {
                continue;
            }
            PresignedUrl presigned = storage.getPresignedUploadPartUrl(
                    objectKey,
                    chunkUploadId,
                    partNumber,
                    presignTtl
            );
            partUrls.add(FileUploadPartUrlVO.builder()
                    .partNumber(partNumber)
                    .uploadUrl(presigned.getUrl())
                    .headers(ExtFileUploadSupport.sanitizePresignedHeaders(presigned.getHeaders()))
                    .build());
        }
        return partUrls;
    }

    private byte[] readObjectHeaderRange(StorageOperations storage, String objectKey, int length) {
        try (InputStream in = storage.download(objectKey, 0L, length);
             ByteArrayOutputStream out = new ByteArrayOutputStream(length)) {
            byte[] buffer = new byte[Math.min(READ_BUFFER_SIZE, Math.max(1, length))];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
                if (out.size() >= length) {
                    break;
                }
            }
            return out.toByteArray();
        } catch (IOException ex) {
            throw new BusinessException(ExtFileResultCode.UPLOAD_CONFIRM_FAILED, "读取对象头部魔数区间失败", ex);
        }
    }

    private void cleanupFailedConfirm(StorageOperations storage, FileUploadSession session) {
        if (storage != null) {
            abortChunkedQuietly(storage, session.getChunkUploadId());
            deleteObjectQuietly(storage, session.getObjectKey());
        }
        try {
            sessionStore.delete(session.getUploadToken());
        } catch (RuntimeException cleanupEx) {
            log.warn("confirm 失败后清理上传会话异常: uploadToken={}", session.getUploadToken(), cleanupEx);
        }
    }

    private static String normalizeOptionalSha256(String rawSha256) {
        if (!StringUtils.hasText(rawSha256)) {
            return null;
        }
        String normalized = rawSha256.trim().toLowerCase(Locale.ROOT);
        if (!SHA256_HEX_PATTERN.matcher(normalized).matches()) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "contentSha256 必须为 64 位十六进制 SHA-256 摘要");
        }
        return normalized;
    }

    private static ExecutorService createAsyncHashExecutor() {
        AtomicInteger seq = new AtomicInteger(1);
        ThreadFactory factory = runnable -> {
            Thread thread = new Thread(runnable, "ext-file-hash-backfill-" + seq.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        };
        return new ThreadPoolExecutor(
                1, 2, 60L, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(256),
                factory,
                new ThreadPoolExecutor.DiscardPolicy()
        );
    }

    private static void abortChunkedQuietly(StorageOperations storage, String chunkUploadId) {
        if (!StringUtils.hasText(chunkUploadId)) {
            return;
        }
        try {
            storage.abortChunkedUpload(chunkUploadId);
        } catch (RuntimeException ex) {
            log.warn("中止分片上传任务异常（已忽略）: chunkUploadId={}", chunkUploadId, ex);
        }
    }

    private static void deleteObjectQuietly(StorageOperations storage, String objectKey) {
        if (!StringUtils.hasText(objectKey)) {
            return;
        }
        try {
            storage.delete(objectKey);
        } catch (RuntimeException ex) {
            log.warn("清理存储对象异常（已忽略）: objectKey={}", objectKey, ex);
        }
    }

    private static int calculateTotalParts(long fileSize, long partSizeBytes) {
        return (int) ((fileSize + partSizeBytes - 1L) / partSizeBytes);
    }

    private static long computeExpectedPartSize(FileUploadSession session, int partNumber) {
        int totalParts = session.getTotalParts();
        long partSize = session.getPartSize();
        if (partNumber < totalParts) {
            return partSize;
        }
        return session.getFileSize() - partSize * (totalParts - 1L);
    }

    private static BusinessException findBusinessException(Throwable throwable) {
        Throwable cursor = throwable;
        while (cursor != null) {
            if (cursor instanceof BusinessException be) {
                return be;
            }
            cursor = cursor.getCause();
        }
        return null;
    }

    private StorageOperations requireStorageOperations() {
        StorageOperations storage = storageOperationsProvider.getIfAvailable();
        if (storage == null) {
            throw new BusinessException(ExtFileResultCode.FILE_STORAGE_UNAVAILABLE, "对象存储服务未启用");
        }
        return storage;
    }

    private String resolveStorageType() {
        StorageProperties props = storagePropertiesProvider != null ? storagePropertiesProvider.getIfAvailable() : null;
        return props != null && StringUtils.hasText(props.getType()) ? props.getType().trim().toLowerCase() : "s3";
    }
}
