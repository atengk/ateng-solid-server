package io.github.atengk.solid.ext.i18n.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.excel.util.ExcelWebUtil;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.boot.web.ratelimit.annotation.LimitType;
import io.github.atengk.boot.web.ratelimit.annotation.RateLimiter;
import io.github.atengk.solid.ext.i18n.enums.ExtI18nResultCode;
import io.github.atengk.solid.ext.i18n.excel.I18nMessageExcelRow;
import io.github.atengk.solid.ext.i18n.request.I18nJsonImportRequest;
import io.github.atengk.solid.ext.i18n.request.I18nMessageExportQuery;
import io.github.atengk.solid.ext.i18n.service.I18nMessageTransferService;
import io.github.atengk.solid.ext.i18n.service.I18nMessageTransferService.ExportJsonPayload;
import io.github.atengk.solid.ext.i18n.service.I18nMessageTransferService.PreparedExcelExport;
import io.github.atengk.solid.ext.i18n.support.I18nImportFeedbackStore.FeedbackFile;
import io.github.atengk.solid.ext.i18n.support.I18nOperatorContext;
import io.github.atengk.solid.ext.i18n.vo.I18nImportResultVO;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 动态多语言词条 JSON/Excel 原子导入导出与错误反馈工作簿下载控制器（路由前缀：{@code /admin/ext/i18n/messages}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RestController
@RequestMapping("/admin/ext/i18n/messages")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.i18n", name = "enabled", havingValue = "true")
public class I18nMessageTransferController {

    private static final int STREAMING_EXPORT_PAGE_SIZE = 500;
    private static final ObjectMapper FALLBACK_OBJECT_MAPPER = new ObjectMapper();

    private final I18nMessageTransferService transferService;
    private final I18nWebOperatorResolver operatorResolver;
    private final ObjectProvider<ObjectMapper> objectMapperProvider;

