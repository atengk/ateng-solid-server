package io.github.atengk.solid.ext.document.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.storage.exception.StorageException;
import io.github.atengk.boot.storage.model.StorageUploadRequest;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.document.entity.ExtDocSeal;
import io.github.atengk.solid.ext.document.enums.DocumentSealScope;
import io.github.atengk.solid.ext.document.enums.ExtDocumentResultCode;
import io.github.atengk.solid.ext.document.mapper.ExtDocSealMapper;
import io.github.atengk.solid.ext.document.request.DocSealPageQuery;
import io.github.atengk.solid.ext.document.request.DocSealUpdateRequest;
import io.github.atengk.solid.ext.document.request.DocStatusUpdateRequest;
import io.github.atengk.solid.ext.document.support.DocumentContextSupport;
import io.github.atengk.solid.ext.document.support.DocumentObjectKeySupport;
import io.github.atengk.solid.ext.document.support.DocumentOperatorContext;
import io.github.atengk.solid.ext.document.support.DocumentSecurityGuard;
import io.github.atengk.solid.ext.document.vo.DocSealOptionVO;
import io.github.atengk.solid.ext.document.vo.DocSealPageItemVO;
import io.github.atengk.solid.system.api.dto.ActorExecutionCheckDTO;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * 双域视觉印章素材引擎与绝对隐私隔离服务。
 * <p>
 * 强制隔离租户公章（{@code TENANT_PUBLIC}，{@code owner_user_id = 0}）与个人签名章（{@code PERSONAL}，
 * {@code owner_user_id = currentUserId}）：任何租户管理员及平台超管均严禁检索、查看图像、修改或代用他人个人印章；
 * 仅提供视觉排版盖章用途，不涉及法定 CA/PKCS#7 数字签名。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RequiredArgsConstructor
public class DocSealService {

    private static final String PERM_SEAL_PERSONAL = "ext:document:seal:personal";
    private static final String PERM_SEAL_MANAGE = "ext:document:seal:manage";
    private static final BigDecimal DEFAULT_SEAL_SIZE_PT = new BigDecimal("119.00");
    private static final BigDecimal MIN_SEAL_SIZE_PT = new BigDecimal("10.00");
    private static final BigDecimal MAX_SEAL_SIZE_PT = new BigDecimal("800.00");

    private final ExtDocSealMapper sealMapper;
    private final DocumentSecurityGuard securityGuard;
    private final ObjectProvider<StorageOperations> storageOperationsProvider;
    private final ObjectProvider<RemotePermissionService> remotePermissionServiceProvider;

    /**
     * 分页查询当前操作人在目标租户下可见的视觉印章（严格仅返回本租户公章与本人个人印章）。
     *
     * @param query    分页与筛选参数
     * @param operator 当前操作人上下文
     * @return 标准分页结果
     */
    public PageResult<DocSealPageItemVO> pageSeals(DocSealPageQuery query, DocumentOperatorContext operator) {
        DocSealPageQuery safeQuery = query != null ? query : new DocSealPageQuery();
        long current = Math.max(1L, safeQuery.getCurrent());
        long size = Math.min(100L, Math.max(1L, safeQuery.getSize()));
        Long workTenantId = operator.workTenantId();
        Long currentUserId = operator.userId();

        LambdaQueryWrapper<ExtDocSeal> wrapper = Wrappers.lambdaQuery();
        wrapper.eq(ExtDocSeal::getTenantId, workTenantId);

        String rawScope = DocumentContextSupport.trimToNull(safeQuery.getSealScope());
        if (rawScope != null) {
            DocumentSealScope scope = DocumentContextSupport.parseSealScopeStrict(rawScope);
            applySingleScopeFilter(wrapper, scope, currentUserId);
        } else {
            wrapper.and(w -> w.eq(ExtDocSeal::getSealScope, DocumentSealScope.TENANT_PUBLIC.name())
                    .eq(ExtDocSeal::getOwnerUserId, 0L)
                    .or(p -> p.eq(ExtDocSeal::getSealScope, DocumentSealScope.PERSONAL.name())
                            .eq(ExtDocSeal::getOwnerUserId, currentUserId)));
        }

        DocumentContextSupport.applyContainsLike(wrapper, ExtDocSeal::getSealCode, safeQuery.getSealCode());
        DocumentContextSupport.applyContainsLike(wrapper, ExtDocSeal::getSealName, safeQuery.getSealName());
        if (safeQuery.getStatus() != null) {
            wrapper.eq(ExtDocSeal::getStatus, safeQuery.getStatus());
        }
        wrapper.orderByDesc(ExtDocSeal::getSealScope)
                .orderByDesc(ExtDocSeal::getUpdateTime)
                .orderByDesc(ExtDocSeal::getId);

        Page<ExtDocSeal> page = TenantContextHolder.runWithTenant(
                workTenantId,
                () -> sealMapper.selectPage(new Page<>(current, size), wrapper)
        );
        if (CollectionUtils.isEmpty(page.getRecords())) {
            return PageResult.empty(current, size);
        }
        boolean canManagePublic = hasPermission(operator, PERM_SEAL_MANAGE);
        boolean canManagePersonal = hasPermission(operator, PERM_SEAL_PERSONAL);
        return DocumentContextSupport.toPageResult(
                page,
                entity -> toPageItemVO(entity, currentUserId, canManagePublic, canManagePersonal)
        );
    }

