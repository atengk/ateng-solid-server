package io.github.atengk.solid.ext.ai.rag;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.segment.TextSegment;
import io.github.atengk.boot.ai.rag.parser.DocumentParserManager;
import io.github.atengk.boot.ai.rag.parser.ExcelDocumentParser;
import io.github.atengk.boot.ai.rag.parser.ParseOptions;
import io.github.atengk.boot.ai.rag.parser.ParsedDocument;
import io.github.atengk.boot.ai.rag.parser.PdfDocumentParser;
import io.github.atengk.boot.ai.rag.parser.TextDocumentParser;
import io.github.atengk.boot.ai.rag.parser.WordDocumentParser;
import io.github.atengk.boot.ai.rag.splitter.DocumentSplitter;
import io.github.atengk.boot.ai.rag.splitter.MarkdownHeaderSplitter;
import io.github.atengk.boot.ai.rag.splitter.RecursiveCharacterSplitter;
import io.github.atengk.solid.ext.ai.enums.AiKbFileFormat;
import io.github.atengk.solid.ext.ai.enums.AiKbSplitterType;
import io.github.atengk.solid.ext.ai.support.AiKbDocSecurityGuard;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 知识库纯文本解析与自适应分块器（首期显式禁用视觉多模态转述 {@code VisionCaptionEnhancer}，兜底锁定 POI OOXML 膨胀比限制）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class AiKbDocumentParserAndSplitter {

    private final DocumentParserManager parserManager;

    public AiKbDocumentParserAndSplitter() {
        // 显式使用无视觉增强器的解析器列表，确保禁用图像多模态 Caption 调用
        this.parserManager = new DocumentParserManager(List.of(
                new PdfDocumentParser(),
                new WordDocumentParser(),
                new ExcelDocumentParser(),
                new TextDocumentParser()
        ));
    }

    /**
     * 解析原始文件字节或手工纯文本并按知识库配置策略切分为文本片段。
     *
     * @param fileBytes    文件原始字节数组
     * @param filename     原始文件名或标题
     * @param format       规范文档格式
     * @param splitterType 分段策略枚举
     * @param chunkSize    分段目标长度
     * @param chunkOverlap 分段重叠长度
     * @return 非空有效切片结果列表
     */
    public ParsedSplitResult parseAndSplit(
            byte[] fileBytes,
            String filename,
            AiKbFileFormat format,
            AiKbSplitterType splitterType,
            int chunkSize,
            int chunkOverlap
    ) {
        if (fileBytes == null || fileBytes.length == 0) {
            return new ParsedSplitResult("", Collections.emptyList());
        }
        AiKbFileFormat safeFormat = format != null ? format : AiKbFileFormat.TXT;
        if (safeFormat == AiKbFileFormat.DOCX || safeFormat == AiKbFileFormat.XLSX) {
            ZipSecureFile.setMinInflateRatio(AiKbDocSecurityGuard.MIN_OOXML_INFLATE_RATIO);
        }

        String extractedText;
        Map<String, Object> baseMetadata = new LinkedHashMap<>();
        if (safeFormat == AiKbFileFormat.TXT || safeFormat == AiKbFileFormat.MD) {
            extractedText = decodeUtf8StrippingBom(fileBytes);
        } else {
            ParseOptions options = ParseOptions.builder()
                    .filename(filename)
                    .format(safeFormat.toDocumentFormat())
                    .charset(StandardCharsets.UTF_8)
                    .extractTitle(true)
                    .extractMetadata(true)
                    .build();
            ParsedDocument parsed = parserManager.parse(new ByteArrayInputStream(fileBytes), options);
            extractedText = parsed != null ? parsed.getText() : "";
            if (parsed != null && parsed.getPageCount() > 0) {
                baseMetadata.put("page_count", parsed.getPageCount());
            }
            if (parsed != null && parsed.hasTitle()) {
                baseMetadata.put("title", parsed.getTitle());
            }
        }

        String normalizedText = extractedText != null ? extractedText.trim() : "";
        if (!StringUtils.hasText(normalizedText)) {
            return new ParsedSplitResult("", Collections.emptyList());
        }

        List<SplitChunk> chunks = splitText(normalizedText, baseMetadata, splitterType, chunkSize, chunkOverlap);
        return new ParsedSplitResult(normalizedText, chunks);
    }

    /**
     * 对手工文本/Markdown 直接执行切分（不经二进制文档解析器）。
     *
     * @param text         纯文本内容
     * @param docName      文档标题
     * @param splitterType 分段策略枚举
     * @param chunkSize    分段目标长度
     * @param chunkOverlap 分段重叠长度
     * @return 非空有效切片结果列表
     */
    public ParsedSplitResult splitManualText(
            String text,
            String docName,
            AiKbSplitterType splitterType,
            int chunkSize,
            int chunkOverlap
    ) {
        if (!StringUtils.hasText(text)) {
            return new ParsedSplitResult("", Collections.emptyList());
        }
        Map<String, Object> baseMetadata = new LinkedHashMap<>();
        if (StringUtils.hasText(docName)) {
            baseMetadata.put("title", docName.trim());
        }
        List<SplitChunk> chunks = splitText(text.trim(), baseMetadata, splitterType, chunkSize, chunkOverlap);
        return new ParsedSplitResult(text.trim(), chunks);
    }

    private List<SplitChunk> splitText(
            String text,
            Map<String, Object> baseMetadata,
            AiKbSplitterType splitterType,
            int chunkSize,
            int chunkOverlap
    ) {
        int safeChunkSize = Math.max(50, Math.min(chunkSize, 4000));
        int safeOverlap = Math.max(0, Math.min(chunkOverlap, safeChunkSize / 2));

        DocumentSplitter splitter = splitterType == AiKbSplitterType.MARKDOWN_HEADER
                ? new MarkdownHeaderSplitter(safeChunkSize, safeOverlap)
                : new RecursiveCharacterSplitter(safeChunkSize, safeOverlap);

        List<TextSegment> segments = splitter.split(text, Metadata.from(baseMetadata));
        if (CollectionUtils.isEmpty(segments)) {
            return List.of(new SplitChunk(1, text, Collections.unmodifiableMap(new LinkedHashMap<>(baseMetadata))));
        }

        List<SplitChunk> result = new ArrayList<>(segments.size());
        int chunkNo = 1;
        for (TextSegment seg : segments) {
            if (seg == null || !StringUtils.hasText(seg.text())) {
                continue;
            }
            Map<String, Object> meta = seg.metadata() != null
                    ? new LinkedHashMap<>(seg.metadata().toMap())
                    : new LinkedHashMap<>();
            result.add(new SplitChunk(chunkNo++, seg.text().trim(), Collections.unmodifiableMap(meta)));
        }
        if (result.isEmpty()) {
            return List.of(new SplitChunk(1, text, Collections.unmodifiableMap(new LinkedHashMap<>(baseMetadata))));
        }
        return Collections.unmodifiableList(result);
    }

    private static String decodeUtf8StrippingBom(byte[] bytes) {
        int offset = 0;
        if (bytes.length >= 3
                && (bytes[0] & 0xFF) == 0xEF
                && (bytes[1] & 0xFF) == 0xBB
                && (bytes[2] & 0xFF) == 0xBF) {
            offset = 3;
        }
        return new String(bytes, offset, bytes.length - offset, StandardCharsets.UTF_8);
    }

    /**
     * 单条解析分段产物。
     *
     * @param chunkNo  1-based 切片顺序号
     * @param content  切片正文
     * @param metadata 分段抽取元数据（如页码、Markdown 标题路径）
     */
    public record SplitChunk(int chunkNo, String content, Map<String, Object> metadata) {
    }

    /**
     * 解析与分块整体输出。
     *
     * @param rawText 抽取后的完整文本
     * @param chunks  分段结果集合
     */
    public record ParsedSplitResult(String rawText, List<SplitChunk> chunks) {
    }
}
