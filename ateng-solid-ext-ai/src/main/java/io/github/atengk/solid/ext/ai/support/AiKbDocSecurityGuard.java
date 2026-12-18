package io.github.atengk.solid.ext.ai.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.storage.guard.StorageFileType;
import io.github.atengk.boot.storage.guard.StorageGuard;
import io.github.atengk.solid.ext.ai.enums.AiKbFileFormat;
import io.github.atengk.solid.ext.ai.enums.ExtAiResultCode;
import org.springframework.util.StringUtils;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipFile;
import org.apache.commons.compress.utils.SeekableInMemoryByteChannel;

import java.io.IOException;
import java.io.InputStream;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;

/**
 * 知识库文档安全闸守卫（零 Servlet 依赖）：负责 20MB 体积截断、5 类白名单格式识别、
 * 8KB 魔数与脚本伪装拦截、OOXML Zip 炸弹防护、纯文本 UTF-8 核验及 SHA-256 摘要计算。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class AiKbDocSecurityGuard {

    /**
     * 头部魔数采样字节数（8KB）
     */
    public static final int HEADER_SNIFF_BYTES = 8192;

    /**
     * OOXML 压缩包最大允许条目总数上限
     */
    public static final int MAX_OOXML_ENTRY_COUNT = 10_000;

    /**
     * OOXML 单条目及总解压字节安全上限（50MB）
     */
    public static final long MAX_OOXML_UNCOMPRESSED_BYTES = 50L * 1024 * 1024;

    /**
     * OOXML 最小允许压缩比阈值（起算阈值 100KB，最大允许 100 倍膨胀）
     */
    public static final double MIN_OOXML_INFLATE_RATIO = 0.01d;

    private static final long MIN_INFLATE_RATIO_CHECK_BYTES = 100L * 1024;

    private static final List<String> DISGUISED_MARKUP_PREFIXES = List.of(
            "<svg",
            "<!doctype html",
            "<html",
            "<script",
            "<?php",
            "<%",
            "<?xml"
    );

    /**
     * 有界读取输入流字节数组（超过 {@code maxBytes} 立即中断并抛出 {@code 123014}，防止超大流撑爆堆内存）。
     *
     * @param inputStream 原始字节流
     * @param maxBytes    允许的最大字节数
     * @return 读取到的字节数组
     */
    public byte[] readBoundedBytes(InputStream inputStream, long maxBytes) {
        if (inputStream == null) {
            throw new BusinessException(ExtAiResultCode.AI_KB_DOC_FORMAT_INVALID, "上传文件内容不能为空");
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
                            ExtAiResultCode.AI_KB_DOC_FORMAT_INVALID,
                            "上传文件大小超出允许上限（" + effectiveMax + " 字节）"
                    );
                }
                out.write(buffer, 0, read);
            }
            if (total <= 0L) {
                throw new BusinessException(ExtAiResultCode.AI_KB_DOC_FORMAT_INVALID, "上传文件内容不能为空");
            }
            return out.toByteArray();
        } catch (BusinessException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new BusinessException(ExtAiResultCode.AI_KB_DOC_FORMAT_INVALID, "读取上传文件流失败", ex);
        }
    }

    /**
     * 在上传初始化阶段校验证明的文件名扩展名与声明体积（拒止旧版 .doc/.xls 及脚本文件）。
     *
     * @param originalFilename 客户端原始文件名
     * @param declaredSize     声明字节数
     * @param maxFileBytes     允许上限（默认 20MB）
     * @return 校验结果（包含格式枚举与净化文件名）
     */
    public DeclaredKbUpload validateDeclaredUpload(String originalFilename, long declaredSize, long maxFileBytes) {
        String safeFilename = AiContextSupport.sanitizeFilename(originalFilename);
        String ext = AiContextSupport.extractExtension(safeFilename);
        AiKbFileFormat format = AiKbFileFormat.fromExtension(ext);
        if (format == null) {
            throw new BusinessException(
                    ExtAiResultCode.AI_KB_DOC_FORMAT_INVALID,
                    "仅支持 PDF、DOCX、XLSX、TXT、MD 五类文档格式，暂不支持: " + (ext.isEmpty() ? safeFilename : "." + ext)
            );
        }
        long effectiveMax = Math.max(1L, maxFileBytes);
        if (declaredSize < 1L || declaredSize > effectiveMax) {
            throw new BusinessException(
                    ExtAiResultCode.AI_KB_DOC_FORMAT_INVALID,
                    "文档体积必须在 1 ~ " + effectiveMax + " 字节之间"
            );
        }
        return new DeclaredKbUpload(format, safeFilename);
    }

    /**
     * 在一步原子消费提交阶段执行严格字节级安全校验（8KB 魔数、脚本拦截、OOXML Zip 炸弹防护与 SHA-256 计算）。
     *
     * @param bytes            完整落盘字节数组
     * @param originalFilename 原始文件名
     * @param maxFileBytes     单文件上限
     * @return 核验通过后的文件摘要信息
     */
    public ValidatedKbFile validateFileBytes(byte[] bytes, String originalFilename, long maxFileBytes) {
        if (bytes == null || bytes.length == 0) {
            throw new BusinessException(ExtAiResultCode.AI_KB_DOC_FORMAT_INVALID, "文档内容不能为空");
        }
        DeclaredKbUpload declared = validateDeclaredUpload(originalFilename, bytes.length, maxFileBytes);
        AiKbFileFormat format = declared.format();
        String safeFilename = declared.safeFilename();

        switch (format) {
            case PDF -> validatePdfBytes(bytes);
            case DOCX -> validateOoxmlArchive(bytes, ".docx", "word/document.xml");
            case XLSX -> validateOoxmlArchive(bytes, ".xlsx", "xl/workbook.xml");
            case TXT, MD -> validateUtf8TextBytes(bytes);
        }

        String sha256 = AiContextSupport.sha256Hex(bytes);
        return new ValidatedKbFile(format, safeFilename, format.getContentType(), bytes.length, sha256);
    }

    private void validatePdfBytes(byte[] bytes) {
        if (looksLikeBinaryMarkupOrScript(bytes, true) || !isPdfMagic(bytes)) {
            throw new BusinessException(ExtAiResultCode.AI_KB_DOC_FORMAT_INVALID, "PDF 魔数校验失败或检测到疑似伪装脚本内容");
        }
    }

    private void validateOoxmlArchive(byte[] bytes, String extLabel, String requiredEntryPath) {
        if (looksLikeBinaryMarkupOrScript(bytes, true) || !isZipMagic(bytes)) {
            throw new BusinessException(
                    ExtAiResultCode.AI_KB_DOC_FORMAT_INVALID,
                    extLabel + " 文件头部不符合 OOXML ZIP 魔数规范（已拒止伪装文件或旧版二进制格式）"
            );
        }
        StorageFileType sniffed = StorageGuard.sniff(sliceHeader(bytes));
        if (sniffed != StorageFileType.ZIP) {
            throw new BusinessException(ExtAiResultCode.AI_KB_DOC_FORMAT_INVALID, extLabel + " 魔数嗅探校验未通过");
        }

        int entryCount = 0;
        long totalUncompressed = 0L;
        boolean hasRequiredEntry = false;
        byte[] buffer = new byte[8192];

        // 使用 Apache Commons Compress ZipFile（基于 Central Directory），兼容 Fesod/SXSSF 等写入 Data Descriptor（局部头 size=0）的 OOXML 包
        try (ZipFile zipFile = ZipFile.builder()
                .setSeekableByteChannel(new SeekableInMemoryByteChannel(bytes))
                .get()) {
            Enumeration<ZipArchiveEntry> entries = zipFile.getEntries();
            while (entries.hasMoreElements()) {
                ZipArchiveEntry entry = entries.nextElement();
                entryCount++;
                if (entryCount > MAX_OOXML_ENTRY_COUNT) {
                    throw new BusinessException(
                            ExtAiResultCode.AI_KB_DOC_FORMAT_INVALID,
                            extLabel + " 压缩包条目数超出安全上限（" + MAX_OOXML_ENTRY_COUNT + "）"
                    );
                }
                String rawName = entry.getName();
                if (rawName != null) {
                    String normalized = rawName.replace('\\', '/');
                    if (normalized.contains("..") || normalized.startsWith("/") || normalized.contains(":")) {
                        throw new BusinessException(
                                ExtAiResultCode.AI_KB_DOC_FORMAT_INVALID,
                                extLabel + " 压缩包内包含非法路径穿越条目"
                        );
                    }
                    if (requiredEntryPath.equals(normalized)) {
                        hasRequiredEntry = true;
                    }
                }
                if (entry.isDirectory()) {
                    continue;
                }

                long entryUncompressed = 0L;
                try (InputStream entryStream = zipFile.getInputStream(entry)) {
                    int read;
                    while ((read = entryStream.read(buffer)) != -1) {
                        entryUncompressed += read;
                        totalUncompressed += read;
                        if (entryUncompressed > MAX_OOXML_UNCOMPRESSED_BYTES
                                || totalUncompressed > MAX_OOXML_UNCOMPRESSED_BYTES) {
                            throw new BusinessException(
                                    ExtAiResultCode.AI_KB_DOC_FORMAT_INVALID,
                                    "检测到 " + extLabel + " 压缩包解压体积异常膨胀，已触发 Zip 炸弹防护阻断"
                            );
                        }
                        if (totalUncompressed > MIN_INFLATE_RATIO_CHECK_BYTES) {
                            double inflateRatio = (double) bytes.length / (double) totalUncompressed;
                            if (inflateRatio < MIN_OOXML_INFLATE_RATIO) {
                                throw new BusinessException(
                                        ExtAiResultCode.AI_KB_DOC_FORMAT_INVALID,
                                        "检测到 " + extLabel + " 压缩膨胀比异常过低，已触发 Zip 炸弹防护阻断"
                                );
                            }
                        }
                    }
                }
            }
        } catch (BusinessException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new BusinessException(ExtAiResultCode.AI_KB_DOC_FORMAT_INVALID, extLabel + " 压缩结构损坏或解压失败", ex);
        }

        if (!hasRequiredEntry) {
            throw new BusinessException(
                    ExtAiResultCode.AI_KB_DOC_FORMAT_INVALID,
                    "非法 " + extLabel + " 文档：缺少核心主部件 " + requiredEntryPath
            );
        }
    }

    private void validateUtf8TextBytes(byte[] bytes) {
        if (isPdfMagic(bytes) || isZipMagic(bytes) || isOle2Magic(bytes)
                || isExecutableMagic(bytes) || containsNulByte(bytes)) {
            throw new BusinessException(
                    ExtAiResultCode.AI_KB_DOC_FORMAT_INVALID,
                    "纯文本/Markdown 文档中检测到二进制或可执行魔数伪装，已拒绝入库"
            );
        }
        if (looksLikeBinaryMarkupOrScript(bytes, false)) {
            throw new BusinessException(
                    ExtAiResultCode.AI_KB_DOC_FORMAT_INVALID,
                    "检测到疑似 HTML/SVG/脚本伪装文本，已拒绝入库"
            );
        }

        int offset = hasUtf8Bom(bytes) ? 3 : 0;
        try {
            String decoded = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes, offset, bytes.length - offset))
                    .toString();
            if (!StringUtils.hasText(decoded)) {
                throw new BusinessException(ExtAiResultCode.AI_KB_DOC_FORMAT_INVALID, "文本文件内容不能为空白");
            }
        } catch (CharacterCodingException ex) {
            throw new BusinessException(
                    ExtAiResultCode.AI_KB_DOC_FORMAT_INVALID,
                    "纯文本/Markdown 文档必须采用合法 UTF-8 编码",
                    ex
            );
        }
    }

    private static byte[] sliceHeader(byte[] bytes) {
        int len = Math.min(bytes.length, HEADER_SNIFF_BYTES);
        byte[] header = new byte[len];
        System.arraycopy(bytes, 0, header, 0, len);
        return header;
    }

    private static boolean hasUtf8Bom(byte[] bytes) {
        return bytes.length >= 3
                && (bytes[0] & 0xFF) == 0xEF
                && (bytes[1] & 0xFF) == 0xBB
                && (bytes[2] & 0xFF) == 0xBF;
    }

    private static boolean isZipMagic(byte[] bytes) {
        return bytes.length >= 4
                && bytes[0] == 0x50
                && bytes[1] == 0x4B
                && bytes[2] == 0x03
                && bytes[3] == 0x04;
    }

    private static boolean isOle2Magic(byte[] bytes) {
        return bytes.length >= 8
                && (bytes[0] & 0xFF) == 0xD0
                && (bytes[1] & 0xFF) == 0xCF
                && (bytes[2] & 0xFF) == 0x11
                && (bytes[3] & 0xFF) == 0xE0;
    }

    private static boolean isExecutableMagic(byte[] bytes) {
        // PE ("MZ") 或 ELF ("\x7FELF")
        if (bytes.length >= 2 && bytes[0] == 0x4D && bytes[1] == 0x5A) {
            return true;
        }
        return bytes.length >= 4
                && bytes[0] == 0x7F
                && bytes[1] == 0x45
                && bytes[2] == 0x4C
                && bytes[3] == 0x46;
    }

    private static boolean isPdfMagic(byte[] bytes) {
        if (bytes == null || bytes.length < 5) {
            return false;
        }
        int start = hasUtf8Bom(bytes) ? 3 : 0;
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

    private static boolean containsNulByte(byte[] bytes) {
        int inspectLen = Math.min(bytes.length, HEADER_SNIFF_BYTES);
        for (int i = 0; i < inspectLen; i++) {
            if (bytes[i] == 0x00) {
                return true;
            }
        }
        return false;
    }

    private static boolean looksLikeBinaryMarkupOrScript(byte[] bytes, boolean rejectXmlPrefix) {
        int inspectLen = Math.min(bytes.length, HEADER_SNIFF_BYTES);
        int start = hasUtf8Bom(bytes) && inspectLen >= 3 ? 3 : 0;
        String snippet = new String(bytes, start, inspectLen - start, StandardCharsets.UTF_8)
                .trim()
                .toLowerCase(Locale.ROOT);
        for (String prefix : DISGUISED_MARKUP_PREFIXES) {
            if ("<?xml".equals(prefix) && !rejectXmlPrefix) {
                continue;
            }
            if (snippet.startsWith(prefix)) {
                return true;
            }
        }
        return snippet.contains("<script") || snippet.contains("<svg");
    }

    /**
     * 声明上传预检结果。
     *
     * @param format       白名单格式枚举
     * @param safeFilename 净化后的安全文件名
     */
    public record DeclaredKbUpload(AiKbFileFormat format, String safeFilename) {
    }

    /**
     * 完整字节核验通过的知识库文件元信息。
     *
     * @param format               白名单格式枚举
     * @param safeFilename         净化后的原始文件名
     * @param canonicalContentType 规范化 MIME 类型
     * @param fileSize             文件字节数
     * @param sha256               SHA-256 摘要
     */
    public record ValidatedKbFile(
            AiKbFileFormat format,
            String safeFilename,
            String canonicalContentType,
            long fileSize,
            String sha256
    ) {
    }
}