    /**
     * 查询套打或盖章抽屉可用启用态印章下拉选项（本租户公章 + 本人个人印章，屏蔽他人个人印章）。
     *
     * @param operator 当前操作人上下文
     * @return 可用视觉印章选项列表
     */
    public List<DocSealOptionVO> listAvailableSeals(DocumentOperatorContext operator) {
        Long workTenantId = operator.workTenantId();
        Long currentUserId = operator.userId();
        LambdaQueryWrapper<ExtDocSeal> wrapper = Wrappers.lambdaQuery();
        wrapper.eq(ExtDocSeal::getTenantId, workTenantId)
                .eq(ExtDocSeal::getStatus, 0)
                .and(w -> w.eq(ExtDocSeal::getSealScope, DocumentSealScope.TENANT_PUBLIC.name())
                        .eq(ExtDocSeal::getOwnerUserId, 0L)
                        .or(p -> p.eq(ExtDocSeal::getSealScope, DocumentSealScope.PERSONAL.name())
                                .eq(ExtDocSeal::getOwnerUserId, currentUserId)))
                .orderByAsc(ExtDocSeal::getSealScope)
                .orderByAsc(ExtDocSeal::getSealName)
                .orderByAsc(ExtDocSeal::getId);

        List<ExtDocSeal> list = TenantContextHolder.runWithTenant(workTenantId, () -> sealMapper.selectList(wrapper));
        if (CollectionUtils.isEmpty(list)) {
            return Collections.emptyList();
        }
        return list.stream().map(DocSealService::toOptionVO).toList();
    }

    /**
     * 获取同源鉴权印章原始图像字节流（对非本人 {@code PERSONAL} 印章无条件阻断并返回 {@code 124010}）。
     *
     * @param id       印章主键
     * @param operator 当前操作人上下文
     * @return 图像内容类型、安全文件名与字节载荷
     */
    public SealImageContent loadSealImage(Long id, DocumentOperatorContext operator) {
        ExtDocSeal entity = requireSealInTenantAndCheckOwner(id, operator);
        StorageOperations storage = requireStorageOperations();
        try (InputStream in = storage.download(entity.getObjectKey())) {
            byte[] bytes = in.readAllBytes();
            if (bytes.length == 0) {
                throw new BusinessException(ExtDocumentResultCode.DOC_SEAL_NOT_FOUND, "印章图片内容为空");
            }
            String ext = "image/webp".equalsIgnoreCase(entity.getContentType()) ? ".webp" : ".png";
            return new SealImageContent(entity.getContentType(), entity.getSealCode() + ext, bytes);
        } catch (StorageException | IOException ex) {
            throw new BusinessException(ExtDocumentResultCode.DOC_SEAL_NOT_FOUND, "读取视觉印章图片失败", ex);
        }
    }

