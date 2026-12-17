package io.github.atengk.solid.ext.document.engine;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.spi.document.DocumentOutputFormat;
import io.github.atengk.solid.common.spi.task.AsyncTaskCommitMode;
import io.github.atengk.solid.common.spi.task.AsyncTaskResultSummary;
import io.github.atengk.solid.common.spi.task.AsyncTaskType;
import io.github.atengk.solid.common.spi.task.SolidAsyncTaskContext;
import io.github.atengk.solid.common.spi.task.SolidAsyncTaskHandler;
import io.github.atengk.solid.ext.document.enums.ExtDocumentResultCode;
import io.github.atengk.solid.ext.document.properties.SolidExtDocumentProperties;
import io.github.atengk.solid.ext.document.service.DocTemplateRenderService;
import lombok.RequiredArgsConstructor;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 可选桥接异步任务中心的批量套打打包处理器（任务编码：{@code ext_doc_batch_render}）。
 * <p>
 * 仅依赖 {@code common/spi/task} 纯契约实现零耦合软桥接；严禁持有任何 Web 会话或 Servlet 引用，
 * 且在参数规范化期再次硬拦截任何敏感 PDF 口令字段防止进入异步任务持久化表。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RequiredArgsConstructor
public class DocBatchRenderAsyncTaskHandler implements SolidAsyncTaskHandler {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };
    private static final TypeReference<List<Map<String, Object>>> ROW_LIST_TYPE = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, Long>> SEAL_MAP_TYPE = new TypeReference<>() {
    };

    private final SolidExtDocumentProperties properties;
    private final DocTemplateRenderService renderService;
    private final ObjectMapper objectMapper;

    @Override
    public String getTaskCode() {
        return DocTemplateRenderService.ASYNC_BATCH_TASK_CODE;
    }

    @Override
    public String getDisplayName() {
        return "文档批量套打打包";
    }

    @Override
    public AsyncTaskType getTaskType() {
        return AsyncTaskType.EXPORT;
    }

    @Override
    public AsyncTaskCommitMode getCommitMode() {
        return AsyncTaskCommitMode.READ_ONLY;
    }

    @Override
    public String getRequiredPermission() {
        return "ext:document:template:render";
    }

    @Override
    public boolean isSourceFileRequired() {
        return false;
    }

    @Override
    public int getMaxRows() {
        return properties != null && properties.getAsyncBatchMaxCount() > 0
                ? properties.getAsyncBatchMaxCount()
                : 200;
    }

    @Override
    public String normalizeAndValidateParams(String rawParamsJson) {
        Map<String, Object> parsed = parseJsonMap(rawParamsJson);
        if (DocumentParamsSanitizer.containsAnyPasswordKey(parsed)) {
            throw new BusinessException(ExtDocumentResultCode.DOC_ASYNC_BATCH_PASSWORD_FORBIDDEN);
        }
        List<Map<String, Object>> rows = extractRows(parsed);
        if (CollectionUtils.isEmpty(rows) || rows.size() > getMaxRows()) {
            throw new BusinessException(
                    ExtDocumentResultCode.DOC_BATCH_COUNT_EXCEEDED,
                    "异步批量套打份数须介于 1 ~ " + getMaxRows() + " 份"
            );
        }
        return rawParamsJson;
    }

    @Override
    public String formatDisplayParams(Long tenantId, String normalizedParamsJson) {
        Map<String, Object> parsed = parseJsonMap(normalizedParamsJson);
        Map<String, Object> display = new LinkedHashMap<>();
        display.put("templateId", parsed.get("templateId"));
        display.put("templateCode", parsed.get("templateCode"));
        display.put("outputFormat", parsed.get("outputFormat"));
        display.put("retentionPolicy", parsed.get("retentionPolicy"));
        Object rawRows = parsed.get("rows");
        display.put("rowCount", rawRows instanceof List<?> list ? list.size() : 0);
        try {
            return objectMapper.writeValueAsString(display);
        } catch (Exception ex) {
            return "{}";
        }
    }

    @Override
    public void execute(SolidAsyncTaskContext context) throws Exception {
        Map<String, Object> parsed = parseJsonMap(context.getParamsJson());
        if (DocumentParamsSanitizer.containsAnyPasswordKey(parsed)) {
            throw new BusinessException(ExtDocumentResultCode.DOC_ASYNC_BATCH_PASSWORD_FORBIDDEN);
        }
        Long templateId = parseLong(parsed.get("templateId"));
        if (templateId == null || templateId <= 0L) {
            throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_NOT_FOUND);
        }
        List<Map<String, Object>> rows = extractRows(parsed);
        if (CollectionUtils.isEmpty(rows)) {
            throw new BusinessException(ExtDocumentResultCode.DOC_BATCH_COUNT_EXCEEDED, "批量套打数据行不能为空");
        }
        Map<String, Long> sealBindings = parsed.get("sealBindings") != null
                ? objectMapper.convertValue(parsed.get("sealBindings"), SEAL_MAP_TYPE)
                : Collections.emptyMap();
        DocumentOutputFormat outputFormat = parseOutputFormat(parsed.get("outputFormat"));
        String templateCode = parsed.get("templateCode") != null ? String.valueOf(parsed.get("templateCode")) : "doc";

        int total = rows.size();
        context.reportTotal(total);
        context.writeArtifact(
                templateCode + "_batch_" + total + ".zip",
                "application/zip",
                out -> renderService.executeBatchRenderToZipStream(
                        context.getTenantId(),
                        context.getOperatorUserId(),
                        context.getOperatorUsername(),
                        context.getOperatorUsername(),
                        templateId,
                        rows,
                        sealBindings,
                        outputFormat,
                        null,
                        out,
                        context::throwIfCancelled,
                        (done, sum) -> context.reportProgress(done, done, 0, "已完成 " + done + "/" + sum + " 份文档")
                )
        );
        context.setResultSummary(new AsyncTaskResultSummary(
                total, total, total, 0, false, List.of(), Map.of("templateCode", templateCode)
        ));
    }

    private Map<String, Object> parseJsonMap(String rawJson) {
        if (!StringUtils.hasText(rawJson)) {
            throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_SCHEMA_INVALID, "异步批量任务参数不能为空");
        }
        try {
            return objectMapper.readValue(rawJson, MAP_TYPE);
        } catch (Exception ex) {
            throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_SCHEMA_INVALID, "异步批量任务参数格式非法", ex);
        }
    }

    private List<Map<String, Object>> extractRows(Map<String, Object> parsed) {
        Object rawRows = parsed.get("rows");
        if (rawRows == null) {
            return Collections.emptyList();
        }
        return objectMapper.convertValue(rawRows, ROW_LIST_TYPE);
    }

    private static Long parseLong(Object value) {
        if (value instanceof Number n) {
            return n.longValue();
        }
        if (value instanceof String s && StringUtils.hasText(s)) {
            try {
                return Long.parseLong(s.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static DocumentOutputFormat parseOutputFormat(Object raw) {
        if (raw == null) {
            return DocumentOutputFormat.ORIGINAL;
        }
        String text = String.valueOf(raw).trim();
        return "PDF".equalsIgnoreCase(text) ? DocumentOutputFormat.PDF : DocumentOutputFormat.ORIGINAL;
    }
}
