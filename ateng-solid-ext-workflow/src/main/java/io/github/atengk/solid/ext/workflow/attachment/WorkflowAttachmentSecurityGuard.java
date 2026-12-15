package io.github.atengk.solid.ext.workflow.attachment;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.storage.exception.StorageException;
import io.github.atengk.boot.storage.guard.StorageFileType;
import io.github.atengk.boot.storage.guard.StorageGuard;
import io.github.atengk.boot.storage.properties.StorageGuardProperties;
import io.github.atengk.solid.ext.workflow.api.properties.SolidExtWorkflowProperties;
import io.github.atengk.solid.ext.workflow.api.result.ExtWorkflowResultCode;
import org.springframework.util.StringUtils;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 审批工作流附件安全守卫（与 {@code ext-file} 及全局容器 {@code StorageGuard} 物理零耦合）。
 * <p>
 * 负责路径穿越过滤、安全文件名规范化、白名单扩展名核验（硬拦截可执行脚本格式）、
 * 8KB 文件头魔数嗅探及面向对象存储的三模协议裁决与签名请求头清洗。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
public class WorkflowAttachmentSecurityGuard {

    /**
     * 读取头部魔数校验的最大区间长度（8KB）
     */
    public static final int HEADER_SNIFF_BYTES = 8192;

    /**
     * 审批附件存储键前缀
     */
    public static final String ATTACHMENT_PREFIX = "workflow/attachments/";

    /**
     * 临时废弃分片清理兜底前缀
     */
    public static final String TEMP_CLEANUP_PREFIX = "workflow/attachments/tmp/";

    /**
     * 三模上传协议编码：单次预签名直传
     */
    public static final String MODE_PRESIGNED_SINGLE = "PRESIGNED_SINGLE";

    /**
     * 三模上传协议编码：多片预签名直传
     */
    public static final String MODE_PRESIGNED_MULTIPART = "PRESIGNED_MULTIPART";

    /**
     * 三模上传协议编码：服务端受控二进制流分片代理
     */
    public static final String MODE_SERVER_PROXY = "SERVER_PROXY";

    /**
     * 硬禁止的网页、脚本与可执行程序扩展名黑名单
     */
    public static final Set<String> FORBIDDEN_DANGEROUS_EXTENSIONS = Set.of(
            "svg", "html", "htm", "xhtml", "xml",
            "js", "mjs", "cjs", "jsx", "ts", "tsx", "jsp", "jspx", "php", "phtml", "asp", "aspx",
            "sh", "bash", "zsh", "bat", "cmd", "ps1", "vbs",
            "exe", "msi", "dll", "so", "dylib", "jar", "war", "ear", "class",
            "py", "rb", "pl", "tmp"
    );

    private static final Set<String> PLAIN_TEXT_EXTENSIONS = Set.of("txt", "csv");
    private static final Set<String> ZIP_CONTAINER_EXTENSIONS = Set.of("zip", "docx", "xlsx", "pptx");
    private static final Set<String> OLE2_EXTENSIONS = Set.of("doc", "xls", "ppt");
    private static final List<String> DISGUISED_SCRIPT_PREFIXES = List.of(
            "<!doctype html",
            "<html",
            "<svg",
            "<script",
            "<?php",
            "<%",
            "<?xml"
    );
    private static final DateTimeFormatter COMPACT_DATE = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final SolidExtWorkflowProperties properties;

    /**
     * 构造审批附件安全守卫。
     *
     * @param properties 工作流扩展配置属性
     */
    public WorkflowAttachmentSecurityGuard(SolidExtWorkflowProperties properties) {
        this.properties = properties != null ? properties : new SolidExtWorkflowProperties();
    }

    /**
     * 校验上传初始化阶段文件名、白名单扩展名、体积上限与声明 MIME 合法性。
     *
     * @param originalFilename 原始文件名
     * @param declaredMime     声明 MIME 类型（可空）
     * @param fileSize         声明字节大小
     * @return 规范化后的安全文件信息
     */
    public ValidatedAttachmentInit validateInit(String originalFilename, String declaredMime, Long fileSize) {
        if (fileSize == null || fileSize < 1L) {
            throw new BusinessException(ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID, "审批附件字节大小必须大于 0");
        }
        long maxFileSize = properties.getAttachment().resolveEffectiveMaxFileSizeBytes();
        if (fileSize > maxFileSize) {
            throw new BusinessException(
                    ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID,
                    "审批附件大小超过允许上限（" + maxFileSize + " 字节）"
            );
        }
        String safeName = sanitizeFilename(originalFilename);
        Set<String> allowed = normalizeAllowedExtensions(properties.getAttachment().getAllowedExtensions());
        String ext = extractAndCheckExtension(safeName, allowed);
        String safeMime = sanitizeMime(declaredMime, ext);
        return new ValidatedAttachmentInit(safeName, ext, safeMime);
    }