    /**
     * Multipart 上传新增视觉印章（强校验 {@code <= 2MB} {@code PNG}/{@code WEBP}、拦截 SVG/HTML 伪装与作用域隔离）。
     *
     * @param fileBytes           印章图片字节数组
     * @param originalFilename    原始文件名
     * @param declaredContentType 客户端声明 MIME 类型
     * @param sealCode            印章编码（不可变）
     * @param sealName            印章名称
     * @param rawSealScope        作用域（TENANT_PUBLIC / PERSONAL）
     * @param defaultWidthPt      PDF 默认盖章宽度（pt，可空回退 119.00）
     * @param defaultHeightPt     PDF 默认盖章高度（pt，可空回退 119.00）
     * @param remark              备注说明
     * @param operator            当前操作人上下文
     * @return 新建印章视图
     */
    @Transactional(rollbackFor = Exception.class)
    public DocSealPageItemVO createSeal(
            byte[] fileBytes,
            String originalFilename,
            String declaredContentType,
            String sealCode,
            String sealName,
            String rawSealScope,
            BigDecimal defaultWidthPt,
            BigDecimal defaultHeightPt,
            String remark,
            DocumentOperatorContext operator
    ) {
        Long workTenantId = operator.workTenantId();
        DocumentSealScope scope = DocumentContextSupport.parseSealScopeStrict(rawSealScope);
        assertScopeWritePermission(scope, operator);

        String safeCode = DocumentContextSupport.requireValidCode(sealCode, "印章编码");
        String safeName = requireNonBlankName(sealName);
        BigDecimal widthPt = normalizePt(defaultWidthPt, "默认盖章宽度");
        BigDecimal heightPt = normalizePt(defaultHeightPt, "默认盖章高度");

        DocumentSecurityGuard.ValidatedSealImage validatedImage = securityGuard.validateSealFile(
                fileBytes, originalFilename, declaredContentType
        );

        Long ownerUserId = scope == DocumentSealScope.TENANT_PUBLIC ? 0L : operator.userId();
        Long existsCount = TenantContextHolder.runWithTenant(workTenantId, () -> sealMapper.selectCount(
                Wrappers.<ExtDocSeal>lambdaQuery()
                        .eq(ExtDocSeal::getTenantId, workTenantId)
                        .eq(ExtDocSeal::getSealScope, scope.name())
                        .eq(ExtDocSeal::getOwnerUserId, ownerUserId)
                        .eq(ExtDocSeal::getSealCode, safeCode)
        ));
        if (existsCount != null && existsCount > 0L) {
            throw new BusinessException(ExtDocumentResultCode.DOC_SEAL_CODE_EXISTS);
        }

        String objectKey = DocumentObjectKeySupport.sealKey(
                workTenantId, LocalDate.now(), validatedImage.canonicalExtension()
        );
        StorageOperations storage = requireStorageOperations();
        try {
            StorageUploadRequest uploadReq = StorageUploadRequest.builder()
                    .path(objectKey)
                    .inputStream(new ByteArrayInputStream(fileBytes))
                    .contentType(validatedImage.canonicalContentType())
                    .size(validatedImage.fileSize())
                    .overwrite(true)
                    .build();
            storage.uploadWithRollbackDelete(uploadReq);
        } catch (StorageException ex) {
            throw new BusinessException(ExtDocumentResultCode.DOC_SEAL_FILE_INVALID, "上传视觉印章图片失败", ex);
        }

        ExtDocSeal entity = new ExtDocSeal();
        entity.setTenantId(workTenantId);
        entity.setSealCode(safeCode);
        entity.setSealName(safeName);
        entity.setSealScope(scope.name());
        entity.setOwnerUserId(ownerUserId);
        entity.setObjectKey(objectKey);
        entity.setContentType(validatedImage.canonicalContentType());
        entity.setFileSize(validatedImage.fileSize());
        entity.setImageWidth(validatedImage.imageWidth());
        entity.setImageHeight(validatedImage.imageHeight());
        entity.setFileSha256(validatedImage.sha256());
        entity.setDefaultWidthPt(widthPt);
        entity.setDefaultHeightPt(heightPt);
        entity.setStatus(0);
        entity.setRemark(DocumentContextSupport.trimToNull(remark));

        try {
            TenantContextHolder.runWithTenant(workTenantId, () -> sealMapper.insert(entity));
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(ExtDocumentResultCode.DOC_SEAL_CODE_EXISTS, ex);
        }
        return toPageItemVO(entity, operator.userId(), true, true);
    }

