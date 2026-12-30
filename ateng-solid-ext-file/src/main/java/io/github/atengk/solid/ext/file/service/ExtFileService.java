package io.github.atengk.solid.ext.file.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.mybatisplus.util.PageUtil;
import io.github.atengk.boot.storage.exception.StorageException;
import io.github.atengk.boot.storage.properties.StorageProperties;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.ext.file.entity.ExtFile;
import io.github.atengk.solid.ext.file.enums.ExtFileBizScope;
import io.github.atengk.solid.ext.file.enums.ExtFileResultCode;
import io.github.atengk.solid.ext.file.mapper.ExtFileMapper;
import io.github.atengk.solid.ext.file.properties.SolidExtFileProperties;
import io.github.atengk.solid.ext.file.request.FilePageQueryRequest;
import io.github.atengk.solid.ext.file.support.ExtFileAccessControlSupport;
import io.github.atengk.solid.ext.file.support.ExtFileAccessUrlSupport;
import io.github.atengk.solid.ext.file.support.ExtFileContextSupport;
import io.github.atengk.solid.ext.file.vo.ExtFileVO;
import io.github.atengk.solid.ext.file.vo.FileAccessUrlVO;
import io.github.atengk.solid.ext.file.vo.FileTextPreviewVO;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * 不可变附件台账与员工个人快传空间管理服务，提供分页检索、档案详情、访问链接签发、纯文本安全预览与事务提交后批量物理删除。
 *
 * @author Ateng
 * @since 2026-12-04
 */
@RequiredArgsConstructor
public class ExtFileService {

    private static final Set<String> TEXT_PREVIEW_EXTENSIONS = Set.of("txt", "csv", "md", "json");
    private static final int STREAM_BUFFER_SIZE = 4096;

    private final ExtFileMapper extFileMapper;
    private final SolidExtFileProperties extFileProperties;
    private final ExtFileAccessControlSupport accessControlSupport;
    private final ObjectProvider<StorageOperations> storageOperationsProvider;
    private final ObjectProvider<StorageProperties> storagePropertiesProvider;

    /**
     * 分页检索当前工作租户下的附件台账记录（列表不预签访问 URL，支持按 {@code bizScope} 区分后台台账与个人快传）。
     *
     * @param query 分页与筛选参数
     * @return 附件台账分页结果
     */
    public PageResult<ExtFileVO> pageFiles(FilePageQueryRequest query) {
        Long tenantId = requireTenantId();
        FilePageQueryRequest safeQuery = query != null ? query : new FilePageQueryRequest();
        ExtFileContextSupport.assertValidTimeRange(safeQuery.getBeginTime(), safeQuery.getEndTime());

        Page<ExtFile> pageRequest = PageUtil.toPage(
                safeQuery, ExtFile.class, true, ExtFileContextSupport.DEFAULT_MAX_PAGE_SIZE
        );

        String accessLevel = ExtFileContextSupport.trimUpperToNull(safeQuery.getAccessLevel());
        String fileCategory = ExtFileContextSupport.trimUpperToNull(safeQuery.getFileCategory());
        String bizScope = parseOptionalBizScope(safeQuery.getBizScope());

        LambdaQueryWrapper<ExtFile> wrapper = Wrappers.<ExtFile>lambdaQuery()
                .eq(ExtFile::getTenantId, tenantId)
                .eq(accessLevel != null, ExtFile::getAccessLevel, accessLevel)
                .eq(fileCategory != null, ExtFile::getFileCategory, fileCategory)
                .eq(bizScope != null, ExtFile::getBizScope, bizScope)
                .ge(safeQuery.getBeginTime() != null, ExtFile::getCreateTime, safeQuery.getBeginTime())
                .le(safeQuery.getEndTime() != null, ExtFile::getCreateTime, safeQuery.getEndTime());
        ExtFileContextSupport.applyContainsLike(wrapper, ExtFile::getOriginalName, safeQuery.getOriginalName());
        ExtFileContextSupport.applyContainsLike(wrapper, ExtFile::getBizType, safeQuery.getBizType());
        ExtFileContextSupport.applyContainsLike(wrapper, ExtFile::getUploadUserName, safeQuery.getUploadUserName());
        if (CollectionUtils.isEmpty(pageRequest.orders())) {
            wrapper.orderByDesc(ExtFile::getCreateTime).orderByDesc(ExtFile::getId);
        }

        Page<ExtFile> result = TenantContextHolder.runWithTenant(
                tenantId,
                () -> extFileMapper.selectPage(pageRequest, wrapper)
        );
        return ExtFileContextSupport.toPageResult(result, ExtFileService::toVO);
    }

