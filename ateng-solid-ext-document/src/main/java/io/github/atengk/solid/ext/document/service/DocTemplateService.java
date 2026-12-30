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
import io.github.atengk.solid.common.spi.document.DocumentRetentionPolicy;
import io.github.atengk.solid.common.spi.document.DocumentTemplateType;
import io.github.atengk.solid.ext.document.entity.ExtDocTemplate;
import io.github.atengk.solid.ext.document.enums.ExtDocumentResultCode;
import io.github.atengk.solid.ext.document.mapper.ExtDocTemplateMapper;
import io.github.atengk.solid.ext.document.model.DocPrintPresetDTO;
import io.github.atengk.solid.ext.document.model.DocTemplateFieldSchema;
import io.github.atengk.solid.ext.document.request.DocStatusUpdateRequest;
import io.github.atengk.solid.ext.document.request.DocTemplateCloneRequest;
import io.github.atengk.solid.ext.document.request.DocTemplatePageQuery;
import io.github.atengk.solid.ext.document.request.DocTemplateUpdateRequest;
import io.github.atengk.solid.ext.document.support.DocumentContextSupport;
import io.github.atengk.solid.ext.document.support.DocumentFieldSchemaSupport;
import io.github.atengk.solid.ext.document.support.DocumentObjectKeySupport;
import io.github.atengk.solid.ext.document.support.DocumentOperatorContext;
import io.github.atengk.solid.ext.document.support.DocumentPrintPresetSupport;
import io.github.atengk.solid.ext.document.support.DocumentSecurityGuard;
import io.github.atengk.solid.ext.document.vo.DocTemplateDetailVO;
import io.github.atengk.solid.ext.document.vo.DocTemplateOptionVO;
import io.github.atengk.solid.ext.document.vo.DocTemplatePageItemVO;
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
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * 安全文档模板生命周期管理服务（支持安全抽取、版本号递增覆写、平台共享只读隔离与一键克隆）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RequiredArgsConstructor
public class DocTemplateService {

    private static final String SOURCE_SCOPE_ALL = "ALL";
    private static final String SOURCE_SCOPE_TENANT = "TENANT";
    private static final String SOURCE_SCOPE_PLATFORM_SHARED = "PLATFORM_SHARED";

    private final ExtDocTemplateMapper templateMapper;
    private final DocumentSecurityGuard securityGuard;
    private final DocumentFieldSchemaSupport fieldSchemaSupport;
    private final DocumentPrintPresetSupport printPresetSupport;
    private final ObjectProvider<StorageOperations> storageOperationsProvider;

    /**
     * 分页查询当前工作租户可见的文档模板列表（默认包含本租户模板及平台只读共享模板）。
     *
     * @param query    分页与筛选参数
     * @param operator 当前操作人上下文
     * @return 标准分页结果
     */
    public PageResult<DocTemplatePageItemVO> pageTemplates(
            DocTemplatePageQuery query,
            DocumentOperatorContext operator
    ) {
        DocTemplatePageQuery safeQuery = query != null ? query : new DocTemplatePageQuery();
        long current = Math.max(1L, safeQuery.getCurrent());
        long size = Math.min(100L, Math.max(1L, safeQuery.getSize()));
        Long workTenantId = operator.workTenantId();

        LambdaQueryWrapper<ExtDocTemplate> wrapper = Wrappers.lambdaQuery();
        applySourceScopeFilter(wrapper, workTenantId, safeQuery.getSourceScope());
        DocumentContextSupport.applyContainsLike(wrapper, ExtDocTemplate::getTemplateCode, safeQuery.getTemplateCode());
        DocumentContextSupport.applyContainsLike(wrapper, ExtDocTemplate::getTemplateName, safeQuery.getTemplateName());
        DocumentContextSupport.applyContainsLike(wrapper, ExtDocTemplate::getCategory, safeQuery.getCategory());

        String rawType = DocumentContextSupport.trimToNull(safeQuery.getTemplateType());
        if (rawType != null) {
            DocumentTemplateType templateType = DocumentContextSupport.parseTemplateTypeStrict(rawType);
            wrapper.eq(ExtDocTemplate::getTemplateType, templateType.name());
        }
        if (safeQuery.getStatus() != null) {
            wrapper.eq(ExtDocTemplate::getStatus, safeQuery.getStatus());
        }
        wrapper.orderByDesc(ExtDocTemplate::getTenantId)
                .orderByDesc(ExtDocTemplate::getUpdateTime)
                .orderByDesc(ExtDocTemplate::getId);

        Page<ExtDocTemplate> page = TenantContextHolder.runWithoutTenant(
                () -> templateMapper.selectPage(new Page<>(current, size), wrapper)
        );
        if (CollectionUtils.isEmpty(page.getRecords())) {
            return PageResult.empty(current, size);
        }
        return DocumentContextSupport.toPageResult(page, entity -> toPageItemVO(entity, workTenantId));
    }

