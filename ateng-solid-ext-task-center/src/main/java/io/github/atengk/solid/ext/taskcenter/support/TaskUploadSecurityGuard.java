package io.github.atengk.solid.ext.taskcenter.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.storage.exception.StorageException;
import io.github.atengk.boot.storage.guard.StorageFileType;
import io.github.atengk.boot.storage.guard.StorageGuard;
import io.github.atengk.boot.storage.properties.StorageGuardProperties;
import io.github.atengk.solid.ext.taskcenter.enums.ExtTaskCenterResultCode;
import io.github.atengk.solid.ext.taskcenter.properties.SolidExtTaskCenterProperties;
import org.springframework.util.StringUtils;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 异步任务导入源文件安全守卫（与 {@code ext-file} 及容器全局 {@code StorageGuard} 物理隔离），
 * 负责路径穿越拦截、按目标处理器声明的白名单扩展名校验与提交一步消费阶段的 8KB 魔数嗅探。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public class TaskUploadSecurityGuard {

    /**
     * 一步安全闸读取文件头部魔数的最大区间长度（8KB）
     */
    public static final int HEADER_SNIFF_BYTES = 8192;

    /**
     * 硬禁止的脚本、网页与可执行文件扩展名黑名单
     */
    public static final Set<String> FORBIDDEN_DANGEROUS_EXTENSIONS = Set.of(
            "svg", "html", "htm", "xhtml", "xml",
            "js", "mjs", "cjs", "jsp", "jspx", "php", "phtml", "asp", "aspx",
            "sh", "bash", "zsh", "bat", "cmd", "ps1", "vbs",
            "exe", "msi", "dll", "so", "dylib", "jar", "war", "ear", "class",
            "py", "rb", "pl", "tmp"
    );

    private static final Set<String> PLAIN_TEXT_EXTENSIONS = Set.of("csv", "txt", "json");
    private static final List<String> DISGUISED_SCRIPT_PREFIXES = List.of(
            "<!doctype html",
            "<html",
            "<svg",
            "<script",
            "<?php",
            "<%",
            "<?xml"
    );

    private final SolidExtTaskCenterProperties properties;

    /**
     * 构造任务源文件安全守卫。
     *
     * @param properties 任务中心配置属性
     */
    public TaskUploadSecurityGuard(SolidExtTaskCenterProperties properties) {
        this.properties = properties;
    }

    /**
     * 校验上传初始化阶段文件名、目标处理器允许扩展名及声明 MIME 合法性。
     *
     * @param originalFilename  客户端原始文件名
     * @param declaredMime      客户端声明 MIME（可空）
     * @param allowedExtensions 目标处理器声明的允许扩展名白名单
     * @return 校验规范化结果
     */
    public ValidatedInitFile validateInit(
            String originalFilename,
            String declaredMime,
            Set<String> allowedExtensions
    ) {
        String safeName = sanitizeFilename(originalFilename);
        String ext = extractAndCheckExtension(safeName, normalizeAllowedExtensions(allowedExtensions));
        String safeMime = sanitizeMime(declaredMime, ext);
        return new ValidatedInitFile(safeName, ext, safeMime);
    }

    /**
     * 对存储对象前 8KB 头部字节执行高危魔数拦截、伪装脚本嗅探及严格类型一致性核验。
     *
     * @param safeFilename      净化后的文件名
     * @param allowedExtensions 目标处理器声明的允许扩展名白名单
     * @param headerBytes       对象前 8KB 头部字节
     * @param declaredMime      初始化阶段保存的安全 MIME
     */
    public void inspectHeaderBytes(
            String safeFilename,
            Set<String> allowedExtensions,
            byte[] headerBytes,
            String declaredMime
    ) {
        if (headerBytes == null || headerBytes.length == 0) {
            throw new BusinessException(
                    ExtTaskCenterResultCode.TASK_UPLOAD_FILE_TYPE_INVALID, "源文件内容为空，无法通过安全魔数校验");
        }
        Set<String> normalizedAllowed = normalizeAllowedExtensions(allowedExtensions);
        String ext = extractAndCheckExtension(safeFilename, normalizedAllowed);

        StorageFileType sniffed = StorageGuard.sniff(headerBytes);
        if (sniffed != null && (sniffed.isDangerous() || sniffed == StorageFileType.SVG || sniffed == StorageFileType.XML)) {
            throw new BusinessException(
                    ExtTaskCenterResultCode.TASK_UPLOAD_FILE_TYPE_INVALID,
                    "检测到高危可执行或脚本伪装文件头特征，已清理并拒绝提交"
            );
        }
        if (!PLAIN_TEXT_EXTENSIONS.contains(ext) && looksLikeDisguisedMarkupOrScript(headerBytes)) {
            throw new BusinessException(
                    ExtTaskCenterResultCode.TASK_UPLOAD_FILE_TYPE_INVALID,
                    "检测到伪装 HTML/SVG/XML/脚本载荷，已清理并拒绝提交"
            );
        }
        if ("xlsx".equals(ext) && sniffed != StorageFileType.ZIP) {
            throw new BusinessException(
                    ExtTaskCenterResultCode.TASK_UPLOAD_FILE_TYPE_INVALID,
                    "文件头魔数与 .xlsx（OOXML ZIP 封装）格式不匹配，请检查是否伪装扩展名或文件已损坏"
            );
        }
        if ("xls".equals(ext) && sniffed != StorageFileType.OLE2) {
            throw new BusinessException(
                    ExtTaskCenterResultCode.TASK_UPLOAD_FILE_TYPE_INVALID,
                    "文件头魔数与 .xls（OLE2 二进制工作簿）格式不匹配"
            );
        }

        StorageGuardProperties guardProps = new StorageGuardProperties();
        guardProps.setEnabled(true);
        guardProps.setStrictMagicCheck(true);
        guardProps.setAllowedExtensions(normalizedAllowed);
        guardProps.setDisallowedExtensions(FORBIDDEN_DANGEROUS_EXTENSIONS);
        guardProps.setMaxFileSize(properties.getMaxFileSize());
        StorageGuard isolatedGuard = new StorageGuard(guardProps);
        try {
            isolatedGuard.inspect("check." + ext, new ByteArrayInputStream(headerBytes), declaredMime);
        } catch (StorageException ex) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_UPLOAD_FILE_TYPE_INVALID, ex.getMsg(), ex);
        }
    }

    private static Set<String> normalizeAllowedExtensions(Set<String> allowedExtensions) {
        if (allowedExtensions == null || allowedExtensions.isEmpty()) {
            throw new BusinessException(
                    ExtTaskCenterResultCode.TASK_PARAMS_INVALID, "目标任务未配置允许的源文件扩展名");
        }
        Set<String> normalized = new LinkedHashSet<>(allowedExtensions.size());
        for (String item : allowedExtensions) {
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
            throw new BusinessException(
                    ExtTaskCenterResultCode.TASK_UPLOAD_FILE_TYPE_INVALID, "目标任务允许的文件扩展名无效");
        }
        return Set.copyOf(normalized);
    }

    private static String sanitizeFilename(String raw) {
        if (!StringUtils.hasText(raw)) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_UPLOAD_FILE_TYPE_INVALID, "文件名不能为空");
        }
        String trimmed = raw.trim();
        if (trimmed.contains("..") || trimmed.indexOf('\0') >= 0) {
            throw new BusinessException(
                    ExtTaskCenterResultCode.TASK_UPLOAD_FILE_TYPE_INVALID, "文件名包含非法路径穿越字符");
        }
        int slashIdx = Math.max(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'));
        String baseName = slashIdx >= 0 ? trimmed.substring(slashIdx + 1).trim() : trimmed;
        if (baseName.isEmpty() || baseName.length() > 255) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_UPLOAD_FILE_TYPE_INVALID, "文件名长度不合法");
        }
        return baseName;
    }

    private static String extractAndCheckExtension(String safeFilename, Set<String> allowed) {
        int dotIdx = safeFilename.lastIndexOf('.');
        if (dotIdx <= 0 || dotIdx == safeFilename.length() - 1) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_UPLOAD_FILE_TYPE_INVALID, "源文件必须包含有效扩展名");
        }
        String ext = safeFilename.substring(dotIdx + 1).trim().toLowerCase(Locale.ROOT);
        if (FORBIDDEN_DANGEROUS_EXTENSIONS.contains(ext) || !allowed.contains(ext)) {
            throw new BusinessException(
                    ExtTaskCenterResultCode.TASK_UPLOAD_FILE_TYPE_INVALID, "不支持的源文件扩展名: " + ext);
        }
        return ext;
    }

    private static String sanitizeMime(String declaredMime, String ext) {
        if (!StringUtils.hasText(declaredMime)) {
            return "xlsx".equals(ext)
                    ? "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                    : "application/octet-stream";
        }
        String trimmed = declaredMime.trim();
        if (trimmed.indexOf('\r') >= 0 || trimmed.indexOf('\n') >= 0 || trimmed.length() > 128) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_UPLOAD_FILE_TYPE_INVALID, "MIME 类型格式不合法");
        }
        if ("svg".equalsIgnoreCase(ext) || trimmed.toLowerCase(Locale.ROOT).contains("svg")) {
            throw new BusinessException(
                    ExtTaskCenterResultCode.TASK_UPLOAD_FILE_TYPE_INVALID, "不允许的 MIME 类型: " + trimmed);
        }
        return trimmed;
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
     * 初始化文件校验规范化结果。
     *
     * @param originalName 净化后文件名
     * @param fileExt      规范小写扩展名
     * @param contentType  安全 MIME 内容类型
     */
    public record ValidatedInitFile(String originalName, String fileExt, String contentType) {
    }
}