    /**
     * 分页查询员工个人快传空间文件（强锁定归属租户 {@code ownerTenantId} 与本人上传记录，默认筛选 {@code PERSONAL_DROP}）。
     *
     * @param query 分页与筛选参数
     * @return 个人文件分页结果
     */
    public PageResult<ExtFileVO> pageMyFiles(FilePageQueryRequest query) {
        ExtFileAccessControlSupport.PersonalActor actor = accessControlSupport.requirePersonalActorWithPackageGate();
        FilePageQueryRequest safeQuery = query != null ? query : new FilePageQueryRequest();
        ExtFileContextSupport.assertValidTimeRange(safeQuery.getBeginTime(), safeQuery.getEndTime());

        Page<ExtFile> pageRequest = PageUtil.toPage(
                safeQuery, ExtFile.class, true, ExtFileContextSupport.DEFAULT_MAX_PAGE_SIZE
        );

        String accessLevel = ExtFileContextSupport.trimUpperToNull(safeQuery.getAccessLevel());
        String fileCategory = ExtFileContextSupport.trimUpperToNull(safeQuery.getFileCategory());
        String requestedScope = parseOptionalBizScope(safeQuery.getBizScope());
        String effectiveScope = requestedScope != null ? requestedScope : ExtFileBizScope.PERSONAL_DROP;

        LambdaQueryWrapper<ExtFile> wrapper = Wrappers.<ExtFile>lambdaQuery()
                .eq(ExtFile::getTenantId, actor.ownerTenantId())
                .eq(ExtFile::getUploadUserId, actor.userId())
                .eq(ExtFile::getBizScope, effectiveScope)
                .eq(accessLevel != null, ExtFile::getAccessLevel, accessLevel)
                .eq(fileCategory != null, ExtFile::getFileCategory, fileCategory)
                .ge(safeQuery.getBeginTime() != null, ExtFile::getCreateTime, safeQuery.getBeginTime())
                .le(safeQuery.getEndTime() != null, ExtFile::getCreateTime, safeQuery.getEndTime());
        ExtFileContextSupport.applyContainsLike(wrapper, ExtFile::getOriginalName, safeQuery.getOriginalName());
        ExtFileContextSupport.applyContainsLike(wrapper, ExtFile::getBizType, safeQuery.getBizType());
        if (CollectionUtils.isEmpty(pageRequest.orders())) {
            wrapper.orderByDesc(ExtFile::getCreateTime).orderByDesc(ExtFile::getId);
        }

        Page<ExtFile> result = TenantContextHolder.runWithTenant(
                actor.ownerTenantId(),
                () -> extFileMapper.selectPage(pageRequest, wrapper)
        );
        return ExtFileContextSupport.toPageResult(result, ExtFileService::toVO);
    }

