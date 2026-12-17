package io.github.atengk.solid.ext.document.engine;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.document.enums.ExtDocumentResultCode;
import org.apache.fesod.sheet.FesodSheet;
import org.apache.fesod.sheet.context.AnalysisContext;
import org.apache.fesod.sheet.event.AnalysisEventListener;
import org.springframework.util.StringUtils;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 批量套打表格数据文件（{@code .xlsx} / {@code .csv}）首行表头解析器。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public final class BatchDataSpreadsheetParser {

    private BatchDataSpreadsheetParser() {
    }

    /**
     * 解析上传的 {@code .xlsx}（Fesod）或 UTF-8 {@code .csv} 文件为变量映射行列表。
     *
     * @param fileBytes        文件字节数组
     * @param originalFilename 原始文件名（仅允许 .xlsx 或 .csv）
     * @param maxAllowedRows   允许的最大数据行数上限（超限立即中止并抛出 {@code 124018}）
     * @return 非空数据行列表
     */
    public static List<Map<String, Object>> parseRows(
            byte[] fileBytes,
            String originalFilename,
            int maxAllowedRows
    ) {
        if (fileBytes == null || fileBytes.length == 0) {
            throw new BusinessException(ExtDocumentResultCode.DOC_BATCH_COUNT_EXCEEDED, "批量套打数据文件不能为空");
        }
        String ext = extractExtension(originalFilename);
        int limit = Math.max(1, maxAllowedRows);
        List<Map<String, Object>> rows;
        if ("xlsx".equals(ext)) {
            rows = parseXlsx(fileBytes, limit);
        } else if ("csv".equals(ext)) {
            rows = parseCsv(fileBytes, limit);
        } else {
            throw new BusinessException(
                    ExtDocumentResultCode.DOC_TEMPLATE_FILE_INVALID,
                    "批量套打数据文件仅支持 .xlsx 或 .csv 格式"
            );
        }
        if (rows.isEmpty()) {
            throw new BusinessException(ExtDocumentResultCode.DOC_BATCH_COUNT_EXCEEDED, "批量套打数据文件未包含有效数据行");
        }
        return rows;
    }

    private static List<Map<String, Object>> parseXlsx(byte[] fileBytes, int maxAllowedRows) {
        List<Map<String, Object>> rows = new ArrayList<>();
        Map<Integer, String> headerMap = new LinkedHashMap<>();

        FesodSheet.read(new ByteArrayInputStream(fileBytes), new AnalysisEventListener<Map<Integer, Object>>() {
            @Override
            public void invokeHeadMap(Map<Integer, String> headMap, AnalysisContext context) {
                if (headMap == null) {
                    return;
                }
                for (Map.Entry<Integer, String> entry : headMap.entrySet()) {
                    if (entry.getKey() != null && StringUtils.hasText(entry.getValue())) {
                        headerMap.put(entry.getKey(), entry.getValue().trim());
                    }
                }
            }

            @Override
            public void invoke(Map<Integer, Object> data, AnalysisContext context) {
                if (data == null || data.isEmpty() || headerMap.isEmpty()) {
                    return;
                }
                Map<String, Object> row = new LinkedHashMap<>();
                boolean hasAnyValue = false;
                for (Map.Entry<Integer, String> headerEntry : headerMap.entrySet()) {
                    Object cellVal = data.get(headerEntry.getKey());
                    if (cellVal != null && StringUtils.hasText(String.valueOf(cellVal))) {
                        hasAnyValue = true;
                        row.put(headerEntry.getValue(), String.valueOf(cellVal).trim());
                    } else {
                        row.put(headerEntry.getValue(), "");
                    }
                }
                if (!hasAnyValue) {
                    return;
                }
                if (rows.size() >= maxAllowedRows) {
                    throw new BusinessException(
                            ExtDocumentResultCode.DOC_BATCH_COUNT_EXCEEDED,
                            "批量套打份数超出当前模式允许上限（" + maxAllowedRows + " 份）"
                    );
                }
                rows.add(row);
            }

            @Override
            public void doAfterAllAnalysed(AnalysisContext context) {
                // 无需额外收尾
            }
        }).sheet().doRead();

        return rows;
    }

    private static List<Map<String, Object>> parseCsv(byte[] fileBytes, int maxAllowedRows) {
        String content = new String(fileBytes, StandardCharsets.UTF_8);
        if (!content.isEmpty() && content.charAt(0) == '\uFEFF') {
            content = content.substring(1);
        }
        List<List<String>> matrix = parseRfc4180Csv(content);
        if (matrix.isEmpty()) {
            return List.of();
        }
        List<String> headers = matrix.get(0);
        if (headers.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i < matrix.size(); i++) {
            List<String> cells = matrix.get(i);
            Map<String, Object> row = new LinkedHashMap<>();
            boolean hasAnyValue = false;
            for (int c = 0; c < headers.size(); c++) {
                String headerName = headers.get(c) != null ? headers.get(c).trim() : "";
                if (headerName.isEmpty()) {
                    continue;
                }
                String value = c < cells.size() && cells.get(c) != null ? cells.get(c).trim() : "";
                if (!value.isEmpty()) {
                    hasAnyValue = true;
                }
                row.put(headerName, value);
            }
            if (!hasAnyValue) {
                continue;
            }
            if (rows.size() >= maxAllowedRows) {
                throw new BusinessException(
                        ExtDocumentResultCode.DOC_BATCH_COUNT_EXCEEDED,
                        "批量套打份数超出当前模式允许上限（" + maxAllowedRows + " 份）"
                );
            }
            rows.add(row);
        }
        return rows;
    }

    private static List<List<String>> parseRfc4180Csv(String content) {
        List<List<String>> records = new ArrayList<>();
        List<String> currentRow = new ArrayList<>();
        StringBuilder currentField = new StringBuilder();
        boolean inQuotes = false;
        int len = content.length();

        for (int i = 0; i < len; i++) {
            char ch = content.charAt(i);
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < len && content.charAt(i + 1) == '"') {
                        currentField.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    currentField.append(ch);
                }
                continue;
            }
            if (ch == '"') {
                inQuotes = true;
            } else if (ch == ',') {
                currentRow.add(currentField.toString());
                currentField.setLength(0);
            } else if (ch == '\r' || ch == '\n') {
                if (ch == '\r' && i + 1 < len && content.charAt(i + 1) == '\n') {
                    i++;
                }
                currentRow.add(currentField.toString());
                currentField.setLength(0);
                if (!isAllBlank(currentRow)) {
                    records.add(currentRow);
                }
                currentRow = new ArrayList<>();
            } else {
                currentField.append(ch);
            }
        }
        if (currentField.length() > 0 || !currentRow.isEmpty()) {
            currentRow.add(currentField.toString());
            if (!isAllBlank(currentRow)) {
                records.add(currentRow);
            }
        }
        return records;
    }

    private static boolean isAllBlank(List<String> row) {
        for (String cell : row) {
            if (StringUtils.hasText(cell)) {
                return false;
            }
        }
        return true;
    }

    private static String extractExtension(String filename) {
        if (!StringUtils.hasText(filename)) {
            return "";
        }
        int dotIdx = filename.lastIndexOf('.');
        if (dotIdx <= 0 || dotIdx == filename.length() - 1) {
            return "";
        }
        return filename.substring(dotIdx + 1).trim().toLowerCase(Locale.ROOT);
    }
}