    /**
     * 对存储对象前 8KB 头部字节执行文件头魔数一致性校验与脚本伪装嗅探。
     *
     * @param safeFilename 净化后的安全文件名
     * @param headerBytes  文件前 8KB 头部字节
     * @param declaredMime 初始化阶段记录的安全 MIME
     * @return 核验通过后的规范安全 MIME 类型
     */
    public String inspectHeaderBytes(String safeFilename, byte[] headerBytes, String declaredMime) {
        if (headerBytes == null || headerBytes.length == 0) {
            throw new BusinessException(
                    ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID, "审批附件内容为空，无法通过文件头校验");
        }
        Set<String> allowed = normalizeAllowedExtensions(properties.getAttachment().getAllowedExtensions());
        String ext = extractAndCheckExtension(safeFilename, allowed);

        StorageFileType sniffed = StorageGuard.sniff(headerBytes);
        if (sniffed != null && (sniffed.isDangerous() || sniffed == StorageFileType.SVG || sniffed == StorageFileType.XML)) {
            throw new BusinessException(
                    ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID,
                    "检测到高危可执行或脚本伪装文件头特征，已拒绝入库"
            );
        }
        if (looksLikeDisguisedMarkupOrScript(headerBytes)) {
            throw new BusinessException(
                    ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID,
                    "检测到伪装 HTML/SVG/XML/脚本载荷，已拒绝入库"
            );
        }
        if (PLAIN_TEXT_EXTENSIONS.contains(ext) && containsNulByte(headerBytes)) {
            throw new BusinessException(
                    ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID,
                    "纯文本附件检测到二进制内容特征，已拒绝入库"
            );
        }
        if (ZIP_CONTAINER_EXTENSIONS.contains(ext) && sniffed != StorageFileType.ZIP) {
            throw new BusinessException(
                    ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID,
                    "文件头魔数与 ." + ext + "（ZIP/OOXML 格式）不匹配"
            );
        }
        if (OLE2_EXTENSIONS.contains(ext) && sniffed != StorageFileType.OLE2) {
            throw new BusinessException(
                    ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID,
                    "文件头魔数与 ." + ext + "（OLE2 文档格式）不匹配"
            );
        }
        if ("pdf".equals(ext) && sniffed != StorageFileType.PDF) {
            throw new BusinessException(
                    ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID,
                    "文件头魔数与 .pdf 格式不匹配"
            );
        }
        if ("png".equals(ext) && sniffed != StorageFileType.PNG) {
            throw new BusinessException(
                    ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID,
                    "文件头魔数与 .png 图片格式不匹配"
            );
        }
        if (("jpg".equals(ext) || "jpeg".equals(ext)) && sniffed != StorageFileType.JPEG) {
            throw new BusinessException(
                    ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID,
                    "文件头魔数与 .jpg/.jpeg 图片格式不匹配"
            );
        }

        StorageGuardProperties guardProps = new StorageGuardProperties();
        guardProps.setEnabled(true);
        guardProps.setStrictMagicCheck(true);
        guardProps.setAllowedExtensions(allowed);
        guardProps.setDisallowedExtensions(FORBIDDEN_DANGEROUS_EXTENSIONS);
        guardProps.setMaxFileSize(properties.getAttachment().getMaxFileSize());
        StorageGuard isolatedGuard = new StorageGuard(guardProps);
        try {
            isolatedGuard.inspect("check." + ext, new ByteArrayInputStream(headerBytes), declaredMime);
        } catch (StorageException ex) {
            throw new BusinessException(ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID, ex.getMsg(), ex);
        }
        return resolveCanonicalMime(ext, declaredMime);
    }

    /**
     * 生成标准化且隔离的审批附件对象存储键：{@code workflow/attachments/{tenantId}/{yyyyMMdd}/{attachmentId}.{ext}}。
     *
     * @param tenantId     工作租户主键
     * @param attachmentId 附件主键（雪花 ID）
     * @param fileExt      规范小写扩展名
     * @param date         东八区日期
     * @return 对象存储相对键
     */
    public static String generateObjectKey(Long tenantId, Long attachmentId, String fileExt, LocalDate date) {
        return String.format("%s%d/%s/%d.%s", ATTACHMENT_PREFIX, tenantId, date.format(COMPACT_DATE), attachmentId, fileExt);
    }