    /**
     * 查询当前工作租户套打下拉可用启用模板选项（本租户模板优先，平台共享启用模板兜底）。
     *
     * @param templateType 可选模板格式类型筛选
     * @param operator     当前操作人上下文
     * @return 启用模板选项列表（含变量 Schema）
     */
    public List<DocTemplateOptionVO> listTemplateOptions(
            String templateType,
            DocumentOperatorContext operator
    ) {
        Long workTenantId = operator.workTenantId();
        LambdaQueryWrapper<ExtDocTemplate> wrapper = Wrappers.lambdaQuery();
        applySourceScopeFilter(wrapper, workTenantId, SOURCE_SCOPE_ALL);
        wrapper.eq(ExtDocTemplate::getStatus, 0);

        String rawType = DocumentContextSupport.trimToNull(templateType);
        if (rawType != null) {
            DocumentTemplateType parsedType = DocumentContextSupport.parseTemplateTypeStrict(rawType);
            wrapper.eq(ExtDocTemplate::getTemplateType, parsedType.name());
        }
        wrapper.orderByDesc(ExtDocTemplate::getTenantId)
                .orderByAsc(ExtDocTemplate::getTemplateName)
                .orderByAsc(ExtDocTemplate::getId);

        List<ExtDocTemplate> list = TenantContextHolder.runWithoutTenant(() -> templateMapper.selectList(wrapper));
        if (CollectionUtils.isEmpty(list)) {
            return Collections.emptyList();
        }
        return list.stream().map(this::toOptionVO).toList();
    }

    /**
     * 查询单个可见文档模板详情（含逆向抽取与管理员配置后的变量元数据）。
     *
     * @param id       模板主键
     * @param operator 当前操作人上下文
     * @return 模板详情视图
     */
    public DocTemplateDetailVO getTemplateDetail(Long id, DocumentOperatorContext operator) {
        ExtDocTemplate entity = requireVisibleTemplate(id, operator.workTenantId());
        return toDetailVO(entity, operator.workTenantId());
    }

