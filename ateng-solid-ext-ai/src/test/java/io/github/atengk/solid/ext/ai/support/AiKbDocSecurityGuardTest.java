package io.github.atengk.solid.ext.ai.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.ai.enums.AiKbFileFormat;
import io.github.atengk.solid.ext.ai.enums.ExtAiResultCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link AiKbDocSecurityGuard} 与 {@link AiKbObjectKeySupport} 魔数、Zip 炸弹、格式白名单与双前缀隔离单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class AiKbDocSecurityGuardTest {

    private static final long MAX_BYTES = 20_971_520L;
    private final AiKbDocSecurityGuard guard = new AiKbDocSecurityGuard();

    @Test
    @DisplayName("应放行合法 5 类白名单格式（PDF/DOCX/XLSX/TXT/MD）并返回小写 SHA-256 摘要")
    void shouldAcceptValidFiveWhitelistFormats() throws IOException {
        byte[] pdfBytes = "%PDF-1.4\n1 0 obj<<>>endobj\n%%EOF".getBytes(StandardCharsets.UTF_8);
        byte[] docxBytes = buildOoxmlZip("word/document.xml", "<w:document>报销制度</w:document>");
        byte[] xlsxBytes = buildOoxmlZip("xl/workbook.xml", "<workbook/>");
        byte[] txtBytes = "员工差旅报销审批规范".getBytes(StandardCharsets.UTF_8);
        byte[] mdBytes = new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF, '#', ' ', 'F', 'A', 'Q'};

        AiKbDocSecurityGuard.ValidatedKbFile pdfRes = guard.validateFileBytes(pdfBytes, "folder/guide.PDF", MAX_BYTES);
        AiKbDocSecurityGuard.ValidatedKbFile docxRes = guard.validateFileBytes(docxBytes, "spec.docx", MAX_BYTES);
        AiKbDocSecurityGuard.ValidatedKbFile xlsxRes = guard.validateFileBytes(xlsxBytes, "sheet.xlsx", MAX_BYTES);
        AiKbDocSecurityGuard.ValidatedKbFile txtRes = guard.validateFileBytes(txtBytes, "readme.txt", MAX_BYTES);
        AiKbDocSecurityGuard.ValidatedKbFile mdRes = guard.validateFileBytes(mdBytes, "faq.md", MAX_BYTES);

        assertThat(pdfRes.format()).isEqualTo(AiKbFileFormat.PDF);
        assertThat(pdfRes.safeFilename()).isEqualTo("guide.PDF");
        assertThat(pdfRes.sha256()).hasSize(64);
        assertThat(docxRes.format()).isEqualTo(AiKbFileFormat.DOCX);
        assertThat(xlsxRes.format()).isEqualTo(AiKbFileFormat.XLSX);
        assertThat(txtRes.format()).isEqualTo(AiKbFileFormat.TXT);
        assertThat(mdRes.format()).isEqualTo(AiKbFileFormat.MD);
    }

    @Test
    @DisplayName("应拦截超 20MB 体积、旧二进制 .doc/.xls、脚本伪装、缺主部件假 OOXML 与高压缩比 Zip 炸弹")
    void shouldRejectDisguisedZipBombAndOversizedFiles() throws IOException {
        // 1. 超过允许字节上限
        assertThatThrownBy(() -> guard.validateDeclaredUpload("big.txt", MAX_BYTES + 1L, MAX_BYTES))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ExtAiResultCode.AI_KB_DOC_FORMAT_INVALID.getCode());

        // 1.1 路径穿越拦截
        assertThatThrownBy(() -> guard.validateDeclaredUpload("../guide.PDF", 256L, MAX_BYTES))
                .isInstanceOf(BusinessException.class);

        // 2. 拒止旧版 .doc / .xls 与可执行/网页扩展名
        assertThatThrownBy(() -> guard.validateDeclaredUpload("legacy.doc", 1024L, MAX_BYTES))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ExtAiResultCode.AI_KB_DOC_FORMAT_INVALID.getCode());
        assertThatThrownBy(() -> guard.validateDeclaredUpload("evil.html", 256L, MAX_BYTES))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ExtAiResultCode.AI_KB_DOC_FORMAT_INVALID.getCode());

        // 3. 假扩展名 + 魔数伪装（.pdf 伪装成 SVG 脚本，.txt 含二进制 NUL 与 PDF 魔数）
        byte[] svgDisguisedPdf = "<svg onload=\"alert(1)\"></svg>".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> guard.validateFileBytes(svgDisguisedPdf, "fake.pdf", MAX_BYTES))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ExtAiResultCode.AI_KB_DOC_FORMAT_INVALID.getCode());

        byte[] binaryFakeTxt = new byte[]{'%', 'P', 'D', 'F', '-', '1', '.', '4', 0x00, 0x01};
        assertThatThrownBy(() -> guard.validateFileBytes(binaryFakeTxt, "fake.txt", MAX_BYTES))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ExtAiResultCode.AI_KB_DOC_FORMAT_INVALID.getCode());

        byte[] scriptFakeMd = "<script>alert(1)</script>".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> guard.validateFileBytes(scriptFakeMd, "evil.md", MAX_BYTES))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ExtAiResultCode.AI_KB_DOC_FORMAT_INVALID.getCode());

        // 4. 缺少 word/document.xml 的伪造 .docx
        byte[] missingWordMain = buildOoxmlZip("other/entry.xml", "<hello/>");
        assertThatThrownBy(() -> guard.validateFileBytes(missingWordMain, "broken.docx", MAX_BYTES))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ExtAiResultCode.AI_KB_DOC_FORMAT_INVALID.getCode());

        // 5. 高膨胀比 Zip 炸弹（解压大于 100KB 且压缩膨胀比小于 0.01）
        byte[] zipBomb = buildHighlyCompressibleDocxBomb();
        assertThatThrownBy(() -> guard.validateFileBytes(zipBomb, "bomb.docx", MAX_BYTES))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ExtAiResultCode.AI_KB_DOC_FORMAT_INVALID.getCode());
    }

    @Test
    @DisplayName("对象键双前缀严格隔离且严禁生成 .tmp 伪扩展名")
    void shouldBuildStrictIsolatedObjectKeysWithoutTmpExtension() {
        String tmpKey = AiKbObjectKeySupport.buildTmpObjectKey(42L, AiKbFileFormat.PDF, LocalDate.of(2026, 12, 17));
        String formalKey = AiKbObjectKeySupport.buildFormalObjectKey(42L, 9001L, AiKbFileFormat.DOCX);
        String kbPrefix = AiKbObjectKeySupport.buildKbPrefix(42L, 9001L);

        assertThat(tmpKey)
                .startsWith("ext-ai/tmp/42/202612/")
                .endsWith(".pdf")
                .doesNotEndWith(".tmp");
        assertThat(formalKey)
                .startsWith("ext-ai/kb/42/9001/")
                .endsWith(".docx")
                .doesNotStartWith(AiKbObjectKeySupport.TMP_PREFIX);
        assertThat(kbPrefix).isEqualTo("ext-ai/kb/42/9001/");
    }

    private static byte[] buildOoxmlZip(String entryName, String xmlContent) throws IOException {
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream();
             ZipOutputStream zos = new ZipOutputStream(baos)) {
            zos.putNextEntry(new ZipEntry(entryName));
            zos.write(xmlContent.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.finish();
            return baos.toByteArray();
        }
    }

    private static byte[] buildHighlyCompressibleDocxBomb() throws IOException {
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream();
             ZipOutputStream zos = new ZipOutputStream(baos)) {
            zos.putNextEntry(new ZipEntry("word/document.xml"));
            byte[] zeros = new byte[1024 * 1024];
            for (int i = 0; i < 4; i++) {
                zos.write(zeros);
            }
            zos.closeEntry();
            zos.finish();
            return baos.toByteArray();
        }
    }
}
