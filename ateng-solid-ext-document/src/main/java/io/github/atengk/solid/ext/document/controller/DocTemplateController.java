package io.github.atengk.solid.ext.document.controller;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.common.spi.document.DocumentOutputFormat;
import io.github.atengk.solid.ext.document.enums.ExtDocumentResultCode;
import io.github.atengk.solid.ext.document.properties.SolidExtDocumentProperties;
import io.github.atengk.solid.ext.document.request.DocBatchRenderRequest;
import io.github.atengk.solid.ext.document.request.DocStatusUpdateRequest;
import io.github.atengk.solid.ext.document.request.DocTemplateCloneRequest;
import io.github.atengk.solid.ext.document.request.DocTemplatePageQuery;
import io.github.atengk.solid.ext.document.request.DocTemplateRenderRequest;
import io.github.atengk.solid.ext.document.request.DocTemplateUpdateRequest;
import io.github.atengk.solid.ext.document.service.DocTemplateRenderService;
import io.github.atengk.solid.ext.document.service.DocTemplateService;
import io.github.atengk.solid.ext.document.support.DocumentOperatorContext;
import io.github.atengk.solid.ext.document.support.DocumentSecurityGuard;
import io.github.atengk.solid.ext.document.vo.DocBatchRenderResultVO;
import io.github.atengk.solid.ext.document.vo.DocOperationResultVO;
import io.github.atengk.solid.ext.document.vo.DocTemplateDetailVO;
import io.github.atengk.solid.ext.document.vo.DocTemplateOptionVO;
import io.github.atengk.solid.ext.document.vo.DocTemplatePageItemVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 文档模板管理控制器（路由前缀：{@code /admin/ext/document/templates}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RestController
@RequestMapping("/admin/ext/document/templates")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.document", name = "enabled", havingValue = "true")
public class DocTemplateController {

    private static final TypeReference<Map<String, Long>> SEAL_BINDING_MAP_TYPE = new TypeReference<>() {
    };

    private final DocTemplateService docTemplateService;
    private final DocTemplateRenderService docTemplateRenderService;
    private final DocumentWebOperatorResolver operatorResolver;
    private final DocumentSecurityGuard securityGuard;
    private final SolidExtDocumentProperties properties;
    private final ObjectMapper objectMapper;

    /**
     * 分页查询可见文档模板（含本租户模板及平台只读共享模板，并标记 {@code isShared} 与 {@code canManage}）。
     *
     * @param query 分页与筛选参数
     * @return 标准分页结果
     */
    @SaCheckPermission("ext:document:template:query")
    @GetMapping("/page")
    public Result<PageResult<DocTemplatePageItemVO>> page(@Valid DocTemplatePageQuery query) {
        DocumentOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(docTemplateService.pageTemplates(query, operator));
    }

    /**
     * 查询本租户及平台共享启用模板下拉选项（含解析后变量 Schema）。
     *
     * @param templateType 可选模板类型过滤
     * @return 启用模板选项列表
     */
    @SaCheckPermission("ext:document:template:render")
    @GetMapping("/options")
    public Result<List<DocTemplateOptionVO>> options(@RequestParam(required = false) String templateType) {
        DocumentOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(docTemplateService.listTemplateOptions(templateType, operator));
    }

    /**
     * 查询单个可见文档模板详情（含 {@code fieldSchema} 与版本号）。
     *
     * @param id 模板主键
     * @return 模板详情视图
     */
    @SaCheckPermission("ext:document:template:query")
    @GetMapping("/{id:\\d+}")
    public Result<DocTemplateDetailVO> detail(@PathVariable Long id) {
        DocumentOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(docTemplateService.getTemplateDetail(id, operator));
    }