    /**
     * Multipart 上传新建安全文档模板（强制关闭 SpringEL、防 OOXML Zip 炸弹并逆向抽取字段 Schema）。
     *
     * @param fileBytes              模板源文件字节数组
     * @param originalFilename       客户端原始文件名
     * @param templateCode           租户内唯一模板编码
     * @param templateName           模板显示名称
     * @param rawTemplateType        期望模板类型（可空时由文件扩展名推断）
     * @param category               业务分类标签
     * @param description            说明摘要
     * @param rawDefaultRetention    默认产物保留策略
     * @param platformShared         是否设为平台只读共享（仅工作租户为 0 时允许）
     * @param operator               当前操作人上下文
     * @return 创建后的模板详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public DocTemplateDetailVO createTemplate(
            byte[] fileBytes,
            String originalFilename,
            String templateCode,
            String templateName,
            String rawTemplateType,
            String category,
            String description,
            String rawDefaultRetention,
            Boolean platformShared,
            DocumentOperatorContext operator
    ) {
        return createTemplate(
                fileBytes,
                originalFilename,
                templateCode,
                templateName,
                rawTemplateType,
                category,
                description,
                rawDefaultRetention,
                platformShared,
                null,
                operator
        );
    }

    /**
     * Multipart 上传新建安全文档模板（强制关闭 SpringEL、防 OOXML Zip 炸弹、校验可选打印预设并逆向抽取字段 Schema）。
     *
     * @param fileBytes           模板源文件字节数组
     * @param originalFilename    客户端原始文件名
     * @param templateCode        租户内唯一模板编码
     * @param templateName        模板显示名称
     * @param rawTemplateType     期望模板类型（可空时由文件扩展名推断）
     * @param category            业务分类标签
     * @param description         说明摘要
     * @param rawDefaultRetention 默认产物保留策略
     * @param platformShared      是否设为平台只读共享（仅工作租户为 0 时允许）
     * @param rawPrintPresetJson  可选模板级本机打印预设 JSON（非法抛出 {@code 124023}）
     * @param operator            当前操作人上下文
     * @return 创建后的模板详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public DocTemplateDetailVO createTemplate(
            byte[] fileBytes,
            String originalFilename,
            String templateCode,
            String templateName,
            String rawTemplateType,
            String category,
            String description,
            String rawDefaultRetention,
            Boolean platformShared,
            String rawPrintPresetJson,
            DocumentOperatorContext operator
    ) {
        Long workTenantId = operator.workTenantId();
        String safeCode = DocumentContextSupport.requireValidCode(templateCode, "模板编码");
        String safeName = requireNonBlankText(templateName, 120, "模板名称");

        boolean shareFlag = Boolean.TRUE.equals(platformShared);
        assertPlatformSharedPermission(workTenantId, shareFlag);

        // 优先校验可选打印预设 JSON，避免非法预设触发多余对象存储上传
        DocPrintPresetDTO normalizedPreset = printPresetSupport.parseAndNormalizeJson(rawPrintPresetJson);

        DocumentTemplateType expectedType = StringUtils.hasText(rawTemplateType)
                ? DocumentContextSupport.parseTemplateTypeStrict(rawTemplateType)
                : null;
        DocumentSecurityGuard.ValidatedTemplateFile validatedFile = securityGuard.validateTemplateFile(
                fileBytes, originalFilename, expectedType
        );
        DocumentRetentionPolicy retentionPolicy = DocumentContextSupport.parseRetentionPolicyOrDefault(
                rawDefaultRetention
        );

        // 1. 校验同工作租户模板编码唯一性
        Long existsCount = TenantContextHolder.runWithTenant(workTenantId, () -> templateMapper.selectCount(
                Wrappers.<ExtDocTemplate>lambdaQuery()
                        .eq(ExtDocTemplate::getTenantId, workTenantId)
                        .eq(ExtDocTemplate::getTemplateCode, safeCode)
        ));
        if (existsCount != null && existsCount > 0L) {
            throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_CODE_EXISTS);
        }

        // 2. 强制关闭 SpringEL 逆向抽取结构化变量列表
        List<DocTemplateFieldSchema> extractedFields = fieldSchemaSupport.extractFields(
                validatedFile.templateType(), fileBytes
        );
        String ext = validatedFile.templateType() == DocumentTemplateType.WORD_DOCX ? "docx" : "pdf";
        String objectKey = DocumentObjectKeySupport.templateKey(workTenantId, LocalDate.now(), ext);

        StorageOperations storage = requireStorageOperations();
        uploadWithRollbackDelete(
                storage,
                objectKey,
                fileBytes,
                validatedFile.canonicalContentType()
        );

        ExtDocTemplate entity = new ExtDocTemplate();
        entity.setTenantId(workTenantId);
        entity.setTemplateCode(safeCode);
        entity.setTemplateName(safeName);
        entity.setTemplateType(validatedFile.templateType().name());
        entity.setCategory(DocumentContextSupport.trimToNull(category));
        entity.setDescription(DocumentContextSupport.trimToNull(description));
        entity.setObjectKey(objectKey);
        entity.setOriginalFilename(validatedFile.safeFilename());
        entity.setFileSize(validatedFile.fileSize());
        entity.setFileSha256(validatedFile.sha256());
        entity.setTemplateRevision(1);
        entity.setFieldSchemaJson(fieldSchemaSupport.serializeSchema(extractedFields));
        entity.setPrintPresetJson(printPresetSupport.serialize(normalizedPreset));
        entity.setDefaultRetentionPolicy(retentionPolicy.name());
        entity.setPlatformShared(shareFlag ? 1 : 0);
        entity.setStatus(0);

        try {
            TenantContextHolder.runWithTenant(workTenantId, () -> templateMapper.insert(entity));
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_CODE_EXISTS, ex);
        }
        return toDetailVO(requireVisibleTemplate(entity.getId(), workTenantId), workTenantId);
    }

    /**
     * 更新文档模板基础元数据、平台共享标志与变量 Schema（严禁修改平台只读模板或非零观察态置共享）。
     *
     * @param id       模板主键
     * @param request  更新请求体
     * @param operator 当前操作人上下文
     * @return 更新后的模板详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public DocTemplateDetailVO updateTemplate(
            Long id,
            DocTemplateUpdateRequest request,
            DocumentOperatorContext operator
    ) {
        Long workTenantId = operator.workTenantId();
        ExtDocTemplate entity = requireWritableTemplate(id, workTenantId);
        assertExpectedVersion(entity, request.getVersion());

        boolean targetShared = request.getPlatformShared() != null
                ? Boolean.TRUE.equals(request.getPlatformShared())
                : Objects.equals(entity.getPlatformShared(), 1);
        assertPlatformSharedPermission(workTenantId, targetShared);

        DocumentTemplateType templateType = DocumentContextSupport.parseTemplateTypeStrict(entity.getTemplateType());
        DocumentRetentionPolicy retentionPolicy = request.getDefaultRetentionPolicy() != null
                ? DocumentContextSupport.parseRetentionPolicyOrDefault(request.getDefaultRetentionPolicy())
                : DocumentContextSupport.parseRetentionPolicyOrDefault(entity.getDefaultRetentionPolicy());

        entity.setTemplateName(requireNonBlankText(request.getTemplateName(), 120, "模板名称"));
        entity.setCategory(DocumentContextSupport.trimToNull(request.getCategory()));
        entity.setDescription(DocumentContextSupport.trimToNull(request.getDescription()));
        entity.setDefaultRetentionPolicy(retentionPolicy.name());
        entity.setPlatformShared(targetShared ? 1 : 0);

        if (request.getFieldSchema() != null) {
            List<DocTemplateFieldSchema> normalized = fieldSchemaSupport.validateAndNormalizeSchema(
                    templateType, request.getFieldSchema()
            );
            entity.setFieldSchemaJson(fieldSchemaSupport.serializeSchema(normalized));
        }
        if (request.isPrintPresetSpecified()) {
            DocPrintPresetDTO normalizedPreset = printPresetSupport.validateAndNormalize(request.getPrintPreset());
            entity.setPrintPresetJson(printPresetSupport.serialize(normalizedPreset));
        }

        int affected = TenantContextHolder.runWithTenant(workTenantId, () -> templateMapper.updateById(entity));
        if (affected == 0) {
            throw new BusinessException(CommonResultCode.CONFLICT, "文档模板已被其他操作修改，请刷新后重试");
        }
        return toDetailVO(requireVisibleTemplate(id, workTenantId), workTenantId);
    }

    /**
     * Multipart 覆写上传模板文件：校验同格式安全、递增 {@code templateRevision}、按名合并变量配置并在事务提交后清除旧文件。
     *
     * @param id               模板主键
     * @param fileBytes        新模板文件字节数组
     * @param originalFilename 新文件名
     * @param operator         当前操作人上下文
     * @return 覆写后的模板详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public DocTemplateDetailVO overwriteTemplateFile(
            Long id,
            byte[] fileBytes,
            String originalFilename,
            DocumentOperatorContext operator
    ) {
        Long workTenantId = operator.workTenantId();
        ExtDocTemplate entity = requireWritableTemplate(id, workTenantId);
        DocumentTemplateType templateType = DocumentContextSupport.parseTemplateTypeStrict(entity.getTemplateType());

        DocumentSecurityGuard.ValidatedTemplateFile validatedFile = securityGuard.validateTemplateFile(
                fileBytes, originalFilename, templateType
        );
        List<DocTemplateFieldSchema> extractedFields = fieldSchemaSupport.extractFields(templateType, fileBytes);
        List<DocTemplateFieldSchema> existingFields = fieldSchemaSupport.deserializeSchema(entity.getFieldSchemaJson());
        List<DocTemplateFieldSchema> mergedFields = fieldSchemaSupport.mergeOnOverwrite(
                existingFields, extractedFields
        );

        String ext = templateType == DocumentTemplateType.WORD_DOCX ? "docx" : "pdf";
        String newObjectKey = DocumentObjectKeySupport.templateKey(workTenantId, LocalDate.now(), ext);
        String oldObjectKey = entity.getObjectKey();

        StorageOperations storage = requireStorageOperations();
        uploadWithRollbackDelete(
                storage,
                newObjectKey,
                fileBytes,
                validatedFile.canonicalContentType()
        );

        int currentRevision = entity.getTemplateRevision() != null ? entity.getTemplateRevision() : 1;
        entity.setObjectKey(newObjectKey);
        entity.setOriginalFilename(validatedFile.safeFilename());
        entity.setFileSize(validatedFile.fileSize());
        entity.setFileSha256(validatedFile.sha256());
        entity.setTemplateRevision(currentRevision + 1);
        entity.setFieldSchemaJson(fieldSchemaSupport.serializeSchema(mergedFields));

        int affected = TenantContextHolder.runWithTenant(workTenantId, () -> templateMapper.updateById(entity));
        if (affected == 0) {
            throw new BusinessException(CommonResultCode.CONFLICT, "文档模板已被其他操作修改，请刷新后重试");
        }

        if (StringUtils.hasText(oldObjectKey) && !oldObjectKey.equals(newObjectKey)) {
            safeDeleteAfterCommit(storage, oldObjectKey);
        }
        return toDetailVO(requireVisibleTemplate(id, workTenantId), workTenantId);
    }

    /**
     * 一键克隆可见模板（通常为平台只读共享模板）至当前工作租户生成独立可编辑副本。
     *
     * @param id       源模板主键
     * @param request  克隆目标编码/名称覆写请求（可空）
     * @param operator 当前操作人上下文
     * @return 新建租户副本详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public DocTemplateDetailVO cloneTemplate(
            Long id,
            DocTemplateCloneRequest request,
            DocumentOperatorContext operator
    ) {
        Long workTenantId = operator.workTenantId();
        ExtDocTemplate source = requireVisibleTemplate(id, workTenantId);
        if (!Objects.equals(source.getStatus(), 0)) {
            throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_DISABLED, "已停用的模板不允许克隆");
        }

        String rawTargetCode = request != null ? DocumentContextSupport.trimToNull(request.getTemplateCode()) : null;
        String targetCode = rawTargetCode != null
                ? DocumentContextSupport.requireValidCode(rawTargetCode, "模板编码")
                : deriveCloneCode(source, workTenantId);

        Long existsCount = TenantContextHolder.runWithTenant(workTenantId, () -> templateMapper.selectCount(
                Wrappers.<ExtDocTemplate>lambdaQuery()
                        .eq(ExtDocTemplate::getTenantId, workTenantId)
                        .eq(ExtDocTemplate::getTemplateCode, targetCode)
        ));
        if (existsCount != null && existsCount > 0L) {
            throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_CODE_EXISTS);
        }

        String rawTargetName = request != null ? DocumentContextSupport.trimToNull(request.getTemplateName()) : null;
        String targetName = rawTargetName != null
                ? requireNonBlankText(rawTargetName, 120, "模板名称")
                : truncateWithSuffix(source.getTemplateName(), " (副本)", 120);
        String targetCategory = request != null && StringUtils.hasText(request.getCategory())
                ? request.getCategory().trim()
                : source.getCategory();

        DocumentTemplateType templateType = DocumentContextSupport.parseTemplateTypeStrict(source.getTemplateType());
        String ext = templateType == DocumentTemplateType.WORD_DOCX ? "docx" : "pdf";
        String clonedObjectKey = DocumentObjectKeySupport.templateKey(workTenantId, LocalDate.now(), ext);

        StorageOperations storage = requireStorageOperations();
        try {
            boolean copied = storage.copy(source.getObjectKey(), clonedObjectKey);
            if (!copied) {
                throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_FILE_INVALID, "复制源模板文件失败");
            }
            storage.registerRollbackDelete(clonedObjectKey);
        } catch (StorageException ex) {
            throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_FILE_INVALID, "复制源模板文件失败", ex);
        }

        ExtDocTemplate copy = new ExtDocTemplate();
        copy.setTenantId(workTenantId);
        copy.setTemplateCode(targetCode);
        copy.setTemplateName(targetName);
        copy.setTemplateType(source.getTemplateType());
        copy.setCategory(targetCategory);
        copy.setDescription(source.getDescription());
        copy.setObjectKey(clonedObjectKey);
        copy.setOriginalFilename(source.getOriginalFilename());
        copy.setFileSize(source.getFileSize());
        copy.setFileSha256(source.getFileSha256());
        copy.setTemplateRevision(1);
        copy.setFieldSchemaJson(source.getFieldSchemaJson());
        copy.setPrintPresetJson(source.getPrintPresetJson());
        copy.setDefaultRetentionPolicy(source.getDefaultRetentionPolicy());
        copy.setPlatformShared(0);
        copy.setStatus(0);

        try {
            TenantContextHolder.runWithTenant(workTenantId, () -> templateMapper.insert(copy));
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_CODE_EXISTS, ex);
        }
        return toDetailVO(requireVisibleTemplate(copy.getId(), workTenantId), workTenantId);
    }

    /**
     * 切换文档模板启用/停用状态（普通租户或观察态拒绝操作平台共享模板，返回 {@code 124006}）。
     *
     * @param id       模板主键
     * @param request  目标状态参数
     * @param operator 当前操作人上下文
     * @return 更新后的模板详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public DocTemplateDetailVO updateTemplateStatus(
            Long id,
            DocStatusUpdateRequest request,
            DocumentOperatorContext operator
    ) {
        Long workTenantId = operator.workTenantId();
        ExtDocTemplate entity = requireWritableTemplate(id, workTenantId);
        int targetStatus = request.resolveStatus();
        if (!Objects.equals(entity.getStatus(), targetStatus)) {
            entity.setStatus(targetStatus);
            int affected = TenantContextHolder.runWithTenant(workTenantId, () -> templateMapper.updateById(entity));
            if (affected == 0) {
                throw new BusinessException(CommonResultCode.CONFLICT, "文档模板状态已被其他操作修改，请刷新后重试");
            }
        }
        return toDetailVO(requireVisibleTemplate(id, workTenantId), workTenantId);
    }

    /**
     * 批量软删除文档模板（严禁删除平台共享模板，事务提交后清理底层源文件对象；不影响历史 {@code DocRecord}）。
     *
     * @param rawIds   逗号分隔的模板主键列表
     * @param operator 当前操作人上下文
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteTemplates(String rawIds, DocumentOperatorContext operator) {
        Long workTenantId = operator.workTenantId();
        List<Long> ids = DocumentContextSupport.parseIds(rawIds, "模板 ID");
        List<ExtDocTemplate> targets = new ArrayList<>(ids.size());

        for (Long id : ids) {
            targets.add(requireWritableTemplate(id, workTenantId));
        }

        List<String> objectKeys = new ArrayList<>(targets.size());
        for (ExtDocTemplate target : targets) {
            TenantContextHolder.runWithTenant(workTenantId, () -> templateMapper.deleteById(target.getId()));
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
     * 解析当前工作租户可直接读取或消费的模板实体（含平台共享只读模板）。
     *
     * @param id           模板主键
     * @param workTenantId 工作租户主键
     * @return 可见模板实体
     */
    public ExtDocTemplate requireVisibleTemplate(Long id, Long workTenantId) {
        if (id == null || id <= 0L) {
            throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_NOT_FOUND);
        }
        ExtDocTemplate entity = TenantContextHolder.runWithoutTenant(() -> templateMapper.selectOne(
                Wrappers.<ExtDocTemplate>lambdaQuery()
                        .eq(ExtDocTemplate::getId, id)
                        .and(w -> w.eq(ExtDocTemplate::getTenantId, workTenantId)
                                .or(s -> s.eq(ExtDocTemplate::getTenantId, SolidConstants.PLATFORM_TENANT_ID)
                                        .eq(ExtDocTemplate::getPlatformShared, 1)))
        ));
        if (entity == null) {
            throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_NOT_FOUND);
        }
        return entity;
    }

    /**
     * 按模板主键校验可见且处于启用态（{@code status == 0}）的文档模板。
     *
     * @param workTenantId 工作租户主键
     * @param id           模板主键
     * @return 可消费的启用态模板实体
     */
    public ExtDocTemplate requireActiveTemplateById(Long workTenantId, Long id) {
        ExtDocTemplate entity = requireVisibleTemplate(id, workTenantId);
        if (!Objects.equals(entity.getStatus(), 0)) {
            throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_DISABLED);
        }
        return entity;
    }

    /**
     * 按「本租户模板优先 → 平台共享模板兜底」规则解析待套打模板编码（命中停用抛出 {@code 124002}）。
     *
     * @param workTenantId 工作租户主键
     * @param templateCode 模板唯一编码
     * @return 可消费的启用态模板实体
     */
    public ExtDocTemplate resolveActiveTemplateByCode(Long workTenantId, String templateCode) {
        String safeCode = DocumentContextSupport.trimToNull(templateCode);
        if (safeCode == null) {
            throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_NOT_FOUND);
        }
        long tenantId = workTenantId != null ? workTenantId : SolidConstants.PLATFORM_TENANT_ID;
        ExtDocTemplate tenantTpl = TenantContextHolder.runWithTenant(tenantId, () -> templateMapper.selectOne(
                Wrappers.<ExtDocTemplate>lambdaQuery()
                        .eq(ExtDocTemplate::getTenantId, tenantId)
                        .eq(ExtDocTemplate::getTemplateCode, safeCode)
        ));
        if (tenantTpl != null) {
            if (!Objects.equals(tenantTpl.getStatus(), 0)) {
                throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_DISABLED);
            }
            return tenantTpl;
        }
        ExtDocTemplate sharedTpl = TenantContextHolder.runWithoutTenant(() -> templateMapper.selectOne(
                Wrappers.<ExtDocTemplate>lambdaQuery()
                        .eq(ExtDocTemplate::getTenantId, SolidConstants.PLATFORM_TENANT_ID)
                        .eq(ExtDocTemplate::getPlatformShared, 1)
                        .eq(ExtDocTemplate::getTemplateCode, safeCode)
        ));
        if (sharedTpl == null) {
            throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_NOT_FOUND);
        }
        if (!Objects.equals(sharedTpl.getStatus(), 0)) {
            throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_DISABLED);
        }
        return sharedTpl;
    }

    /**
     * 从受管对象存储读取模板源文件字节数组。
     *
     * @param template 模板实体
     * @return 模板原始字节数组
     */
    public byte[] loadTemplateBytes(ExtDocTemplate template) {
        if (template == null || !StringUtils.hasText(template.getObjectKey())) {
            throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_NOT_FOUND, "模板源文件路径缺失");
        }
        StorageOperations storage = requireStorageOperations();
        try (InputStream in = storage.download(template.getObjectKey())) {
            byte[] bytes = in.readAllBytes();
            if (bytes.length == 0) {
                throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_FILE_INVALID, "模板文件内容为空");
            }
            return bytes;
        } catch (StorageException | IOException ex) {
            throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_FILE_INVALID, "读取模板源文件失败", ex);
        }
    }

    private ExtDocTemplate requireWritableTemplate(Long id, Long workTenantId) {
        if (id == null || id <= 0L) {
            throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_NOT_FOUND);
        }
        ExtDocTemplate entity = TenantContextHolder.runWithoutTenant(() -> templateMapper.selectById(id));
        if (entity == null) {
            throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_NOT_FOUND);
        }
        boolean isPlatformShared = Objects.equals(entity.getTenantId(), SolidConstants.PLATFORM_TENANT_ID)
                && Objects.equals(entity.getPlatformShared(), 1);
        if (isPlatformShared && !SolidConstants.PLATFORM_TENANT_ID.equals(workTenantId)) {
            throw new BusinessException(ExtDocumentResultCode.DOC_PLATFORM_TEMPLATE_READONLY);
        }
        if (!Objects.equals(entity.getTenantId(), workTenantId)) {
            throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_NOT_FOUND);
        }
        return entity;
    }

    private static void applySourceScopeFilter(
            LambdaQueryWrapper<ExtDocTemplate> wrapper,
            Long workTenantId,
            String rawScope
    ) {
        String scope = DocumentContextSupport.trimToNull(rawScope);
        String normalized = scope != null ? scope.toUpperCase(Locale.ROOT) : SOURCE_SCOPE_ALL;
        switch (normalized) {
            case SOURCE_SCOPE_TENANT -> wrapper.eq(ExtDocTemplate::getTenantId, workTenantId);
            case SOURCE_SCOPE_PLATFORM_SHARED -> wrapper
                    .eq(ExtDocTemplate::getTenantId, SolidConstants.PLATFORM_TENANT_ID)
                    .eq(ExtDocTemplate::getPlatformShared, 1);
            case SOURCE_SCOPE_ALL -> wrapper.and(w -> w.eq(ExtDocTemplate::getTenantId, workTenantId)
                    .or(s -> s.eq(ExtDocTemplate::getTenantId, SolidConstants.PLATFORM_TENANT_ID)
                            .eq(ExtDocTemplate::getPlatformShared, 1)));
            default -> throw new BusinessException(
                    CommonResultCode.BAD_REQUEST,
                    "非法的模板来源筛选参数: " + rawScope
            );
        }
    }

    private static void assertPlatformSharedPermission(Long workTenantId, boolean shareFlag) {
        if (shareFlag && !SolidConstants.PLATFORM_TENANT_ID.equals(workTenantId)) {
            throw new BusinessException(
                    ExtDocumentResultCode.DOC_PLATFORM_TEMPLATE_READONLY,
                    "仅平台默认零租户允许将模板设置为平台共享，当前租户或观察态禁止设置"
            );
        }
    }

    private static void assertExpectedVersion(ExtDocTemplate entity, Integer expectedVersion) {
        if (expectedVersion != null && !Objects.equals(entity.getVersion(), expectedVersion)) {
            throw new BusinessException(CommonResultCode.CONFLICT, "文档模板已被其他操作修改，请刷新后重试");
        }
    }

    private static String deriveCloneCode(ExtDocTemplate source, Long workTenantId) {
        if (!Objects.equals(source.getTenantId(), workTenantId)) {
            return source.getTemplateCode();
        }
        String candidate = source.getTemplateCode() + "-copy";
        return candidate.length() <= 64 ? candidate : source.getTemplateCode().substring(0, 59) + "-copy";
    }

    private static String truncateWithSuffix(String origin, String suffix, int maxLen) {
        String base = StringUtils.hasText(origin) ? origin.trim() : "模板";
        if (base.length() + suffix.length() <= maxLen) {
            return base + suffix;
        }
        return base.substring(0, maxLen - suffix.length()) + suffix;
    }

    private static String requireNonBlankText(String raw, int maxLen, String fieldName) {
        String trimmed = DocumentContextSupport.trimToNull(raw);
        if (trimmed == null) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, fieldName + "不能为空");
        }
        if (trimmed.length() > maxLen) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, fieldName + "长度不能超过 " + maxLen);
        }
        return trimmed;
    }

    private StorageOperations requireStorageOperations() {
        StorageOperations storage = storageOperationsProvider != null ? storageOperationsProvider.getIfAvailable() : null;
        if (storage == null) {
            throw new BusinessException(CommonResultCode.SERVICE_UNAVAILABLE, "对象存储服务未启用");
        }
        return storage;
    }

    private static void uploadWithRollbackDelete(
            StorageOperations storage,
            String objectKey,
            byte[] bytes,
            String contentType
    ) {
        try {
            StorageUploadRequest request = StorageUploadRequest.builder()
                    .path(objectKey)
                    .inputStream(new ByteArrayInputStream(bytes))
                    .contentType(contentType)
                    .size(bytes.length)
                    .overwrite(true)
                    .build();
            storage.uploadWithRollbackDelete(request);
        } catch (StorageException ex) {
            throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_FILE_INVALID, "上传模板文件至对象存储失败", ex);
        }
    }

    private static void safeDeleteAfterCommit(StorageOperations storage, String objectKey) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            storage.deleteAfterCommit(objectKey);
        } else {
            storage.delete(objectKey);
        }
    }

    private static void safeDeleteBatchAfterCommit(StorageOperations storage, List<String> objectKeys) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            storage.deleteBatchAfterCommit(objectKeys);
        } else {
            storage.deleteBatch(objectKeys);
        }
    }

    private DocTemplatePageItemVO toPageItemVO(ExtDocTemplate entity, Long workTenantId) {
        boolean shared = Objects.equals(entity.getPlatformShared(), 1)
                && Objects.equals(entity.getTenantId(), SolidConstants.PLATFORM_TENANT_ID);
        boolean canManage = Objects.equals(entity.getTenantId(), workTenantId);
        return DocTemplatePageItemVO.builder()
                .id(entity.getId())
                .tenantId(entity.getTenantId())
                .templateCode(entity.getTemplateCode())
                .templateName(entity.getTemplateName())
                .templateType(entity.getTemplateType())
                .category(entity.getCategory())
                .description(entity.getDescription())
                .originalFilename(entity.getOriginalFilename())
                .fileSize(entity.getFileSize())
                .fileSha256(entity.getFileSha256())
                .templateRevision(entity.getTemplateRevision())
                .defaultRetentionPolicy(entity.getDefaultRetentionPolicy())
                .printPreset(printPresetSupport.deserializeSafely(entity.getPrintPresetJson()))
                .platformShared(Objects.equals(entity.getPlatformShared(), 1))
                .shared(shared)
                .canManage(canManage)
                .status(entity.getStatus())
                .enabled(Objects.equals(entity.getStatus(), 0))
                .version(entity.getVersion())
                .createBy(entity.getCreateBy())
                .createTime(entity.getCreateTime())
                .updateTime(entity.getUpdateTime())
                .build();
    }

    private DocTemplateDetailVO toDetailVO(ExtDocTemplate entity, Long workTenantId) {
        boolean shared = Objects.equals(entity.getPlatformShared(), 1)
                && Objects.equals(entity.getTenantId(), SolidConstants.PLATFORM_TENANT_ID);
        boolean canManage = Objects.equals(entity.getTenantId(), workTenantId);
        return DocTemplateDetailVO.builder()
                .id(entity.getId())
                .tenantId(entity.getTenantId())
                .templateCode(entity.getTemplateCode())
                .templateName(entity.getTemplateName())
                .templateType(entity.getTemplateType())
                .category(entity.getCategory())
                .description(entity.getDescription())
                .originalFilename(entity.getOriginalFilename())
                .fileSize(entity.getFileSize())
                .fileSha256(entity.getFileSha256())
                .templateRevision(entity.getTemplateRevision())
                .defaultRetentionPolicy(entity.getDefaultRetentionPolicy())
                .printPreset(printPresetSupport.deserializeSafely(entity.getPrintPresetJson()))
                .platformShared(Objects.equals(entity.getPlatformShared(), 1))
                .shared(shared)
                .canManage(canManage)
                .status(entity.getStatus())
                .enabled(Objects.equals(entity.getStatus(), 0))
                .fieldSchema(fieldSchemaSupport.deserializeSchema(entity.getFieldSchemaJson()))
                .printPreset(printPresetSupport.deserializeSafely(entity.getPrintPresetJson()))
                .version(entity.getVersion())
                .createBy(entity.getCreateBy())
                .createTime(entity.getCreateTime())
                .updateTime(entity.getUpdateTime())
                .build();
    }

    private DocTemplateOptionVO toOptionVO(ExtDocTemplate entity) {
        boolean shared = Objects.equals(entity.getPlatformShared(), 1)
                && Objects.equals(entity.getTenantId(), SolidConstants.PLATFORM_TENANT_ID);
        return DocTemplateOptionVO.builder()
                .id(entity.getId())
                .tenantId(entity.getTenantId())
                .templateCode(entity.getTemplateCode())
                .templateName(entity.getTemplateName())
                .templateType(entity.getTemplateType())
                .category(entity.getCategory())
                .templateRevision(entity.getTemplateRevision())
                .defaultRetentionPolicy(entity.getDefaultRetentionPolicy())
                .shared(shared)
                .fieldSchema(fieldSchemaSupport.deserializeSchema(entity.getFieldSchemaJson()))
                .printPreset(printPresetSupport.deserializeSafely(entity.getPrintPresetJson()))
                .build();
    }
}