    /**
     * 通过 {@code multipart/form-data} 上传 {@code .json} 语言包文件执行整批原子校验导入。
     *
     * @param file             上传 JSON 文件
     * @param localeCode       目标语种标签
     * @param category         词条分类（缺省 {@code UI}）
     * @param conflictStrategy 冲突处理策略（{@code OVERWRITE}/{@code SKIP}）
     * @return 原子导入结果明细
     */
    @SaCheckPermission("ext:i18n:message-import")
    @RateLimiter(limitType = LimitType.USER, key = "'ext:i18n:message:import-json'", count = 10, time = 60)
    @OperateLog(module = "多语言管理", type = OperateTypeEnum.IMPORT, description = "文件上传导入 JSON 语言包", saveParams = false, saveResult = false)
    @PostMapping(value = "/import/json", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<I18nImportResultVO> importJsonFile(
            @RequestParam(value = "file", required = false) MultipartFile file,
            @RequestParam(value = "localeCode", required = false) String localeCode,
            @RequestParam(value = "category", required = false, defaultValue = "UI") String category,
            @RequestParam(value = "conflictStrategy", required = false, defaultValue = "OVERWRITE") String conflictStrategy
    ) {
        I18nOperatorContext operator = operatorResolver.resolveRequiredOperator();
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ExtI18nResultCode.INVALID_IMPORT_PAYLOAD, "请上传非空 JSON 语言包文件");
        }
        String originalFilename = file.getOriginalFilename();
        if (StringUtils.hasText(originalFilename)
                && !originalFilename.trim().toLowerCase(Locale.ROOT).endsWith(".json")) {
            throw new BusinessException(ExtI18nResultCode.INVALID_IMPORT_PAYLOAD, "仅支持导入 .json 格式语言包文件");
        }
        byte[] jsonBytes = readMultipartBytes(file, "JSON");
        return Result.success(transferService.importJson(localeCode, category, conflictStrategy, jsonBytes, operator));
    }

    /**
     * 通过 {@code application/json} 请求体提交结构化对象或原始 JSON 文本执行整批原子校验导入。
     *
     * @param request JSON 导入请求载荷
     * @return 原子导入结果明细
     */
    @SaCheckPermission("ext:i18n:message-import")
    @RateLimiter(limitType = LimitType.USER, key = "'ext:i18n:message:import-json'", count = 10, time = 60)
    @OperateLog(module = "多语言管理", type = OperateTypeEnum.IMPORT, description = "报文导入 JSON 语言包", saveParams = false, saveResult = false)
    @PostMapping(value = "/import/json", consumes = MediaType.APPLICATION_JSON_VALUE)
    public Result<I18nImportResultVO> importJsonPayload(@Valid @RequestBody I18nJsonImportRequest request) {
        I18nOperatorContext operator = operatorResolver.resolveRequiredOperator();
        byte[] jsonBytes = extractJsonBytes(request);
        return Result.success(transferService.importJson(
                request.getLocaleCode(),
                request.getCategory(),
                request.getConflictStrategy(),
                jsonBytes,
                operator
        ));
    }

    /**
     * 导出指定语种的 JSON 语言包（支持 {@code FLAT}/{@code NESTED} 格式与 {@code EFFECTIVE}/{@code OVERRIDE_ONLY} 范围）。
     *
     * @param localeCode 目标语种标签
     * @param category   可选分类过滤
     * @param format     输出结构（{@code FLAT} 或 {@code NESTED}）
     * @param scope      导出范围（{@code EFFECTIVE} 或 {@code OVERRIDE_ONLY}）
     * @return UTF-8 JSON 附件下载响应
     */
    @SaCheckPermission("ext:i18n:message-export")
    @RateLimiter(limitType = LimitType.USER, key = "'ext:i18n:message:export-json'", count = 20, time = 60)
    @OperateLog(module = "多语言管理", type = OperateTypeEnum.EXPORT, description = "导出 JSON 语言包", saveResult = false)
    @GetMapping("/export/json")
    public ResponseEntity<byte[]> exportJson(
            @RequestParam("localeCode") String localeCode,
            @RequestParam(value = "category", required = false) String category,
            @RequestParam(value = "format", required = false, defaultValue = "NESTED") String format,
            @RequestParam(value = "scope", required = false, defaultValue = "EFFECTIVE") String scope
    ) {
        I18nOperatorContext operator = operatorResolver.resolveRequiredOperator();
        ExportJsonPayload payload = transferService.exportJson(localeCode, category, format, scope, operator);
        HttpHeaders headers = createJsonDownloadHeaders(payload.filename(), payload.content().length);
        return ResponseEntity.ok()
                .headers(headers)
                .body(payload.content());
    }

    /**
     * 上传 {@code .xlsx} 工作簿执行整批原子校验导入，存在校验错误时零入库并生成标红批注反馈下载令牌。
     *
     * @param file             上传 Excel 工作簿
     * @param defaultLocale    可选默认语种兜底
     * @param conflictStrategy 冲突处理策略（{@code OVERWRITE}/{@code SKIP}）
     * @return 原子导入结果与可选反馈令牌
     */
    @SaCheckPermission("ext:i18n:message-import")
    @RateLimiter(limitType = LimitType.USER, key = "'ext:i18n:message:import-excel'", count = 10, time = 60)
    @OperateLog(module = "多语言管理", type = OperateTypeEnum.IMPORT, description = "批量导入 Excel 多语言词条", saveParams = false, saveResult = false)
    @PostMapping(value = "/import/excel", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<I18nImportResultVO> importExcel(
            @RequestParam(value = "file", required = false) MultipartFile file,
            @RequestParam(value = "defaultLocale", required = false) String defaultLocale,
            @RequestParam(value = "conflictStrategy", required = false, defaultValue = "OVERWRITE") String conflictStrategy
    ) {
        I18nOperatorContext operator = operatorResolver.resolveRequiredOperator();
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ExtI18nResultCode.INVALID_IMPORT_PAYLOAD, "请上传非空 Excel 文件");
        }
        byte[] excelBytes = readMultipartBytes(file, "Excel");
        return Result.success(transferService.importExcel(
                file.getOriginalFilename(),
                excelBytes,
                defaultLocale,
                conflictStrategy,
                operator
        ));
    }

    /**
     * 流式分页导出多语言词条双视角台账或缺失待补译对照模板工作簿。
     *
     * @param response HTTP 响应对象
     * @param query    导出筛选与模式参数
     */
    @SaCheckPermission("ext:i18n:message-export")
    @RateLimiter(limitType = LimitType.USER, key = "'ext:i18n:message:export-excel'", count = 10, time = 60)
    @OperateLog(module = "多语言管理", type = OperateTypeEnum.EXPORT, description = "导出 Excel 多语言词条或缺失模板", saveResult = false)
    @GetMapping("/export/excel")
    public void exportExcel(
            HttpServletResponse response,
            @Valid I18nMessageExportQuery query
    ) {
        I18nOperatorContext operator = operatorResolver.resolveRequiredOperator();
        PreparedExcelExport prepared = transferService.prepareExcelExport(query, operator);
        List<I18nMessageExcelRow> allRows = prepared.rows();
        ExcelWebUtil.exportStreaming(
                response,
                prepared.filename(),
                prepared.sheetName(),
                I18nMessageExcelRow.class,
                pageNum -> slicePage(allRows, pageNum, STREAMING_EXPORT_PAGE_SIZE)
        );
    }

    /**
     * 下载 Excel 词条导入校验失败生成的单元格标红批注反馈工作簿（强校验操作人归属及租户隔离）。
     *
     * @param token 反馈工作簿一次性下载令牌
     * @return 错误批注工作簿二进制下载流
     */
    @SaCheckPermission("ext:i18n:message-import")
    @GetMapping("/import/feedback/{token}")
    public ResponseEntity<byte[]> downloadFeedback(@PathVariable("token") String token) {
        I18nOperatorContext operator = operatorResolver.resolveRequiredOperator();
        FeedbackFile feedback = transferService.loadFeedbackFile(token, operator);
        return ResponseEntity.ok()
                .headers(ExcelWebUtil.createDownloadHeaders(feedback.filename()))
                .body(feedback.content());
    }

    private byte[] extractJsonBytes(I18nJsonImportRequest request) {
        if (request == null) {
            return new byte[0];
        }
        if (StringUtils.hasText(request.getRawJson())) {
            return request.getRawJson().getBytes(StandardCharsets.UTF_8);
        }
        if (request.getPayload() != null) {
            ObjectMapper mapper = objectMapperProvider.getIfAvailable(() -> FALLBACK_OBJECT_MAPPER);
            try {
                return mapper.writeValueAsBytes(request.getPayload());
            } catch (JsonProcessingException ex) {
                throw new BusinessException(ExtI18nResultCode.INVALID_IMPORT_PAYLOAD, "JSON 载荷序列化失败", ex);
            }
        }
        return new byte[0];
    }

    private static byte[] readMultipartBytes(MultipartFile file, String label) {
        try {
            return file.getBytes();
        } catch (IOException ex) {
            throw new BusinessException(ExtI18nResultCode.INVALID_IMPORT_PAYLOAD, "读取上传的 " + label + " 文件失败", ex);
        }
    }

    private static HttpHeaders createJsonDownloadHeaders(String filename, long contentLength) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentDisposition(
                ContentDisposition.attachment().filename(filename, StandardCharsets.UTF_8).build()
        );
        headers.setContentType(new MediaType(MediaType.APPLICATION_JSON, StandardCharsets.UTF_8));
        headers.setContentLength(contentLength);
        headers.setCacheControl(CacheControl.noStore());
        headers.setPragma("no-cache");
        headers.setExpires(0L);
        return headers;
    }

    private static PageResult<I18nMessageExcelRow> slicePage(
            List<I18nMessageExcelRow> rows,
            int pageNum,
            int pageSize
    ) {
        if (rows == null || rows.isEmpty()) {
            return PageResult.of(Collections.emptyList(), 0L, pageNum, pageSize, 0L);
        }
        long total = rows.size();
        long pages = (total + pageSize - 1L) / pageSize;
        int fromIndex = Math.max(0, (pageNum - 1) * pageSize);
        if (fromIndex >= rows.size()) {
            return PageResult.of(Collections.emptyList(), total, pageNum, pageSize, pages);
        }
        int toIndex = Math.min(rows.size(), fromIndex + pageSize);
        return PageResult.of(rows.subList(fromIndex, toIndex), total, pageNum, pageSize, pages);
    }
}