    /**
     * Multipart 上传新建文档模板（限制 5MB 以内 {@code .docx}/{@code .pdf}，防 Zip 炸弹并逆向抽取字段 Schema）。
     *
     * @param file                   上传模板文件
     * @param templateCode           租户内唯一编码
     * @param templateName           模板名称
     * @param templateType           期望模板类型（可空由扩展名自动推导）
     * @param category               业务分类
     * @param description            说明摘要
     * @param defaultRetentionPolicy 默认产物保留策略
     * @param platformShared         是否平台共享（仅平台零租户可用）
     * @param printPresetJson        可选模板级本机打印预设 JSON
     * @return 创建后的模板详情视图
     */
    @SaCheckPermission("ext:document:template:manage")
    @OperateLog(module = "文档中心", type = OperateTypeEnum.INSERT, description = "上传新建文档模板")
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<DocTemplateDetailVO> create(
            @RequestPart("file") MultipartFile file,
            @RequestParam String templateCode,
            @RequestParam String templateName,
            @RequestParam(required = false) String templateType,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String description,
            @RequestParam(required = false) String defaultRetentionPolicy,
            @RequestParam(required = false, defaultValue = "false") Boolean platformShared,
            @RequestParam(required = false) String printPresetJson
    ) {
        DocumentOperatorContext operator = operatorResolver.resolveCurrentOperator();
        byte[] fileBytes = readBoundedTemplateBytes(file);
        return Result.success(docTemplateService.createTemplate(
                fileBytes,
                file.getOriginalFilename(),
                templateCode,
                templateName,
                templateType,
                category,
                description,
                defaultRetentionPolicy,
                platformShared,
                printPresetJson,
                operator
        ));
    }

    /**
     * 更新文档模板名称、分类、默认保留策略、变量 Schema 及共享开关。
     *
     * @param id      模板主键
     * @param request 更新请求体
     * @return 更新后的模板详情视图
     */
    @SaCheckPermission("ext:document:template:manage")
    @OperateLog(module = "文档中心", type = OperateTypeEnum.UPDATE, description = "更新文档模板元数据")
    @PutMapping("/{id:\\d+}")
    public Result<DocTemplateDetailVO> update(
            @PathVariable Long id,
            @Valid @RequestBody DocTemplateUpdateRequest request
    ) {
        DocumentOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(docTemplateService.updateTemplate(id, request, operator));
    }

