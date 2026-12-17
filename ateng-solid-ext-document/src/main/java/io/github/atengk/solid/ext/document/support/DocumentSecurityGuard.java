package io.github.atengk.solid.ext.document.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.document.exception.DocumentException;
import io.github.atengk.boot.document.exception.DocumentResultCode;
import io.github.atengk.boot.document.pdf.PdfTemplate;
import io.github.atengk.boot.storage.guard.StorageFileType;
import io.github.atengk.boot.storage.guard.StorageGuard;
import io.github.atengk.solid.common.spi.document.DocumentTemplateType;
import io.github.atengk.solid.ext.document.enums.ExtDocumentResultCode;
import io.github.atengk.solid.ext.document.properties.SolidExtDocumentProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 文档中心文件安全防线守卫（零 Servlet 依赖）。
 * <p>
 * 负责模板（{@code .docx}/{@code .pdf}）与视觉印章（{@code PNG}/{@code WEBP}）的体积上限校验、
 * 8KB 魔数与脚本/SVG/HTML 伪装拦截、OOXML Zip 炸弹防护、PDF 页数校验与印章真实像素宽高解析。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class DocumentSecurityGuard {

    /**
     * 头部魔数嗅探采样长度（8KB）
     */
    public static final int HEADER_SNIFF_BYTES = 8192;

    /**
     * OOXML (.docx) 单个压缩包内允许的最大条目总数上限
     */
    public static final int MAX_DOCX_ENTRY_COUNT = 10_000;

    /**
     * OOXML (.docx) 解压后单个条目及总计最大允许字节数（50MB）
     */
    public static final long MAX_DOCX_UNCOMPRESSED_BYTES = 50L * 1024 * 1024;

    /**
     * OOXML (.docx) 膨胀比检查起算阈值（超过 100KB 后启用最小压缩比校验）
     */
    private static final long MIN_INFLATE_RATIO_CHECK_BYTES = 100L * 1024;

    /**
     * OOXML (.docx) 最小允许压缩膨胀比（0.01 即允许最多 100 倍膨胀）
     */
    public static final double MIN_DOCX_INFLATE_RATIO = 0.01d;

    /**
     * 视觉印章图片允许的最大单边像素上限
     */
    private static final int MAX_SEAL_PIXEL_DIMENSION = 8192;

    private static final List<String> DISGUISED_SCRIPT_PREFIXES = List.of(
            "<svg",
            "<!doctype html",
            "<html",
            "<script",
            "<?php",
            "<%",
            "<?xml"
    );

    private final SolidExtDocumentProperties properties;
    private final PdfTemplate pdfTemplate;

    /**
     * 构造文档安全守卫。
     *
     * @param properties          扩展强类型配置属性
     * @param pdfTemplateProvider 可选注入的底座 {@link PdfTemplate}
     */
    public DocumentSecurityGuard(
            SolidExtDocumentProperties properties,
            ObjectProvider<PdfTemplate> pdfTemplateProvider
    ) {
        this.properties = properties;
        PdfTemplate available = pdfTemplateProvider != null ? pdfTemplateProvider.getIfAvailable() : null;
        this.pdfTemplate = available != null ? available : PdfTemplate.of();
    }

    /**
     * 有界读取上传流字节（超出上限 {@code maxBytes} 立即快速失败，避免超大载荷撑爆堆内存）。
     *
     * @param inputStream 上传输入流
     * @param maxBytes    最大允许字节数
     * @param errorCode   超限或读取失败时抛出的业务错码
     * @return 读取到的完整字节数组
     */
    public byte[] readBoundedBytes(InputStream inputStream, long maxBytes, ExtDocumentResultCode errorCode) {
        if (inputStream == null) {
            throw new BusinessException(errorCode, "上传文件内容为空");
        }
        long effectiveMax = Math.max(1L, maxBytes);
        try (InputStream in = inputStream;
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            long total = 0L;
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > effectiveMax) {
                    throw new BusinessException(
                            errorCode,
                            "上传文件体积超过允许上限（" + effectiveMax + " 字节）"
                    );
                }
                out.write(buffer, 0, read);
            }
            if (total <= 0L) {
                throw new BusinessException(errorCode, "上传文件内容为空");
            }
            return out.toByteArray();
        } catch (BusinessException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new BusinessException(errorCode, "读取上传文件流失败", ex);
        }
    }

    /**
     * 执行模板上传文件的安全、魔数、OOXML Zip 炸弹与 PDF 页数校验。
     *
     * @param bytes            模板文件字节数组
     * @param originalFilename 客户端原始文件名
     * @param expectedType     期望模板类型（可空时由扩展名自动推导）
     * @return 校验通过后的模板文件摘要结果
     */
    public ValidatedTemplateFile validateTemplateFile(
            byte[] bytes,
            String originalFilename,
            DocumentTemplateType expectedType
    ) {
        if (bytes == null || bytes.length == 0) {
            throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_FILE_INVALID, "模板文件内容不能为空");
        }
        long maxBytes = properties != null ? properties.getMaxTemplateBytes() : 5_242_880L;
        if (bytes.length > maxBytes) {
            throw new BusinessException(
                    ExtDocumentResultCode.DOC_TEMPLATE_FILE_INVALID,
                    "模板文件大小超过上限（最大允许 " + maxBytes + " 字节）"
            );
        }

        String safeFilename = DocumentContextSupport.sanitizeFilename(originalFilename);
        String ext = extractExtension(safeFilename);
        DocumentTemplateType resolvedType = expectedType != null
                ? expectedType
                : inferTemplateTypeFromExtension(ext);

        if (looksLikeDisguisedMarkupOrScript(bytes)) {
            throw new BusinessException(
                    ExtDocumentResultCode.DOC_TEMPLATE_FILE_INVALID,
                    "检测到疑似 HTML/SVG/XML/脚本伪装内容，已拒绝模板入库"
            );
        }

        String sha256 = DocumentContextSupport.sha256Hex(bytes);
        if (resolvedType == DocumentTemplateType.WORD_DOCX) {
            if (!"docx".equals(ext)) {
                throw new BusinessException(
                        ExtDocumentResultCode.DOC_TEMPLATE_FILE_INVALID,
                        "WORD_DOCX 模板必须上传合法 .docx 文件"
                );
            }
            validateDocxArchive(bytes);
            return new ValidatedTemplateFile(
                    DocumentTemplateType.WORD_DOCX,
                    safeFilename,
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    bytes.length,
                    sha256,
                    0
            );
        }

        if (!"pdf".equals(ext)) {
            throw new BusinessException(
                    ExtDocumentResultCode.DOC_TEMPLATE_FILE_INVALID,
                    "PDF_FORM 模板必须上传合法 .pdf 文件"
            );
        }
        int pageCount = validatePdfDocumentBytes(bytes);
        return new ValidatedTemplateFile(
                DocumentTemplateType.PDF_FORM,
                safeFilename,
                "application/pdf",
                bytes.length,
                sha256,
                pageCount
        );
    }

    /**
     * 执行视觉印章上传图片的安全校验（仅放行 2MB 以内 PNG/WEBP，严厉拦截 SVG/HTML 伪装并实测像素宽高）。
     *
     * @param bytes               印章文件字节数组
     * @param originalFilename    客户端原始文件名
     * @param declaredContentType 客户端声明 MIME（可空）
     * @return 校验并解析尺寸后的印章图片信息
     */
    public ValidatedSealImage validateSealFile(
            byte[] bytes,
            String originalFilename,
            String declaredContentType
    ) {
        if (bytes == null || bytes.length == 0) {
            throw new BusinessException(ExtDocumentResultCode.DOC_SEAL_FILE_INVALID, "视觉印章文件不能为空");
        }
        long maxBytes = properties != null ? properties.getMaxSealBytes() : 2_097_152L;
        if (bytes.length > maxBytes) {
            throw new BusinessException(
                    ExtDocumentResultCode.DOC_SEAL_FILE_INVALID,
                    "视觉印章文件大小超过 2MB 上限"
            );
        }

        String safeFilename = DocumentContextSupport.sanitizeFilename(originalFilename);
        String declaredExt = extractExtension(safeFilename);
        if ("svg".equals(declaredExt) || "html".equals(declaredExt) || "htm".equals(declaredExt) || "xml".equals(declaredExt)) {
            throw new BusinessException(ExtDocumentResultCode.DOC_SEAL_FILE_INVALID);
        }
        if (StringUtils.hasText(declaredContentType)) {
            String lowerMime = declaredContentType.trim().toLowerCase(Locale.ROOT);
            if (lowerMime.indexOf('\r') >= 0 || lowerMime.indexOf('\n') >= 0
                    || lowerMime.contains("svg") || lowerMime.contains("html") || lowerMime.contains("xml")) {
                throw new BusinessException(ExtDocumentResultCode.DOC_SEAL_FILE_INVALID);
            }
        }

        if (looksLikeDisguisedMarkupOrScript(bytes)) {
            throw new BusinessException(ExtDocumentResultCode.DOC_SEAL_FILE_INVALID);
        }

        byte[] headerSample = sliceHeader(bytes);
        StorageFileType storageSniffed = StorageGuard.sniff(headerSample);
        if (storageSniffed == StorageFileType.SVG || storageSniffed == StorageFileType.XML
                || (storageSniffed != null && storageSniffed.isDangerous())) {
            throw new BusinessException(ExtDocumentResultCode.DOC_SEAL_FILE_INVALID);
        }

        boolean isPng = isPngMagic(bytes);
        boolean isWebp = isWebpMagic(bytes);
        if (!isPng && !isWebp) {
            throw new BusinessException(ExtDocumentResultCode.DOC_SEAL_FILE_INVALID);
        }

        int[] dimensions = isPng ? readPngDimensions(bytes) : readWebpDimensions(bytes);
        int width = dimensions[0];
        int height = dimensions[1];
        if (width <= 0 || height <= 0 || width > MAX_SEAL_PIXEL_DIMENSION || height > MAX_SEAL_PIXEL_DIMENSION) {
            throw new BusinessException(ExtDocumentResultCode.DOC_SEAL_FILE_INVALID);
        }

        String canonicalExt = isPng ? "png" : "webp";
        String canonicalMime = isPng ? "image/png" : "image/webp";
        String sha256 = DocumentContextSupport.sha256Hex(bytes);
        return new ValidatedSealImage(
                safeFilename,
                canonicalExt,
                canonicalMime,
                bytes.length,
                width,
                height,
                sha256
        );
    }

    /**
     * 校验待处理 PDF 字节数组魔数、加密状态与页数限制（供模板及后续治理/预览复用）。
     *
     * @param bytes 原始 PDF 字节数组
     * @return PDF 总页数
     */
    public int validatePdfDocumentBytes(byte[] bytes) {
        if (!isPdfMagic(bytes)) {
            throw new BusinessException(
                    ExtDocumentResultCode.DOC_TEMPLATE_FILE_INVALID,
                    "文件头部不符合 %PDF- 魔数规范"
            );
        }
        int pageCount;
        try {
            pageCount = pdfTemplate.getPageCount(bytes);
        } catch (DocumentException ex) {
            if (Objects.equals(ex.getCode(), DocumentResultCode.PASSWORD_ERROR.getCode())) {
                throw new BusinessException(
                        ExtDocumentResultCode.DOC_PDF_PASSWORD_INCORRECT,
                        "暂不支持直接上传已设密 PDF 作为可填表单模板",
                        ex
                );
            }
            throw new BusinessException(
                    ExtDocumentResultCode.DOC_TEMPLATE_FILE_INVALID,
                    "PDF 文档结构解析失败或已损坏",
                    ex
            );
        } catch (Exception ex) {
            throw new BusinessException(
                    ExtDocumentResultCode.DOC_TEMPLATE_FILE_INVALID,
                    "PDF 文档结构解析失败或已损坏",
                    ex
            );
        }
        int maxPages = properties != null ? properties.getMaxPdfPages() : 50;
        if (pageCount <= 0) {
            throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_FILE_INVALID, "PDF 文档页数不能为空");
        }
        if (maxPages > 0 && pageCount > maxPages) {
            throw new BusinessException(
                    ExtDocumentResultCode.DOC_PDF_PAGE_LIMIT_EXCEEDED,
                    "PDF 页数（" + pageCount + " 页）超出单次上限（" + maxPages + " 页）"
            );
        }
        return pageCount;
    }

    /**
     * 校验待治理或去密的大 PDF 字节数组（体积上限、前 8KB %PDF- 魔数、伪装脚本拦截、源口令探测及页数上限）。
     *
     * @param bytes          原始 PDF 字节数组
     * @param sourcePassword 可选源 PDF 口令（未加密文档传 {@code null} 或空白）
     * @return PDF 总页数
     */
    public int validateGovernancePdfBytes(byte[] bytes, String sourcePassword) {
        if (bytes == null || bytes.length == 0) {
            throw new BusinessException(ExtDocumentResultCode.DOC_PDF_FILE_INVALID, "输入 PDF 文件内容不能为空");
        }
        long maxBytes = properties != null ? properties.getMaxPdfInputBytes() : 20_971_520L;
        if (bytes.length > maxBytes) {
            throw new BusinessException(
                    ExtDocumentResultCode.DOC_PDF_FILE_INVALID,
                    "PDF 文件体积超过允许上限（" + maxBytes + " 字节）"
            );
        }
        if (looksLikeDisguisedMarkupOrScript(bytes) || !isPdfMagic(bytes)) {
            throw new BusinessException(ExtDocumentResultCode.DOC_PDF_FILE_INVALID);
        }
        int pageCount;
        try {
            pageCount = StringUtils.hasText(sourcePassword)
                    ? pdfTemplate.getPageCount(bytes, sourcePassword)
                    : pdfTemplate.getPageCount(bytes);
        } catch (DocumentException ex) {
            if (Objects.equals(ex.getCode(), DocumentResultCode.PASSWORD_ERROR.getCode())) {
                throw new BusinessException(ExtDocumentResultCode.DOC_PDF_PASSWORD_INCORRECT, ex);
            }
            throw new BusinessException(ExtDocumentResultCode.DOC_PDF_FILE_INVALID, "PDF 文档解析失败或已损坏", ex);
        } catch (Exception ex) {
            throw new BusinessException(ExtDocumentResultCode.DOC_PDF_FILE_INVALID, "PDF 文档解析失败或已损坏", ex);
        }
        int maxPages = properties != null ? properties.getMaxPdfPages() : 50;
        if (pageCount <= 0) {
            throw new BusinessException(ExtDocumentResultCode.DOC_PDF_FILE_INVALID, "PDF 文档页数不能为空");
        }
        if (maxPages > 0 && pageCount > maxPages) {
            throw new BusinessException(
                    ExtDocumentResultCode.DOC_PDF_PAGE_LIMIT_EXCEEDED,
                    "PDF 页数（" + pageCount + " 页）超出单次处理上限（" + maxPages + " 页）"
            );
        }
        return pageCount;
    }

    private void validateDocxArchive(byte[] bytes) {
        if (!isZipMagic(bytes)) {
            throw new BusinessException(
                    ExtDocumentResultCode.DOC_TEMPLATE_FILE_INVALID,
                    ".docx 文件头部不符合 OOXML ZIP 魔数规范"
            );
        }
        StorageFileType sniffed = StorageGuard.sniff(sliceHeader(bytes));
        if (sniffed != StorageFileType.ZIP) {
            throw new BusinessException(
                    ExtDocumentResultCode.DOC_TEMPLATE_FILE_INVALID,
                    ".docx 文件魔数校验未通过"
            );
        }

        int entryCount = 0;
        long totalUncompressed = 0L;
        boolean hasMainDocumentXml = false;
        byte[] buffer = new byte[8192];

        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                entryCount++;
                if (entryCount > MAX_DOCX_ENTRY_COUNT) {
                    throw new BusinessException(
                            ExtDocumentResultCode.DOC_TEMPLATE_FILE_INVALID,
                            ".docx 压缩包条目数超过安全上限（" + MAX_DOCX_ENTRY_COUNT + "）"
                    );
                }
                String entryName = entry.getName();
                if (entryName != null && "word/document.xml".equals(entryName.replace('\\', '/'))) {
                    hasMainDocumentXml = true;
                }
                long entryUncompressed = 0L;
                int read;
                while ((read = zis.read(buffer)) != -1) {
                    entryUncompressed += read;
                    totalUncompressed += read;
                    if (entryUncompressed > MAX_DOCX_UNCOMPRESSED_BYTES
                            || totalUncompressed > MAX_DOCX_UNCOMPRESSED_BYTES) {
                        throw new BusinessException(
                                ExtDocumentResultCode.DOC_TEMPLATE_FILE_INVALID,
                                "检测到 .docx 压缩包解压体积异常膨胀，已触发 Zip 炸弹防护阻断"
                        );
                    }
                    if (totalUncompressed > MIN_INFLATE_RATIO_CHECK_BYTES) {
                        double inflateRatio = (double) bytes.length / (double) totalUncompressed;
                        if (inflateRatio < MIN_DOCX_INFLATE_RATIO) {
                            throw new BusinessException(
                                    ExtDocumentResultCode.DOC_TEMPLATE_FILE_INVALID,
                                    "检测到 .docx 压缩膨胀比过低，已触发 Zip 炸弹防护阻断"
                            );
                        }
                    }
                }
                zis.closeEntry();
            }
        } catch (BusinessException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new BusinessException(
                    ExtDocumentResultCode.DOC_TEMPLATE_FILE_INVALID,
                    ".docx 文件解压检验失败或压缩包已损坏",
                    ex
            );
        }

        if (!hasMainDocumentXml) {
            throw new BusinessException(
                    ExtDocumentResultCode.DOC_TEMPLATE_FILE_INVALID,
                    "非法 .docx 文档：缺少 core word/document.xml 主文档部件"
            );
        }
    }

    private static int[] readPngDimensions(byte[] bytes) {
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
            if (image == null) {
                throw new BusinessException(ExtDocumentResultCode.DOC_SEAL_FILE_INVALID, "无法解析 PNG 图片像素结构");
            }
            return new int[]{image.getWidth(), image.getHeight()};
        } catch (IOException ex) {
            throw new BusinessException(ExtDocumentResultCode.DOC_SEAL_FILE_INVALID, "解析 PNG 图片失败", ex);
        }
    }

    private static int[] readWebpDimensions(byte[] bytes) {
        // 优先尝试 JVM 已安装的 ImageIO WebP 解码插件，缺失时回退标准 RIFF WEBP 二进制头解析
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
            if (image != null) {
                return new int[]{image.getWidth(), image.getHeight()};
            }
        } catch (IOException ignored) {
            // 未注册 ImageIO WebP 插件或异常时由下方二进制帧头接管
        }
        return parseRiffWebpDimensions(bytes);
    }

    private static int[] parseRiffWebpDimensions(byte[] bytes) {
        if (bytes.length < 30) {
            throw new BusinessException(ExtDocumentResultCode.DOC_SEAL_FILE_INVALID);
        }
        String chunkTag = new String(bytes, 12, 4, StandardCharsets.US_ASCII);
        if ("VP8X".equals(chunkTag) && bytes.length >= 30) {
            int widthMinusOne = (bytes[24] & 0xFF) | ((bytes[25] & 0xFF) << 8) | ((bytes[26] & 0xFF) << 16);
            int heightMinusOne = (bytes[27] & 0xFF) | ((bytes[28] & 0xFF) << 8) | ((bytes[29] & 0xFF) << 16);
            return new int[]{widthMinusOne + 1, heightMinusOne + 1};
        }
        if ("VP8L".equals(chunkTag) && bytes.length >= 25 && (bytes[20] & 0xFF) == 0x2F) {
            int b1 = bytes[21] & 0xFF;
            int b2 = bytes[22] & 0xFF;
            int b3 = bytes[23] & 0xFF;
            int b4 = bytes[24] & 0xFF;
            int width = 1 + (((b2 & 0x3F) << 8) | b1);
            int height = 1 + (((b4 & 0x0F) << 10) | (b3 << 2) | ((b2 & 0xC0) >> 6));
            return new int[]{width, height};
        }
        if ("VP8 ".equals(chunkTag) && bytes.length >= 30
                && (bytes[23] & 0xFF) == 0x9D
                && (bytes[24] & 0xFF) == 0x01
                && (bytes[25] & 0xFF) == 0x2A) {
            int width = ((bytes[26] & 0xFF) | ((bytes[27] & 0xFF) << 8)) & 0x3FFF;
            int height = ((bytes[28] & 0xFF) | ((bytes[29] & 0xFF) << 8)) & 0x3FFF;
            return new int[]{width, height};
        }
        throw new BusinessException(ExtDocumentResultCode.DOC_SEAL_FILE_INVALID, "非法或已损坏的 WEBP 图片文件头");
    }

    private static DocumentTemplateType inferTemplateTypeFromExtension(String ext) {
        if ("docx".equals(ext)) {
            return DocumentTemplateType.WORD_DOCX;
        }
        if ("pdf".equals(ext)) {
            return DocumentTemplateType.PDF_FORM;
        }
        throw new BusinessException(
                ExtDocumentResultCode.DOC_TEMPLATE_FILE_INVALID,
                "仅支持 .docx 或 .pdf 格式的文档模板"
        );
    }

    private static String extractExtension(String safeFilename) {
        int dotIdx = safeFilename.lastIndexOf('.');
        if (dotIdx <= 0 || dotIdx == safeFilename.length() - 1) {
            return "";
        }
        return safeFilename.substring(dotIdx + 1).trim().toLowerCase(Locale.ROOT);
    }

    private static byte[] sliceHeader(byte[] bytes) {
        int len = Math.min(bytes.length, HEADER_SNIFF_BYTES);
        byte[] header = new byte[len];
        System.arraycopy(bytes, 0, header, 0, len);
        return header;
    }

    private static boolean isZipMagic(byte[] bytes) {
        return bytes.length >= 4
                && bytes[0] == 0x50
                && bytes[1] == 0x4B
                && bytes[2] == 0x03
                && bytes[3] == 0x04;
    }

    private static boolean isPdfMagic(byte[] bytes) {
        if (bytes == null || bytes.length < 5) {
            return false;
        }
        int start = 0;
        if (bytes.length >= 8
                && (bytes[0] & 0xFF) == 0xEF
                && (bytes[1] & 0xFF) == 0xBB
                && (bytes[2] & 0xFF) == 0xBF) {
            start = 3;
        }
        int scanEnd = Math.min(bytes.length - 5, 16);
        for (int i = start; i <= scanEnd; i++) {
            if (bytes[i] == '%'
                    && bytes[i + 1] == 'P'
                    && bytes[i + 2] == 'D'
                    && bytes[i + 3] == 'F'
                    && bytes[i + 4] == '-') {
                return true;
            }
        }
        return false;
    }

    private static boolean isPngMagic(byte[] bytes) {
        return bytes.length >= 8
                && (bytes[0] & 0xFF) == 0x89
                && bytes[1] == 0x50
                && bytes[2] == 0x4E
                && bytes[3] == 0x47
                && bytes[4] == 0x0D
                && bytes[5] == 0x0A
                && bytes[6] == 0x1A
                && bytes[7] == 0x0A;
    }

    private static boolean isWebpMagic(byte[] bytes) {
        return bytes.length >= 12
                && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P';
    }

    private static boolean looksLikeDisguisedMarkupOrScript(byte[] bytes) {
        int inspectLen = Math.min(bytes.length, HEADER_SNIFF_BYTES);
        int start = 0;
        if (inspectLen >= 3
                && (bytes[0] & 0xFF) == 0xEF
                && (bytes[1] & 0xFF) == 0xBB
                && (bytes[2] & 0xFF) == 0xBF) {
            start = 3;
        }
        String snippet = new String(bytes, start, inspectLen - start, StandardCharsets.UTF_8)
                .trim()
                .toLowerCase(Locale.ROOT);
        for (String prefix : DISGUISED_SCRIPT_PREFIXES) {
            if (snippet.startsWith(prefix) || snippet.contains("<script") || snippet.contains("<svg")) {
                return true;
            }
        }
        return false;
    }

    /**
     * 安全校验通过的文档模板文件元信息。
     *
     * @param templateType         规范模板格式类型
     * @param safeFilename         净化后的原始文件名
     * @param canonicalContentType 规范化 MIME 类型
     * @param fileSize             文件字节数
     * @param sha256               SHA-256 摘要
     * @param pageCount            PDF 页数（Word 模板为 0）
     */
    public record ValidatedTemplateFile(
            DocumentTemplateType templateType,
            String safeFilename,
            String canonicalContentType,
            long fileSize,
            String sha256,
            int pageCount
    ) {
    }

    /**
     * 安全校验并实测尺寸通过的视觉印章图片信息。
     *
     * @param safeFilename         净化后的原始文件名
     * @param canonicalExtension   规范化小写扩展名（png / webp）
     * @param canonicalContentType 规范化 MIME 类型（image/png / image/webp）
     * @param fileSize             文件字节数
     * @param imageWidth           实测像素宽度
     * @param imageHeight          实测像素高度
     * @param sha256               SHA-256 摘要
     */
    public record ValidatedSealImage(
            String safeFilename,
            String canonicalExtension,
            String canonicalContentType,
            long fileSize,
            int imageWidth,
            int imageHeight,
            String sha256
    ) {
    }
}