    /**
     * 更新视觉印章显示名称、默认磅值尺寸及备注（严格阻止越权编辑他人个人印章）。
     *
     * @param id       印章主键
     * @param request  更新请求体
     * @param operator 当前操作人上下文
     * @return 更新后的印章视图
     */
    @Transactional(rollbackFor = Exception.class)
    public DocSealPageItemVO updateSeal(Long id, DocSealUpdateRequest request, DocumentOperatorContext operator) {
        ExtDocSeal entity = requireWritableSeal(id, operator);
        if (request.getVersion() != null && !Objects.equals(entity.getVersion(), request.getVersion())) {
            throw new BusinessException(CommonResultCode.CONFLICT, "视觉印章已被其他操作修改，请刷新后重试");
        }
        entity.setSealName(requireNonBlankName(request.getSealName()));
        if (request.getDefaultWidthPt() != null) {
            entity.setDefaultWidthPt(normalizePt(request.getDefaultWidthPt(), "默认盖章宽度"));
        }
        if (request.getDefaultHeightPt() != null) {
            entity.setDefaultHeightPt(normalizePt(request.getDefaultHeightPt(), "默认盖章高度"));
        }
        entity.setRemark(DocumentContextSupport.trimToNull(request.getRemark()));

        int affected = TenantContextHolder.runWithTenant(operator.workTenantId(), () -> sealMapper.updateById(entity));
        if (affected == 0) {
            throw new BusinessException(CommonResultCode.CONFLICT, "视觉印章已被其他操作修改，请刷新后重试");
        }
        return toPageItemVO(entity, operator.userId(), true, true);
    }

    /**
     * 切换视觉印章启用/停用状态（严格阻止越权操作他人个人印章）。
     *
     * @param id       印章主键
     * @param request  目标状态参数
     * @param operator 当前操作人上下文
     * @return 更新后的印章视图
     */
    @Transactional(rollbackFor = Exception.class)
    public DocSealPageItemVO updateSealStatus(
            Long id,
            DocStatusUpdateRequest request,
            DocumentOperatorContext operator
    ) {
        ExtDocSeal entity = requireWritableSeal(id, operator);
        int targetStatus = request.resolveStatus();
        if (!Objects.equals(entity.getStatus(), targetStatus)) {
            entity.setStatus(targetStatus);
            int affected = TenantContextHolder.runWithTenant(
                    operator.workTenantId(), () -> sealMapper.updateById(entity)
            );
            if (affected == 0) {
                throw new BusinessException(CommonResultCode.CONFLICT, "视觉印章状态已被其他操作修改，请刷新后重试");
            }
        }
        return toPageItemVO(entity, operator.userId(), true, true);
    }