    /**
     * Multipart 覆写上传模板文件，递增 {@code templateRevision} 并保留既有变量中文配置，事务提交后清除旧文件。
     *
     * @param id   模板主键
     * @param file 新模板文件
     * @return 覆写后的模板详情视图
     */
    @SaCheckPermission("ext:document:template:manage")
    @OperateLog(module = "文档中心", type = OperateTypeEnum.UPDATE, description = "覆写上传文档模板文件")
    @PostMapping(value = "/{id:\\d+}/file", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<DocTemplateDetailVO> overwriteFile(
            @PathVariable Long id,
            @RequestPart("file") MultipartFile file
    ) {
        DocumentOperatorContext operator = operatorResolver.resolveCurrentOperator();
        byte[] fileBytes = readBoundedTemplateBytes(file);
        return Result.success(docTemplateService.overwriteTemplateFile(
                id, fileBytes, file.getOriginalFilename(), operator
        ));
    }

    /**
     * 一键克隆平台共享或已有模板至当前工作租户形成独立可编辑副本。
     *
     * @param id      源模板主键
     * @param request 可选克隆编码与名称覆写参数
     * @return 新建模板详情视图
     */
    @SaCheckPermission("ext:document:template:manage")
    @OperateLog(module = "文档中心", type = OperateTypeEnum.INSERT, description = "克隆文档模板至当前租户")
    @PostMapping("/{id:\\d+}/clone")
    public Result<DocTemplateDetailVO> cloneTemplate(
            @PathVariable Long id,
            @Valid @RequestBody(required = false) DocTemplateCloneRequest request
    ) {
        DocumentOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(docTemplateService.cloneTemplate(id, request, operator));
    }

    /**
     * 切换文档模板启用/停用状态。
     *
     * @param id      模板主键
     * @param request 目标状态参数
     * @return 更新后的模板详情视图
     */
    @SaCheckPermission("ext:document:template:manage")
    @OperateLog(module = "文档中心", type = OperateTypeEnum.UPDATE, description = "切换文档模板状态")
    @PutMapping("/{id:\\d+}/status")
    public Result<DocTemplateDetailVO> updateStatus(
            @PathVariable Long id,
            @Valid @RequestBody DocStatusUpdateRequest request
    ) {
        DocumentOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(docTemplateService.updateTemplateStatus(id, request, operator));
    }

    /**
     * 批量软删除文档模板并在事务提交后清除底层存储文件（严禁删平台共享模板）。
     *
     * @param ids 逗号分隔的模板主键列表
     * @return 空成功响应
     */
    @SaCheckPermission("ext:document:template:manage")
    @OperateLog(module = "文档中心", type = OperateTypeEnum.DELETE, description = "删除文档模板")
    @DeleteMapping("/{ids}")
    public Result<Void> delete(@PathVariable String ids) {
        DocumentOperatorContext operator = operatorResolver.resolveCurrentOperator();
        docTemplateService.deleteTemplates(ids, operator);
        return Result.success();
    }

    /**
     * 基于 JSON 变量执行单份模板试渲染或正式套打（可选 Gotenberg 一步转 PDF 与 6 步安全治理管道）。
     *
     * @param id      模板主键
     * @param request 渲染请求参数
     * @return 处理结果与台账摘要
     */
    @SaCheckPermission("ext:document:template:render")
    @OperateLog(module = "文档中心", type = OperateTypeEnum.EXPORT, description = "执行文档模板单份套打")
    @PostMapping("/{id:\\d+}/render")
    public Result<DocOperationResultVO> render(
            @PathVariable Long id,
            @Valid @RequestBody DocTemplateRenderRequest request
    ) {
        DocumentOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(docTemplateRenderService.renderTemplate(id, request, operator));
    }

    /**
     * 基于 JSON 行数组批量套打打包 ZIP（自动按份数路由同步 {@code <= 20} 或异步 {@code <= 200}）。
     *
     * @param id      模板主键
     * @param request 批量套打请求参数
     * @return 批量处理回执
     */
    @SaCheckPermission("ext:document:template:render")
    @OperateLog(module = "文档中心", type = OperateTypeEnum.EXPORT, description = "执行 JSON 批量文档套打")
    @PostMapping("/{id:\\d+}/batch-render")
    public Result<DocBatchRenderResultVO> batchRender(
            @PathVariable Long id,
            @Valid @RequestBody DocBatchRenderRequest request
    ) {
        DocumentOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(docTemplateRenderService.batchRenderJson(id, request, operator));
    }

    /**
     * 基于上传的 {@code .xlsx} 或 UTF-8 {@code .csv} 数据文件批量套打打包 ZIP。
     *
     * @param id               模板主键
     * @param file             表格数据文件（限制 5MB 以内）
     * @param outputFormat     输出格式（ORIGINAL / PDF）
     * @param retentionPolicy  产物保留策略
     * @param async            是否优先异步提交
     * @param sealBindingsJson 共享印章绑定 JSON（可选）
     * @param bizType          关联业务域标签
     * @param bizNo            关联业务单据号
     * @return 批量处理回执
     */
    @SaCheckPermission("ext:document:template:render")
    @OperateLog(module = "文档中心", type = OperateTypeEnum.EXPORT, description = "执行文件批量文档套打")
    @PostMapping(value = "/{id:\\d+}/batch-render-file", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<DocBatchRenderResultVO> batchRenderFile(
            @PathVariable Long id,
            @RequestPart("file") MultipartFile file,
            @RequestParam(required = false) String outputFormat,
            @RequestParam(required = false) String retentionPolicy,
            @RequestParam(required = false) Boolean async,
            @RequestParam(required = false) String sealBindingsJson,
            @RequestParam(required = false) String bizType,
            @RequestParam(required = false) String bizNo
    ) {
        DocumentOperatorContext operator = operatorResolver.resolveCurrentOperator();
        byte[] fileBytes = readBoundedTemplateBytes(file);
        DocumentOutputFormat resolvedFormat = "PDF".equalsIgnoreCase(outputFormat)
                ? DocumentOutputFormat.PDF
                : DocumentOutputFormat.ORIGINAL;
        Map<String, Long> sealBindings = parseSealBindingsJson(sealBindingsJson);
        return Result.success(docTemplateRenderService.batchRenderFile(
                id,
                fileBytes,
                file.getOriginalFilename(),
                resolvedFormat,
                retentionPolicy,
                async,
                sealBindings,
                bizType,
                bizNo,
                operator
        ));
    }

    private Map<String, Long> parseSealBindingsJson(String rawJson) {
        if (!StringUtils.hasText(rawJson)) {
            return Collections.emptyMap();
        }
        try {
            Map<String, Long> parsed = objectMapper.readValue(rawJson, SEAL_BINDING_MAP_TYPE);
            return parsed != null ? parsed : Collections.emptyMap();
        } catch (Exception ex) {
            throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_SCHEMA_INVALID, "印章绑定 JSON 格式非法", ex);
        }
    }

    private byte[] readBoundedTemplateBytes(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_FILE_INVALID, "模板上传文件不能为空");
        }
        try {
            return securityGuard.readBoundedBytes(
                    file.getInputStream(),
                    properties.getMaxTemplateBytes(),
                    ExtDocumentResultCode.DOC_TEMPLATE_FILE_INVALID
            );
        } catch (IOException ex) {
            throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_FILE_INVALID, "读取上传模板文件流失败", ex);
        }
    }
}
