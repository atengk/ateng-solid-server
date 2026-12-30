package io.github.atengk.solid.ext.document.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.document.request.DocPrintAuditRequest;
import io.github.atengk.solid.ext.document.request.DocRecordPageQuery;
import io.github.atengk.solid.ext.document.service.DocRecordService;
import io.github.atengk.solid.ext.document.support.DocumentOperatorContext;
import io.github.atengk.solid.ext.document.vo.DocPrintAuditVO;
import io.github.atengk.solid.ext.document.vo.DocRecordDetailVO;
import io.github.atengk.solid.ext.document.vo.DocRecordDownloadUrlVO;
import io.github.atengk.solid.ext.document.vo.DocRecordPageItemVO;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * 文档生成与治理只读不可篡改归档台账、零凭据预览流及短链下载控制器（路由前缀：{@code /admin/ext/document/records}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RestController
@RequestMapping("/admin/ext/document/records")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.document", name = "enabled", havingValue = "true")
public class DocRecordController {

    private final DocRecordService docRecordService;
    private final DocumentWebOperatorResolver operatorResolver;

    /**
     * 分页查询文档处理与治理归档台账（无 {@code record:list-all} 权限仅查本人记录）。
     *
     * @param query 分页与筛选参数
     * @return 标准分页结果
     */
    @SaCheckPermission("ext:document:record:query")
    @GetMapping("/page")
    public Result<PageResult<DocRecordPageItemVO>> page(@Valid DocRecordPageQuery query) {
        DocumentOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(docRecordService.pageRecords(query, operator));
    }

    /**
     * 查询单条文档处理与治理归档台账详情（含脱敏参数快照）。
     *
     * @param id 台账主键
     * @return 台账详情视图
     */
    @SaCheckPermission("ext:document:record:query")
    @GetMapping("/{id:\\d+}")
    public Result<DocRecordDetailVO> detail(@PathVariable Long id) {
        DocumentOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(docRecordService.getRecordDetail(id, operator));
    }

    /**
     * 零凭据同源预览或受权下载归档产物二进制流（跨人访问强校 {@code record:download-any}，已清理返回 {@code 124021}）。
     *
     * @param id       台账主键
     * @param download 是否以附件下载模式输出（默认 {@code false} 使用 {@code inline}）
     * @param response HTTP 响应
     */
    @SaCheckPermission("ext:document:record:query")
    @OperateLog(module = "文档中心", type = OperateTypeEnum.EXPORT, description = "预览或下载归档文档产物")
    @GetMapping("/{id:\\d+}/preview")
    public void preview(
            @PathVariable Long id,
            @RequestParam(required = false, defaultValue = "false") boolean download,
            HttpServletResponse response
    ) throws IOException {
        DocumentOperatorContext operator = operatorResolver.resolveCurrentOperator();
        DocRecordService.RecordBinaryContent content = docRecordService.loadRecordPreview(id, operator);
        String dispositionType = download ? "attachment" : "inline";
        String safeName = sanitizeHeaderFilename(content.filename());
        String encodedName = URLEncoder.encode(safeName, StandardCharsets.UTF_8).replace("+", "%20");
        response.setContentType(content.contentType());
        response.setHeader(
                "Content-Disposition",
                dispositionType + "; filename=\"" + safeName + "\"; filename*=UTF-8''" + encodedName
        );
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("X-Frame-Options", "SAMEORIGIN");
        response.setContentLength(content.bytes().length);
        response.getOutputStream().write(content.bytes());
        response.getOutputStream().flush();
    }

    /**
     * 渲染既有 PDF 归档记录的指定页（1-based）PNG 可视化定位底图（源口令仅走请求头防落日志）。
     *
     * @param id             台账主键
     * @param pageNo         目标页码（1-based）
     * @param dpi            可选渲染 DPI（自动夹紧上限）
     * @param sourcePassword 可选源 PDF 口令（通过 {@code X-Pdf-Password} 请求头传递）
     * @param response       HTTP 响应
     */
    @SaCheckPermission("ext:document:record:query")
    @GetMapping("/{id:\\d+}/pages/{pageNo:\\d+}/image")
    public void pageImage(
            @PathVariable Long id,
            @PathVariable int pageNo,
            @RequestParam(required = false) Float dpi,
            @RequestHeader(value = "X-Pdf-Password", required = false) String sourcePassword,
            HttpServletResponse response
    ) throws IOException {
        DocumentOperatorContext operator = operatorResolver.resolveCurrentOperator();
        byte[] pngBytes = docRecordService.renderRecordPageImage(id, pageNo, dpi, sourcePassword, operator);
        response.setContentType(MediaType.IMAGE_PNG_VALUE);
        response.setHeader("Content-Disposition", "inline; filename=\"record-" + id + "-p" + pageNo + ".png\"");
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("X-Frame-Options", "SAMEORIGIN");
        response.setContentLength(pngBytes.length);
        response.getOutputStream().write(pngBytes);
        response.getOutputStream().flush();
    }

    /**
     * 现签 5 分钟短 TTL {@code attachment} 预签名下载链接（本地驱动自动平滑回退同源受权端点）。
     *
     * @param id 台账主键
     * @return 下载链接视图
     */
    @SaCheckPermission("ext:document:record:query")
    @OperateLog(module = "文档中心", type = OperateTypeEnum.EXPORT, description = "签发归档文档短链下载地址")
    @GetMapping("/{id:\\d+}/download-url")
    public Result<DocRecordDownloadUrlVO> downloadUrl(@PathVariable Long id) {
        DocumentOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(docRecordService.issueDownloadUrl(id, operator));
    }

    /**
     * 上报单据本机原生 PDF 直打防重审计回执（权限对齐 {@code download-any}，支持模板硬上限原子扣减）。
     *
     * @param id      台账主键
     * @param request 可选打印份数与打印机名称参数
     * @return 打印防重审计回执视图
     */
    @SaCheckPermission("ext:document:record:query")
    @OperateLog(module = "文档中心", type = OperateTypeEnum.UPDATE, description = "上报文档本机打印防重审计回执")
    @PostMapping("/{id:\\d+}/print-audit")
    public Result<DocPrintAuditVO> printAudit(
            @PathVariable Long id,
            @RequestBody(required = false) DocPrintAuditRequest request
    ) {
        DocumentOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(docRecordService.auditRecordPrint(id, request, operator));
    }

    private static String sanitizeHeaderFilename(String raw) {
        if (raw == null || raw.isBlank()) {
            return "document";
        }
        return raw.replace("\r", "").replace("\n", "").replace("\"", "_");
    }
}