    /**
     * 批量软删除视觉印章并清理对象存储图片资产（严禁删除他人个人印章，违者整批拦截返回 {@code 124010}）。
     *
     * @param rawIds   逗号分隔的印章主键列表
     * @param operator 当前操作人上下文
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteSeals(String rawIds, DocumentOperatorContext operator) {
        Long workTenantId = operator.workTenantId();
        List<Long> ids = DocumentContextSupport.parseIds(rawIds, "印章 ID");
        List<ExtDocSeal> targets = new ArrayList<>(ids.size());

        for (Long id : ids) {
            targets.add(requireWritableSeal(id, operator));
        }

        List<String> objectKeys = new ArrayList<>(targets.size());
        for (ExtDocSeal target : targets) {
            TenantContextHolder.runWithTenant(workTenantId, () -> sealMapper.deleteById(target.getId()));
            if (StringUtils.hasText(target.getObjectKey())) {
                objectKeys.add(target.getObjectKey());
            }
        }

        StorageOperations storage = storageOperationsProvider != null ? storageOperationsProvider.getIfAvailable() : null;
        if (storage != null && !objectKeys.isEmpty()) {
            safeDeleteBatchAfterCommit(storage, objectKeys.stream().distinct().toList());
        }
    }

    /**
     * 响应系统用户批量删除事件：逻辑删除被删用户在目标租户下的全部 {@code PERSONAL} 个人印章并在事务提交后清图。
     *
     * @param tenantId 目标租户主键
     * @param userIds  已删除的用户主键集合
     */
    @Transactional(rollbackFor = Exception.class)
    public void cleanupPersonalSealsForDeletedUsers(Long tenantId, List<Long> userIds) {
        if (CollectionUtils.isEmpty(userIds)) {
            return;
        }
        List<Long> validUserIds = userIds.stream()
                .filter(id -> id != null && id > 0L)
                .distinct()
                .toList();
        if (validUserIds.isEmpty()) {
            return;
        }
        long effectiveTenantId = tenantId != null ? tenantId : SolidConstants.PLATFORM_TENANT_ID;
        List<ExtDocSeal> personalSeals = TenantContextHolder.runWithTenant(effectiveTenantId, () -> sealMapper.selectList(
                Wrappers.<ExtDocSeal>lambdaQuery()
                        .eq(ExtDocSeal::getTenantId, effectiveTenantId)
                        .eq(ExtDocSeal::getSealScope, DocumentSealScope.PERSONAL.name())
                        .in(ExtDocSeal::getOwnerUserId, validUserIds)
        ));
        if (CollectionUtils.isEmpty(personalSeals)) {
            return;
        }

        TenantContextHolder.runWithTenant(effectiveTenantId, () -> sealMapper.delete(
                Wrappers.<ExtDocSeal>lambdaQuery()
                        .eq(ExtDocSeal::getTenantId, effectiveTenantId)
                        .eq(ExtDocSeal::getSealScope, DocumentSealScope.PERSONAL.name())
                        .in(ExtDocSeal::getOwnerUserId, validUserIds)
        ));

        StorageOperations storage = storageOperationsProvider != null ? storageOperationsProvider.getIfAvailable() : null;
        if (storage != null) {
            List<String> objectKeys = personalSeals.stream()
                    .map(ExtDocSeal::getObjectKey)
                    .filter(StringUtils::hasText)
                    .distinct()
                    .toList();
            if (!objectKeys.isEmpty()) {
                safeDeleteBatchAfterCommit(storage, objectKeys);
            }
        }
    }

    private ExtDocSeal requireSealInTenantAndCheckOwner(Long id, DocumentOperatorContext operator) {
        if (id == null || id <= 0L) {
            throw new BusinessException(ExtDocumentResultCode.DOC_SEAL_NOT_FOUND);
        }
        Long workTenantId = operator.workTenantId();
        ExtDocSeal entity = TenantContextHolder.runWithTenant(workTenantId, () -> sealMapper.selectOne(
                Wrappers.<ExtDocSeal>lambdaQuery()
                        .eq(ExtDocSeal::getTenantId, workTenantId)
                        .eq(ExtDocSeal::getId, id)
        ));
        if (entity == null) {
            throw new BusinessException(ExtDocumentResultCode.DOC_SEAL_NOT_FOUND);
        }
        // 个人印章严格仅本人可见、拉图、修改与使用；优先于超管与管理员身份无条件拦截
        if (DocumentSealScope.PERSONAL.name().equals(entity.getSealScope())
                && !Objects.equals(entity.getOwnerUserId(), operator.userId())) {
            throw new BusinessException(ExtDocumentResultCode.DOC_SEAL_FORBIDDEN);
        }
        return entity;
    }

    private ExtDocSeal requireWritableSeal(Long id, DocumentOperatorContext operator) {
        ExtDocSeal entity = requireSealInTenantAndCheckOwner(id, operator);
        DocumentSealScope scope = DocumentContextSupport.parseSealScopeStrict(entity.getSealScope());
        assertScopeWritePermission(scope, operator);
        return entity;
    }