    /**
     * 个人空间签发本人上传文件的访问或下载链接（强锁定归属租户 {@code ownerTenantId} 与本人上传记录）。
     *
     * @param id          附件主键
     * @param disposition 内容处置方式（{@code attachment} 或 {@code inline}）
     * @return 访问链接视图
     */
    public FileAccessUrlVO getMyAccessUrl(Long id, String disposition) {
        String normalizedDisposition = ExtFileAccessUrlSupport.normalizeDisposition(disposition);
        ExtFileAccessControlSupport.PersonalActor actor = accessControlSupport.requirePersonalActorWithPackageGate();
        ExtFile entity = requireFileInTenant(actor.ownerTenantId(), id);
        if (!Objects.equals(entity.getUploadUserId(), actor.userId())) {
            throw new BusinessException(
                    ExtFileResultCode.FILE_PERSONAL_SCOPE_FORBIDDEN,
                    "无权访问其他用户上传的文件"
            );
        }
        StorageOperations storage = requireStorageOperations();
        return ExtFileAccessUrlSupport.resolveAccessUrl(
                entity,
                normalizedDisposition,
                extFileProperties,
                storage,
                storagePropertiesProvider.getIfAvailable()
        );
    }

    /**
     * 个人空间批量删除本人上传的 {@code PERSONAL_DROP} 文件（严禁删除他人文件或本人后台 {@code LEDGER} 文件，越权整批拒绝抛 {@code 110016}）。
     *
     * @param ids 逗号分隔的附件主键列表
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteMyFiles(String ids) {
        ExtFileAccessControlSupport.PersonalActor actor = accessControlSupport.requirePersonalActorWithPackageGate();
        Long ownerTenantId = actor.ownerTenantId();
        List<Long> idList = ExtFileContextSupport.parseBatchDeleteIds(
                ids,
                extFileProperties.getBatchDeleteMaxSize()
        );

        List<ExtFile> matched = TenantContextHolder.runWithTenant(ownerTenantId, () -> extFileMapper.selectList(
                Wrappers.<ExtFile>lambdaQuery()
                        .select(ExtFile::getId, ExtFile::getObjectKey, ExtFile::getUploadUserId, ExtFile::getBizScope)
                        .eq(ExtFile::getTenantId, ownerTenantId)
                        .in(ExtFile::getId, idList)
        ));
        if (matched == null || matched.size() != idList.size()) {
            throw new BusinessException(
                    ExtFileResultCode.FILE_NOT_FOUND,
                    "存在不存在或不属于当前归属租户的文件记录，已拒绝整批删除"
            );
        }
        for (ExtFile item : matched) {
            String scope = ExtFileBizScope.normalizeOrDefault(item.getBizScope());
            if (!Objects.equals(item.getUploadUserId(), actor.userId())
                    || !ExtFileBizScope.PERSONAL_DROP.equals(scope)) {
                throw new BusinessException(
                        ExtFileResultCode.FILE_PERSONAL_SCOPE_FORBIDDEN,
                        "个人空间仅允许删除本人上传的个人快传（PERSONAL_DROP）文件"
                );
            }
        }

        int affected = TenantContextHolder.runWithTenant(ownerTenantId, () -> extFileMapper.delete(
                Wrappers.<ExtFile>lambdaQuery()
                        .eq(ExtFile::getTenantId, ownerTenantId)
                        .eq(ExtFile::getUploadUserId, actor.userId())
                        .eq(ExtFile::getBizScope, ExtFileBizScope.PERSONAL_DROP)
                        .in(ExtFile::getId, idList)
        ));
        if (affected != idList.size()) {
            throw new BusinessException(ExtFileResultCode.FILE_NOT_FOUND, "文件记录状态已变更，批量删除失败");
        }

        List<String> objectKeys = matched.stream()
                .map(ExtFile::getObjectKey)
                .filter(StringUtils::hasText)
                .distinct()
                .toList();
        StorageOperations storage = storageOperationsProvider.getIfAvailable();
        if (storage != null && !objectKeys.isEmpty()) {
            storage.deleteBatchAfterCommit(objectKeys);
        }
    }

    /**
     * 查询当前工作租户下的单条附件台账详情。
     *
     * @param id 附件主键
     * @return 附件档案视图
     */
    public ExtFileVO getFileDetail(Long id) {
        Long tenantId = requireTenantId();
        return toVO(requireFileInTenant(tenantId, id));
    }