    /**
     * 过滤浏览器 Fetch API 禁止或敏感的预签名请求头（{@code content-length} / {@code host} / {@code connection}）。
     *
     * @param rawHeaders 存储签名返回请求头
     * @return 安全不可变请求头映射
     */
    public static Map<String, String> sanitizePresignedHeaders(Map<String, String> rawHeaders) {
        if (rawHeaders == null || rawHeaders.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> filtered = new LinkedHashMap<>(rawHeaders.size());
        for (Map.Entry<String, String> entry : rawHeaders.entrySet()) {
            String key = entry.getKey();
            if (!StringUtils.hasText(key)) {
                continue;
            }
            String lower = key.trim().toLowerCase(Locale.ROOT);
            if ("content-length".equals(lower) || "host".equals(lower) || "connection".equals(lower)) {
                continue;
            }
            filtered.put(key, entry.getValue());
        }
        return Collections.unmodifiableMap(filtered);
    }

    private static Set<String> normalizeAllowedExtensions(List<String> configured) {
        if (configured == null || configured.isEmpty()) {
            throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID, "未配置允许上传的审批附件扩展名");
        }
        Set<String> normalized = new LinkedHashSet<>(configured.size());
        for (String item : configured) {
            if (!StringUtils.hasText(item)) {
                continue;
            }
            String clean = item.trim().toLowerCase(Locale.ROOT);
            while (clean.startsWith(".")) {
                clean = clean.substring(1).trim();
            }
            if (!clean.isEmpty() && !FORBIDDEN_DANGEROUS_EXTENSIONS.contains(clean)) {
                normalized.add(clean);
            }
        }
        if (normalized.isEmpty()) {
            throw new BusinessException(ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID, "允许上传的审批附件扩展名白名单无效");
        }
        return Set.copyOf(normalized);
    }

    private static String sanitizeFilename(String raw) {
        if (!StringUtils.hasText(raw)) {
            throw new BusinessException(ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID, "附件文件名不能为空");
        }
        String trimmed = raw.trim();
        if (trimmed.contains("..") || trimmed.indexOf('\0') >= 0) {
            throw new BusinessException(ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID, "附件文件名包含非法路径穿越字符");
        }
        int slashIdx = Math.max(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'));
        String baseName = slashIdx >= 0 ? trimmed.substring(slashIdx + 1).trim() : trimmed;
        if (baseName.isEmpty() || baseName.length() > 255) {
            throw new BusinessException(ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID, "附件文件名长度不合法");
        }
        return baseName;
    }

    private static String extractAndCheckExtension(String safeFilename, Set<String> allowed) {
        int dotIdx = safeFilename.lastIndexOf('.');
        if (dotIdx <= 0 || dotIdx == safeFilename.length() - 1) {
            throw new BusinessException(ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID, "审批附件必须包含有效扩展名");
        }
        String ext = safeFilename.substring(dotIdx + 1).trim().toLowerCase(Locale.ROOT);
        if (FORBIDDEN_DANGEROUS_EXTENSIONS.contains(ext) || !allowed.contains(ext)) {
            throw new BusinessException(
                    ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID,
                    "不支持或高危禁止的审批附件扩展名: " + ext
            );
        }
        return ext;
    }

    private static String sanitizeMime(String declaredMime, String ext) {
        if (!StringUtils.hasText(declaredMime)) {
            return resolveCanonicalMime(ext, null);
        }
        String trimmed = declaredMime.trim();
        if (trimmed.indexOf('\r') >= 0 || trimmed.indexOf('\n') >= 0 || trimmed.length() > 128) {
            throw new BusinessException(ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID, "附件 MIME 类型格式不合法");
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.contains("svg") || lower.contains("html") || lower.contains("javascript")) {
            throw new BusinessException(ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID, "禁止的附件 MIME 类型: " + trimmed);
        }
        return trimmed;
    }

    private static String resolveCanonicalMime(String ext, String fallback) {
        return switch (ext) {
            case "pdf" -> "application/pdf";
            case "png" -> "image/png";
            case "jpg", "jpeg" -> "image/jpeg";
            case "webp" -> "image/webp";
            case "zip" -> "application/zip";
            case "txt" -> "text/plain";
            case "csv" -> "text/csv";
            case "doc" -> "application/msword";
            case "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            case "xls" -> "application/vnd.ms-excel";
            case "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            case "ppt" -> "application/vnd.ms-powerpoint";
            case "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation";
            default -> StringUtils.hasText(fallback) ? fallback : "application/octet-stream";
        };
    }

    private static boolean containsNulByte(byte[] bytes) {
        int inspectLen = Math.min(bytes.length, HEADER_SNIFF_BYTES);
        for (int i = 0; i < inspectLen; i++) {
            if (bytes[i] == 0) {
                return true;
            }
        }
        return false;
    }

    private static boolean looksLikeDisguisedMarkupOrScript(byte[] headerBytes) {
        int inspectLen = Math.min(headerBytes.length, HEADER_SNIFF_BYTES);
        int start = 0;
        if (inspectLen >= 3
                && (headerBytes[0] & 0xFF) == 0xEF
                && (headerBytes[1] & 0xFF) == 0xBB
                && (headerBytes[2] & 0xFF) == 0xBF) {
            start = 3;
        }
        String snippet = new String(headerBytes, start, inspectLen - start, StandardCharsets.UTF_8)
                .trim()
                .toLowerCase(Locale.ROOT);
        for (String prefix : DISGUISED_SCRIPT_PREFIXES) {
            if (snippet.startsWith(prefix) || snippet.contains("<script")) {
                return true;
            }
        }
        return false;
    }

    /**
     * 初始化附件声明校验结果。
     *
     * @param originalName 净化后文件名
     * @param fileExt      规范小写扩展名
     * @param contentType  规范化安全 MIME
     */
    public record ValidatedAttachmentInit(String originalName, String fileExt, String contentType) {
    }
}
