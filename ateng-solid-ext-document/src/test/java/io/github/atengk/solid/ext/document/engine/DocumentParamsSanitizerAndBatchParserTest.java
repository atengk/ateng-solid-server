package io.github.atengk.solid.ext.document.engine;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.spi.document.DocumentGovernanceSpec;
import io.github.atengk.solid.common.spi.document.DocumentSecuritySpec;
import io.github.atengk.solid.ext.document.enums.ExtDocumentResultCode;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link DocumentParamsSanitizer} 敏感口令剥离截断与 {@link BatchDataSpreadsheetParser} 表格解析单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class DocumentParamsSanitizerAndBatchParserTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    @DisplayName("脱敏快照须彻底剥离全部 7 项口令键并将超长文本截断为 512 字符")
    void shouldStripAllPasswordKeysAndTruncateValues() {
        String longText = "A".repeat(600);
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("title", "合同测试");
        raw.put("longField", longText);
        raw.put("sourcePassword", "secret-1");
        raw.put("OwnerPassword", "secret-2");
        raw.put("userpassword", "secret-3");
        raw.put("newOwnerPassword", "secret-4");
        raw.put("newUserPassword", "secret-5");
        raw.put("pdfPassword", "secret-6");
        raw.put("DECRYPTPASSWORD", "secret-7");
        raw.put("nested", Map.of("userPassword", "nested-secret", "keep", "ok"));

        assertThat(DocumentParamsSanitizer.containsAnyPasswordKey(raw)).isTrue();
        DocumentGovernanceSpec gov = new DocumentGovernanceSpec(
                "srcPwd", true, null, List.of(), null,
                new DocumentSecuritySpec("ownPwd", "usrPwd", true, false, false)
        );
        assertThat(DocumentParamsSanitizer.containsAnyPassword(gov)).isTrue();

        String json = DocumentParamsSanitizer.sanitizeToJson(objectMapper, raw);
        assertThat(json)
                .doesNotContain("secret-1", "secret-2", "secret-3", "secret-4", "secret-5", "secret-6", "secret-7")
                .doesNotContain("nested-secret")
                .contains("合同测试")
                .contains("ok");

        Map<String, Object> sanitized = DocumentParamsSanitizer.sanitizeMap(raw);
        assertThat(String.valueOf(sanitized.get("longField")).length())
                .isLessThanOrEqualTo(DocumentParamsSanitizer.MAX_VALUE_CHARS);
    }

    @Test
    @DisplayName("CSV 解析支持 RFC4180 引号逗号换行与行数上限拦截 124018")
    void shouldParseCsvAndEnforceRowLimit() {
        String csv = "\uFEFFname,note,amount\r\n"
                + "\"张三\",\"含,逗号的备注\",100.50\r\n"
                + "\"李四\",\"含\"\"引号\"\"备注\",200\r\n";
        List<Map<String, Object>> rows = BatchDataSpreadsheetParser.parseRows(
                csv.getBytes(StandardCharsets.UTF_8), "batch.csv", 5
        );
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0)).containsEntry("name", "张三").containsEntry("note", "含,逗号的备注");
        assertThat(rows.get(1)).containsEntry("name", "李四").containsEntry("note", "含\"引号\"备注");

        assertThatThrownBy(() -> BatchDataSpreadsheetParser.parseRows(
                csv.getBytes(StandardCharsets.UTF_8), "batch.csv", 1
        ))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtDocumentResultCode.DOC_BATCH_COUNT_EXCEEDED.getCode());
    }

    @Test
    @DisplayName("XLSX 解析通过 Fesod 正确读取首行表头并拒绝非支持格式扩展名")
    void shouldParseXlsxAndRejectInvalidExtension() throws Exception {
        byte[] xlsx;
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("data");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("contractNo");
            header.createCell(1).setCellValue("customerName");
            Row row1 = sheet.createRow(1);
            row1.createCell(0).setCellValue("HT-001");
            row1.createCell(1).setCellValue("星河科技");
            wb.write(out);
            xlsx = out.toByteArray();
        }

        List<Map<String, Object>> rows = BatchDataSpreadsheetParser.parseRows(xlsx, "contracts.xlsx", 10);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0)).containsEntry("contractNo", "HT-001").containsEntry("customerName", "星河科技");

        assertThatThrownBy(() -> BatchDataSpreadsheetParser.parseRows(xlsx, "contracts.txt", 10))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtDocumentResultCode.DOC_TEMPLATE_FILE_INVALID.getCode());
    }
}