    /**
     * 签发指定附件的访问或下载链接（遵守私有严格预签名与公开直链降级规则）。
     *
     * @param id          附件主键
     * @param disposition 内容处置方式（{@code attachment} 或 {@code inline}）
     * @return 访问链接视图
     */
    public FileAccessUrlVO getAccessUrl(Long id, String disposition) {
        String normalizedDisposition = ExtFileAccessUrlSupport.normalizeDisposition(disposition);
        Long tenantId = requireTenantId();
        ExtFile entity = requireFileInTenant(tenantId, id);
        StorageOperations storage = requireStorageOperations();
        return ExtFileAccessUrlSupport.resolveAccessUrl(
                entity,
                normalizedDisposition,
                extFileProperties,
                storage,
                storagePropertiesProvider.getIfAvailable()
        );
    }

    /**
     * 安全读取受控纯文本附件内容用于前端转义预览（仅允许 txt/csv/md/json 且不超过配置阈值）。
     *
     * @param id 附件主键
     * @return UTF-8 纯文本预览响应
     */
    public FileTextPreviewVO previewText(Long id) {
        Long tenantId = requireTenantId();
        ExtFile entity = requireFileInTenant(tenantId, id);

        String normalizedExt = entity.getFileExt() != null
                ? entity.getFileExt().trim().toLowerCase(Locale.ROOT)
                : "";
        long maxBytes = extFileProperties.getTextPreviewMaxSize().toBytes();
        if (!TEXT_PREVIEW_EXTENSIONS.contains(normalizedExt)
                || entity.getFileSize() == null
                || entity.getFileSize() <= 0
                || entity.getFileSize() > maxBytes) {
            throw new BusinessException(
                    ExtFileResultCode.FILE_PREVIEW_NOT_SUPPORTED,
                    "仅支持 " + extFileProperties.getTextPreviewMaxSize().toMegabytes() + "MB 以内的 txt、csv、md、json 纯文本预览"
            );
        }

        StorageOperations storage = requireStorageOperations();
        byte[] contentBytes = readBoundedTextBytes(storage, entity.getObjectKey(), maxBytes);
        return FileTextPreviewVO.builder()
                .id(entity.getId())
                .originalName(entity.getOriginalName())
                .fileExt(normalizedExt)
                .contentType(entity.getContentType())
                .fileSize(entity.getFileSize())
                .charset(StandardCharsets.UTF_8.name())
                .content(new String(contentBytes, StandardCharsets.UTF_8))
                .build();
    }

