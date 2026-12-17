package io.github.atengk.solid.ext.document.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.document.enums.ExtDocumentResultCode;
import io.github.atengk.solid.ext.document.properties.SolidExtDocumentProperties;
import io.github.atengk.solid.ext.document.request.DocSealPageQuery;
import io.github.atengk.solid.ext.document.request.DocSealUpdateRequest;
import io.github.atengk.solid.ext.document.request.DocStatusUpdateRequest;
import io.github.atengk.solid.ext.document.service.DocSealService;
import io.github.atengk.solid.ext.document.support.DocumentOperatorContext;
import io.github.atengk.solid.ext.document.support.DocumentSecurityGuard;
import io.github.atengk.solid.ext.document.vo.DocSealOptionVO;
import io.github.atengk.solid.ext.document.vo.DocSealPageItemVO;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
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
import java.math.BigDecimal;
import java.util.List;

/**
 * 双域视觉印章素材管理与同源图像流控制器（路由前缀：{@code /admin/ext/document/seals}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RestController
@RequestMapping("/admin/ext/document/seals")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.document", name = "enabled", havingValue = "true")
public class DocSealController {

    private final DocSealService docSealService;
    private final DocumentWebOperatorResolver operatorResolver;
    private final DocumentSecurityGuard securityGuard;
    private final SolidExtDocumentProperties properties;

    /**
     * 分页查询当前租户公章及本人个人签名章（严禁返回他人个人印章）。
     *
     * @param query 分页与筛选参数
     * @return 标准分页结果
     */
    @SaCheckPermission("ext:document:seal:query")
    @GetMapping("/page")
    public Result<PageResult<DocSealPageItemVO>> page(@Valid DocSealPageQuery query) {
        DocumentOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(docSealService.pageSeals(query, operator));
    }

    /**
     * 查询套打或盖章下拉可用的启用态视觉印章列表（公章 + 本人个人章）。
     *
     * @return 可用启用印章列表
     */
    @SaCheckPermission(
            value = {"ext:document:template:render", "ext:document:govern:execute"},
            mode = SaMode.OR
    )
    @GetMapping("/available")
    public Result<List<DocSealOptionVO>> available() {
        DocumentOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(docSealService.listAvailableSeals(operator));
    }

    /**
     * 同源鉴权输出视觉印章 PNG / WEBP 原图流（禁止任何人窥视他人 {@code PERSONAL} 印章）。
     *
     * @param id       印章主键
     * @param response HTTP 响应对象
     */
    @SaCheckPermission("ext:document:seal:query")
    @GetMapping("/{id:\\d+}/image")
    public void image(@PathVariable Long id, HttpServletResponse response) throws IOException {
        DocumentOperatorContext operator = operatorResolver.resolveCurrentOperator();
        DocSealService.SealImageContent content = docSealService.loadSealImage(id, operator);
        response.setContentType(content.contentType());
        response.setHeader("Content-Disposition", "inline; filename=\"" + content.filename() + "\"");
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("X-Frame-Options", "SAMEORIGIN");
        response.setContentLength(content.bytes().length);
        response.getOutputStream().write(content.bytes());
        response.getOutputStream().flush();
    }

    /**
     * Multipart 上传新增视觉印章（限 2MB 以内 PNG/WEBP，按作用域校验个人自管或租户公章管理权限）。
     *
     * @param file            印章图片文件
     * @param sealCode        印章编码
     * @param sealName        印章名称
     * @param sealScope       作用域（TENANT_PUBLIC / PERSONAL）
     * @param defaultWidthPt  默认盖章宽度（pt）
     * @param defaultHeightPt 默认盖章高度（pt）
     * @param remark          备注说明
     * @return 新建印章视图
     */
    @SaCheckPermission(
            value = {"ext:document:seal:personal", "ext:document:seal:manage"},
            mode = SaMode.OR
    )
    @OperateLog(module = "文档中心", type = OperateTypeEnum.INSERT, description = "上传新建视觉印章")
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<DocSealPageItemVO> create(
            @RequestPart("file") MultipartFile file,
            @RequestParam String sealCode,
            @RequestParam String sealName,
            @RequestParam String sealScope,
            @RequestParam(required = false) BigDecimal defaultWidthPt,
            @RequestParam(required = false) BigDecimal defaultHeightPt,
            @RequestParam(required = false) String remark
    ) {
        DocumentOperatorContext operator = operatorResolver.resolveCurrentOperator();
        byte[] fileBytes = readBoundedSealBytes(file);
        return Result.success(docSealService.createSeal(
                fileBytes,
                file.getOriginalFilename(),
                file.getContentType(),
                sealCode,
                sealName,
                sealScope,
                defaultWidthPt,
                defaultHeightPt,
                remark,
                operator
        ));
    }

    /**
     * 编辑视觉印章名称、默认盖章尺寸及备注。
     *
     * @param id      印章主键
     * @param request 更新参数
     * @return 更新后印章视图
     */
    @SaCheckPermission(
            value = {"ext:document:seal:personal", "ext:document:seal:manage"},
            mode = SaMode.OR
    )
    @OperateLog(module = "文档中心", type = OperateTypeEnum.UPDATE, description = "更新视觉印章信息")
    @PutMapping("/{id:\\d+}")
    public Result<DocSealPageItemVO> update(
            @PathVariable Long id,
            @Valid @RequestBody DocSealUpdateRequest request
    ) {
        DocumentOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(docSealService.updateSeal(id, request, operator));
    }

    /**
     * 切换视觉印章启用/停用状态。
     *
     * @param id      印章主键
     * @param request 目标状态参数
     * @return 更新后印章视图
     */
    @SaCheckPermission(
            value = {"ext:document:seal:personal", "ext:document:seal:manage"},
            mode = SaMode.OR
    )
    @OperateLog(module = "文档中心", type = OperateTypeEnum.UPDATE, description = "切换视觉印章状态")
    @PutMapping("/{id:\\d+}/status")
    public Result<DocSealPageItemVO> updateStatus(
            @PathVariable Long id,
            @Valid @RequestBody DocStatusUpdateRequest request
    ) {
        DocumentOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(docSealService.updateSealStatus(id, request, operator));
    }

    /**
     * 批量软删除视觉印章并清理对象存储图片资产。
     *
     * @param ids 逗号分隔的印章主键列表
     * @return 空成功响应
     */
    @SaCheckPermission(
            value = {"ext:document:seal:personal", "ext:document:seal:manage"},
            mode = SaMode.OR
    )
    @OperateLog(module = "文档中心", type = OperateTypeEnum.DELETE, description = "删除视觉印章")
    @DeleteMapping("/{ids}")
    public Result<Void> delete(@PathVariable String ids) {
        DocumentOperatorContext operator = operatorResolver.resolveCurrentOperator();
        docSealService.deleteSeals(ids, operator);
        return Result.success();
    }

    private byte[] readBoundedSealBytes(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ExtDocumentResultCode.DOC_SEAL_FILE_INVALID, "视觉印章文件不能为空");
        }
        try {
            return securityGuard.readBoundedBytes(
                    file.getInputStream(),
                    properties.getMaxSealBytes(),
                    ExtDocumentResultCode.DOC_SEAL_FILE_INVALID
            );
        } catch (IOException ex) {
            throw new BusinessException(ExtDocumentResultCode.DOC_SEAL_FILE_INVALID, "读取视觉印章文件流失败", ex);
        }
    }
}