    private void assertScopeWritePermission(DocumentSealScope scope, DocumentOperatorContext operator) {
        String requiredPerm = scope == DocumentSealScope.TENANT_PUBLIC ? PERM_SEAL_MANAGE : PERM_SEAL_PERSONAL;
        if (!hasPermission(operator, requiredPerm)) {
            throw new BusinessException(CommonResultCode.FORBIDDEN, "缺少操作权限: " + requiredPerm);
        }
    }

    private boolean hasPermission(DocumentOperatorContext operator, String permission) {
        RemotePermissionService permissionService = remotePermissionServiceProvider != null
                ? remotePermissionServiceProvider.getIfAvailable()
                : null;
        if (permissionService == null) {
            return operator.superAdmin();
        }
        ActorExecutionCheckDTO check = permissionService.checkActorExecution(
                operator.ownerTenantId(),
                operator.workTenantId(),
                operator.userId(),
                permission
        );
        return check != null && check.userActive() && check.permitted();
    }

    private static void applySingleScopeFilter(
            LambdaQueryWrapper<ExtDocSeal> wrapper,
            DocumentSealScope scope,
            Long currentUserId
    ) {
        if (scope == DocumentSealScope.TENANT_PUBLIC) {
            wrapper.eq(ExtDocSeal::getSealScope, DocumentSealScope.TENANT_PUBLIC.name())
                    .eq(ExtDocSeal::getOwnerUserId, 0L);
        } else {
            wrapper.eq(ExtDocSeal::getSealScope, DocumentSealScope.PERSONAL.name())
                    .eq(ExtDocSeal::getOwnerUserId, currentUserId);
        }
    }

