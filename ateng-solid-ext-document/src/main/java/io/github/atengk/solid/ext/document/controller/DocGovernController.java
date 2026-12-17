package io.github.atengk.solid.ext.document.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.document.engine.PdfGovernancePipelineEngine;
import io.github.atengk.solid.ext.document.request.DocGovernDecryptRequest;
import io.github.atengk.solid.ext.document.request.DocGovernExecuteRequest;
import io.github.atengk.solid.ext.document.request.DocGovernUploadInitRequest;
import io.github.atengk.solid.ext.document.service.DocGovernService;
import io.github.atengk.solid.ext.document.service.DocGovernUploadService;
import io.github.atengk.solid.ext.document.support.DocumentOperatorContext;
import io.github.atengk.solid.ext.document.vo.DocGovernUploadInitVO;
import io.github.atengk.solid.ext.document.vo.DocGovernUploadPartVO;
import io.github.atengk.solid.ext.document.vo.DocOperationResultVO;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

/**
 * 大 PDF 三模自适应上传、定位底图预览与固定 6 步安全治理控制器（路由前缀：{@code /admin/ext/document/govern}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RestController
@RequestMapping("/admin/ext/document/govern")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.document", name = "enabled", havingValue = "true")
public class DocGovernController {

    private final DocGovernUploadService uploadService;
    private final DocGovernService governService;
    private final PdfGovernancePipelineEngine governanceEngine;
    private final DocumentWebOperatorResolver operatorResolver;

    /**
     * 初始化待治理大 PDF（{@code <= 20MB}）上传会话并裁决三模传输协议。
     *
     * @param request 初始化参数
     * @return 上传令牌及调度参数
     */
    @SaCheckPermission(
            value = {"ext:document:govern:execute", "ext:document:govern:decrypt"},
            mode = SaMode.OR
    )
    @PostMapping("/upload-init")
    public Result<DocGovernUploadInitVO> initUpload(@Valid @RequestBody DocGovernUploadInitRequest request) {
        DocumentOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(uploadService.initUpload(operator, request));
    }

    /**
     * 接收 {@code SERVER_PROXY} 模式原始二进制流分片上传（单片 {@code <= 4MB}，避开全局 Multipart 限制）。
     *
     * @param uploadToken 上传会话令牌
     * @param partNumber  1-based 分片序号
     * @param request     HTTP 原始请求（读取长度头与二进制流）
     * @return 分片回执
     */
    @SaCheckPermission(
            value = {"ext:document:govern:execute", "ext:document:govern:decrypt"},
            mode = SaMode.OR
    )
    @PutMapping(value = "/upload-parts/{uploadToken}/{partNumber:\\d+}", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public Result<DocGovernUploadPartVO> uploadProxyPart(
            @PathVariable String uploadToken,
            @PathVariable int partNumber,
            HttpServletRequest request
    ) throws IOException {
        DocumentOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(uploadService.uploadProxyPart(
                operator,
                uploadToken,
                partNumber,
                request.getContentLengthLong(),
                request.getInputStream()
        ));
    }

    /**
     * 幂等收敛上传会话并渲染指定页（1-based）PNG 可视化定位底图（{@code DPI <= 150}，源口令仅走请求头防落日志）。
     *
     * @param uploadToken    上传会话令牌
     * @param pageNo         目标页码（1-based）
     * @param dpi            可选渲染 DPI（自动夹紧上限）
     * @param sourcePassword 可选源 PDF 口令（通过 {@code X-Pdf-Password} 请求头传递）
     * @param response       HTTP 响应
     */
    @SaCheckPermission("ext:document:govern:execute")
    @GetMapping("/upload-sessions/{uploadToken}/pages/{pageNo:\\d+}/image")
    public void uploadSessionPageImage(
            @PathVariable String uploadToken,
            @PathVariable int pageNo,
            @RequestParam(required = false) Float dpi,
            @RequestHeader(value = "X-Pdf-Password", required = false) String sourcePassword,
            HttpServletResponse response
    ) throws IOException {
        DocumentOperatorContext operator = operatorResolver.resolveCurrentOperator();
        DocGovernUploadService.ResolvedUploadPdf resolved = uploadService.ensureReadyAndLoadPdf(
                operator, uploadToken, sourcePassword
        );
        byte[] pngBytes = governanceEngine.renderPagePng(resolved.pdfBytes(), pageNo, dpi, sourcePassword);
        writePngResponse(response, pngBytes, "page-" + pageNo + ".png");
    }

    /**
     * 执行固定 6 步安全治理管道（支持 {@code uploadToken} 一步原子消费或 {@code sourceRecordId} 二次治理）。
     *
     * @param request 治理执行参数
     * @return 新建归档记录摘要
     */
    @SaCheckPermission("ext:document:govern:execute")
    @OperateLog(module = "文档中心", type = OperateTypeEnum.UPDATE, description = "执行 PDF 六步安全治理")
    @PostMapping("/execute")
    public Result<DocOperationResultVO> execute(@Valid @RequestBody DocGovernExecuteRequest request) {
        DocumentOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(governService.executeGovernance(request, operator));
    }

    /**
     * 执行独立高危 PDF 去密并强制写入剥离口令后的审计台账记录。
     *
     * @param request 去密请求参数
     * @return 新建明文归档记录摘要
     */
    @SaCheckPermission("ext:document:govern:decrypt")
    @OperateLog(module = "文档中心", type = OperateTypeEnum.EXPORT, description = "执行独立高危 PDF 去密")
    @PostMapping("/decrypt")
    public Result<DocOperationResultVO> decrypt(@Valid @RequestBody DocGovernDecryptRequest request) {
        DocumentOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(governService.decryptPdf(request, operator));
    }

    private static void writePngResponse(HttpServletResponse response, byte[] pngBytes, String filename)
            throws IOException {
        response.setContentType(MediaType.IMAGE_PNG_VALUE);
        response.setHeader("Content-Disposition", "inline; filename=\"" + filename + "\"");
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("X-Frame-Options", "SAMEORIGIN");
        response.setContentLength(pngBytes.length);
        response.getOutputStream().write(pngBytes);
        response.getOutputStream().flush();
    }
}
