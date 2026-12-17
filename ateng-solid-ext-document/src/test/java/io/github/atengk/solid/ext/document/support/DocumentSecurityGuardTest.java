package io.github.atengk.solid.ext.document.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.spi.document.DocumentTemplateType;
import io.github.atengk.solid.ext.document.enums.ExtDocumentResultCode;
import io.github.atengk.solid.ext.document.properties.SolidExtDocumentProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * {@link DocumentSecurityGuard} 模板 OOXML Zip 炸弹防护与视觉印章魔数防伪装单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class DocumentSecurityGuardTest {

    @SuppressWarnings("unchecked")
    private final DocumentSecurityGuard guard = new DocumentSecurityGuard(
            new SolidExtDocumentProperties(),
            mock(ObjectProvider.class)
    );

    @Test
    @DisplayName("合法 .docx 模板应通过 Zip 与核心 XML 校验")
    void shouldAcceptValidDocxTemplate() throws Exception {
        byte[] validDocx = buildZipDocx(false);
        DocumentSecurityGuard.ValidatedTemplateFile result = guard.validateTemplateFile(
                validDocx, "contract.docx", DocumentTemplateType.WORD_DOCX
        );
        assertThat(result.templateType()).isEqualTo(DocumentTemplateType.WORD_DOCX);
        assertThat(result.safeFilename()).isEqualTo("contract.docx");
        assertThat(result.sha256()).hasSize(64);
    }

    @Test
    @DisplayName("高压缩膨胀比 .docx Zip 炸弹必须被 124004 阻断")
    void shouldRejectDocxZipBomb() throws Exception {
        byte[] zipBomb = buildZipDocx(true);
        assertThatThrownBy(() -> guard.validateTemplateFile(
                zipBomb, "bomb.docx", DocumentTemplateType.WORD_DOCX
        ))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtDocumentResultCode.DOC_TEMPLATE_FILE_INVALID.getCode());
    }

    @Test
    @DisplayName("合法 PNG 视觉印章实测宽高通过，SVG 与 HTML 伪装 .png 必须返回 124011")
    void shouldAcceptPngSealAndRejectSvgOrHtmlDisguise() throws Exception {
        BufferedImage img = new BufferedImage(120, 80, BufferedImage.TYPE_INT_ARGB);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(img, "png", baos);
        DocumentSecurityGuard.ValidatedSealImage seal = guard.validateSealFile(
                baos.toByteArray(), "seal.png", "image/png"
        );
        assertThat(seal.canonicalContentType()).isEqualTo("image/png");
        assertThat(seal.imageWidth()).isEqualTo(120);
        assertThat(seal.imageHeight()).isEqualTo(80);

        byte[] svgDisguisedAsPng = "<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>"
                .getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> guard.validateSealFile(svgDisguisedAsPng, "fake.png", "image/png"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtDocumentResultCode.DOC_SEAL_FILE_INVALID.getCode());

        byte[] htmlDisguisedAsPng = "<html><body><script>alert(1)</script></body></html>"
                .getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> guard.validateSealFile(htmlDisguisedAsPng, "fake2.png", "image/png"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtDocumentResultCode.DOC_SEAL_FILE_INVALID.getCode());
    }

    private static byte[] buildZipDocx(boolean zipBomb) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            zos.putNextEntry(new ZipEntry("[Content_Types].xml"));
            zos.write("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"></Types>"
                    .getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();

            zos.putNextEntry(new ZipEntry("word/document.xml"));
            if (zipBomb) {
                // 写入 2MB 高重复零字节，压缩率远低于 0.01，触发 Zip 炸弹膨胀比检查
                byte[] zeros = new byte[2 * 1024 * 1024];
                zos.write(zeros);
            } else {
                zos.write("<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body><w:p><w:r><w:t>{{name}}</w:t></w:r></w:p></w:body></w:document>"
                        .getBytes(StandardCharsets.UTF_8));
            }
            zos.closeEntry();
        }
        return baos.toByteArray();
    }
}