    private static String requireNonBlankName(String rawName) {
        String trimmed = DocumentContextSupport.trimToNull(rawName);
        if (trimmed == null) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "印章名称不能为空");
        }
        if (trimmed.length() > 120) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "印章名称长度不能超过 120");
        }
        return trimmed;
    }

    private static BigDecimal normalizePt(BigDecimal raw, String fieldName) {
        BigDecimal value = raw != null ? raw : DEFAULT_SEAL_SIZE_PT;
        if (value.compareTo(MIN_SEAL_SIZE_PT) < 0 || value.compareTo(MAX_SEAL_SIZE_PT) > 0) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, fieldName + "必须介于 10.00 ~ 800.00 pt 之间");
        }
        return value;
    }

    private StorageOperations requireStorageOperations() {
        StorageOperations storage = storageOperationsProvider != null ? storageOperationsProvider.getIfAvailable() : null;
        if (storage == null) {
            throw new BusinessException(CommonResultCode.SERVICE_UNAVAILABLE, "对象存储服务未启用");
        }
        return storage;
    }

    private static void safeDeleteBatchAfterCommit(StorageOperations storage, List<String> objectKeys) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            storage.deleteBatchAfterCommit(objectKeys);
        } else {
            storage.deleteBatch(objectKeys);
        }
    }

    private static DocSealPageItemVO toPageItemVO(
            ExtDocSeal entity,
            Long currentUserId,
            boolean canManagePublic,
            boolean canManagePersonal
    ) {
        boolean isPersonal = DocumentSealScope.PERSONAL.name().equals(entity.getSealScope());
        boolean canManage = isPersonal
                ? Objects.equals(entity.getOwnerUserId(), currentUserId) && canManagePersonal
                : canManagePublic;
        return DocSealPageItemVO.builder()
                .id(entity.getId())
                .tenantId(entity.getTenantId())
                .sealCode(entity.getSealCode())
                .sealName(entity.getSealName())
                .sealScope(entity.getSealScope())
                .ownerUserId(entity.getOwnerUserId())
                .contentType(entity.getContentType())
                .fileSize(entity.getFileSize())
                .imageWidth(entity.getImageWidth())
                .imageHeight(entity.getImageHeight())
                .fileSha256(entity.getFileSha256())
                .defaultWidthPt(entity.getDefaultWidthPt())
                .defaultHeightPt(entity.getDefaultHeightPt())
                .status(entity.getStatus())
                .enabled(Objects.equals(entity.getStatus(), 0))
                .remark(entity.getRemark())
                .canManage(canManage)
                .imageUrl("/admin/ext/document/seals/" + entity.getId() + "/image")
                .visualSealDisclaimer(DocumentContextSupport.VISUAL_SEAL_DISCLAIMER)
                .version(entity.getVersion())
                .createBy(entity.getCreateBy())
                .createTime(entity.getCreateTime())
                .updateTime(entity.getUpdateTime())
                .build();
    }

    private static DocSealOptionVO toOptionVO(ExtDocSeal entity) {
        return DocSealOptionVO.builder()
                .id(entity.getId())
                .sealCode(entity.getSealCode())
                .sealName(entity.getSealName())
                .sealScope(entity.getSealScope())
                .contentType(entity.getContentType())
                .imageWidth(entity.getImageWidth())
                .imageHeight(entity.getImageHeight())
                .defaultWidthPt(entity.getDefaultWidthPt())
                .defaultHeightPt(entity.getDefaultHeightPt())
                .imageUrl("/admin/ext/document/seals/" + entity.getId() + "/image")
                .visualSealDisclaimer(DocumentContextSupport.VISUAL_SEAL_DISCLAIMER)
                .build();
    }

    /**
     * 在套打或 PDF 盖章/水印期按受权印章主键加载启用态印章资产（严格拦截非本人 {@code PERSONAL} 印章）。
     *
     * @param sealId         视觉印章主键
     * @param workTenantId   当前工作租户主键
     * @param operatorUserId 当前操作人用户主键
     * @return 已授权印章实体与真实图片字节载荷
     */
    public AuthorizedSealAsset loadAuthorizedActiveSeal(Long sealId, Long workTenantId, Long operatorUserId) {
        if (sealId == null || sealId <= 0L) {
            throw new BusinessException(ExtDocumentResultCode.DOC_SEAL_NOT_FOUND);
        }
        long tenantId = workTenantId != null ? workTenantId : SolidConstants.PLATFORM_TENANT_ID;
        ExtDocSeal entity = TenantContextHolder.runWithTenant(tenantId, () -> sealMapper.selectOne(
                Wrappers.<ExtDocSeal>lambdaQuery()
                        .eq(ExtDocSeal::getTenantId, tenantId)
                        .eq(ExtDocSeal::getId, sealId)
        ));
        if (entity == null) {
            throw new BusinessException(ExtDocumentResultCode.DOC_SEAL_NOT_FOUND);
        }
        if (DocumentSealScope.PERSONAL.name().equals(entity.getSealScope())
                && !Objects.equals(entity.getOwnerUserId(), operatorUserId)) {
            throw new BusinessException(ExtDocumentResultCode.DOC_SEAL_FORBIDDEN);
        }
        if (!Objects.equals(entity.getStatus(), 0)) {
            throw new BusinessException(ExtDocumentResultCode.DOC_SEAL_DISABLED);
        }
        StorageOperations storage = requireStorageOperations();
        try (InputStream in = storage.download(entity.getObjectKey())) {
            byte[] bytes = in.readAllBytes();
            if (bytes.length == 0) {
                throw new BusinessException(ExtDocumentResultCode.DOC_SEAL_NOT_FOUND, "印章图片内容为空");
            }
            return new AuthorizedSealAsset(entity, bytes);
        } catch (StorageException | IOException ex) {
            throw new BusinessException(ExtDocumentResultCode.DOC_SEAL_NOT_FOUND, "读取视觉印章图片失败", ex);
        }
    }

    /**
     * 视觉印章图片流载体会话响应。
     *
     * @param contentType 规范 MIME 类型
     * @param filename    建议展示文件名
     * @param bytes       原始图片字节数组
     */
    public record SealImageContent(String contentType, String filename, byte[] bytes) {
    }

    /**
     * 已通过归属与启用态鉴权的视觉印章渲染资产载体。
     *
     * @param seal       印章实体元数据
     * @param imageBytes 原始 PNG/WEBP 字节数组
     */
    public record AuthorizedSealAsset(ExtDocSeal seal, byte[] imageBytes) {
    }
}