    /**
     * 批量逻辑删除当前租户下的附件记录，并在数据库事务提交后异步清理底层对象存储实体。
     * 只要包含无效或跨租户主键即整批快速拒绝。
     *
     * @param ids 逗号分隔的附件主键列表
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteFiles(String ids) {
        Long tenantId = requireTenantId();
        List<Long> idList = ExtFileContextSupport.parseBatchDeleteIds(
                ids,
                extFileProperties.getBatchDeleteMaxSize()
        );

        List<ExtFile> matched = TenantContextHolder.runWithTenant(tenantId, () -> extFileMapper.selectList(
                Wrappers.<ExtFile>lambdaQuery()
                        .select(ExtFile::getId, ExtFile::getObjectKey)
                        .eq(ExtFile::getTenantId, tenantId)
                        .in(ExtFile::getId, idList)
        ));
        if (matched == null || matched.size() != idList.size()) {
            throw new BusinessException(
                    ExtFileResultCode.FILE_NOT_FOUND,
                    "存在不存在或不属于当前租户的文件记录，已拒绝整批删除"
            );
        }

        int affected = TenantContextHolder.runWithTenant(tenantId, () -> extFileMapper.delete(
                Wrappers.<ExtFile>lambdaQuery()
                        .eq(ExtFile::getTenantId, tenantId)
                        .in(ExtFile::getId, idList)
        ));
        if (affected != idList.size()) {
            throw new BusinessException(
                    ExtFileResultCode.FILE_NOT_FOUND,
                    "文件记录状态已变更，批量删除失败"
            );
        }

        List<String> objectKeys = matched.stream()
                .map(ExtFile::getObjectKey)
                .filter(StringUtils::hasText)
                .distinct()
                .toList();
        StorageOperations storage = storageOperationsProvider.getIfAvailable();
        if (storage != null && !objectKeys.isEmpty()) {
            storage.deleteBatchAfterCommit(objectKeys);
        }
    }

    /**
     * 将持久层实体映射为管理端对外视图对象。
     *
     * @param entity 附件台账实体
     * @return 附件视图对象
     */
    public static ExtFileVO toVO(ExtFile entity) {
        if (entity == null) {
            return null;
        }
        return ExtFileVO.builder()
                .id(entity.getId())
                .tenantId(entity.getTenantId())
                .originalName(entity.getOriginalName())
                .objectKey(entity.getObjectKey())
                .storageType(entity.getStorageType())
                .fileExt(entity.getFileExt())
                .fileCategory(entity.getFileCategory())
                .contentType(entity.getContentType())
                .fileSize(entity.getFileSize())
                .accessLevel(entity.getAccessLevel())
                .etag(entity.getEtag())
                .contentSha256(entity.getContentSha256())
                .bizScope(ExtFileBizScope.normalizeOrDefault(entity.getBizScope()))
                .uploadUserId(entity.getUploadUserId())
                .uploadUserName(entity.getUploadUserName())
                .bizType(entity.getBizType())
                .bizId(entity.getBizId())
                .remark(entity.getRemark())
                .createTime(entity.getCreateTime())
                .build();
    }

    private Long requireTenantId() {
        return accessControlSupport.requireEffectiveTenantIdWithPackageGate();
    }

    private static String parseOptionalBizScope(String rawScope) {
        try {
            return ExtFileBizScope.normalizeNullable(rawScope);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, ex.getMessage(), ex);
        }
    }

    private ExtFile requireFileInTenant(Long tenantId, Long id) {
        if (id == null || id <= 0L) {
            throw new BusinessException(ExtFileResultCode.FILE_NOT_FOUND);
        }
        ExtFile entity = TenantContextHolder.runWithTenant(tenantId, () -> extFileMapper.selectOne(
                Wrappers.<ExtFile>lambdaQuery()
                        .eq(ExtFile::getTenantId, tenantId)
                        .eq(ExtFile::getId, id)
        ));
        if (entity == null) {
            throw new BusinessException(ExtFileResultCode.FILE_NOT_FOUND);
        }
        return entity;
    }

    private StorageOperations requireStorageOperations() {
        StorageOperations storage = storageOperationsProvider.getIfAvailable();
        if (storage == null) {
            throw new BusinessException(ExtFileResultCode.FILE_STORAGE_UNAVAILABLE, "对象存储服务未启用");
        }
        return storage;
    }

    private static byte[] readBoundedTextBytes(StorageOperations storage, String objectKey, long maxBytes) {
        try (InputStream in = storage.download(objectKey);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[STREAM_BUFFER_SIZE];
            long total = 0L;
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > maxBytes) {
                    throw new BusinessException(
                            ExtFileResultCode.FILE_PREVIEW_NOT_SUPPORTED,
                            "纯文本文件实际内容超出预览大小上限"
                    );
                }
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        } catch (StorageException ex) {
            throw new BusinessException(ExtFileResultCode.FILE_STORAGE_UNAVAILABLE, ex.getMsg(), ex);
        } catch (IOException ex) {
            throw new BusinessException(ExtFileResultCode.FILE_STORAGE_UNAVAILABLE, "读取纯文本文件流失败", ex);
        }
    }
}
