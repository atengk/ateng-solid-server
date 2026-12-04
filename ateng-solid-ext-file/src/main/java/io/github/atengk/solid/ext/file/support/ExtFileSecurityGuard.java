package io.github.atengk.solid.ext.file.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.storage.exception.StorageException;
import io.github.atengk.boot.storage.guard.StorageFileType;
import io.github.atengk.boot.storage.guard.StorageGuard;
import io.github.atengk.boot.storage.properties.StorageGuardProperties;
import io.github.atengk.solid.ext.file.enums.ExtFileResultCode;
import io.github.atengk.solid.ext.file.properties.SolidExtFileProperties;
import org.springframework.util.StringUtils;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 附件中心独立安全守卫（彻底与内核头像及容器全局 {@code StorageGuard} 解耦），
 * 负责初始化阶段路径穿越净化、21 类白名单与黑名单校验、CRLF 头注入拦截及 confirm 阶段 8KB 头部魔数嗅探。
 *
 * @author Ateng
 * @since 2026-12-04
 */
public class ExtFileSecurityGuard {

    /**
     * confirm 阶段读取头部魔数的最大区间长度（8KB）
     */
    public static final int HEADER_SNIFF_BYTES = 8192;

    private static final Set<String> PLAIN_TEXT_EXTENSIONS = Set.of("txt", "csv", "md", "json");
    private static final List<String> DISGUISED_SCRIPT_PREFIXES = List.of(
            "<!doctype html",
            "<html",
            "<svg",
            "<script",
            "<?php",
            "<%",
            "<?xml"
    );

    private final SolidExtFileProperties properties;
    private final Set<String> allowedExtensions;
    private final StorageGuard isolatedStorageGuard;

    /**
     * 基于扩展配置构造独立安全守卫。
     *
     * @param properties 扩展强类型配置
     */
    public ExtFileSecurityGuard(SolidExtFileProperties properties) {
        this.properties = properties;
        this.allowedExtensions = properties.resolveNormalizedAllowedExtensions();
        StorageGuardProperties guardProps = new StorageGuardProperties();
        guardProps.setEnabled(true);
        guardProps.setStrictMagicCheck(true);
        guardProps.setAllowedExtensions(this.allowedExtensions);
        guardProps.setDisallowedExtensions(SolidExtFileProperties.FORBIDDEN_DANGEROUS_EXTENSIONS);
        guardProps.setMaxFileSize(properties.getMaxFileSize());
        this.isolatedStorageGuard = new StorageGuard(guardProps);
    }

    /**
     * 校验上传初始化文件名与 MIME 合法性，返回净化文件名、规范小写扩展名与安全 MIME。
     *
     * @param originalFilename 客户端申报原始文件名
     * @param declaredMime     客户端申报 MIME（可为空）
     * @return 校验后的元信息
     */
    public ValidatedInitFile validateInit(String originalFilename, String declaredMime) {
        String safeName = sanitizeFilename(originalFilename);
        String ext = extractAndCheckExtension(safeName);
        String safeMime = sanitizeMime(declaredMime, ext);
        return new ValidatedInitFile(safeName, ext, safeMime);
    }

    /**
     * confirm 阶段对存储对象前 8KB 头部字节执行魔数一致性与脚本伪装拦截。
     *
     * @param safeFilename 净化后的文件名
     * @param headerBytes  对象头部字节（最多 8KB）
     * @param declaredMime 声明 MIME
     */
    public void inspectHeaderBytes(String safeFilename, byte[] headerBytes, String declaredMime) {
        if (headerBytes == null || headerBytes.length == 0) {
            throw new BusinessException(ExtFileResultCode.FILE_TYPE_NOT_ALLOWED, "文件内容为空，无法通过安全检测");
        }
        String ext = extractAndCheckExtension(safeFilename);
        StorageFileType sniffed = StorageGuard.sniff(headerBytes);
        if (sniffed != null && (sniffed.isDangerous() || sniffed == StorageFileType.SVG || sniffed == StorageFileType.XML)) {
            throw new BusinessException(
                    ExtFileResultCode.FILE_TYPE_NOT_ALLOWED,
                    "检测到高危可执行或脚本伪装文件特征，已拒绝入库"
            );
        }
        if (!PLAIN_TEXT_EXTENSIONS.contains(ext) && looksLikeDisguisedMarkupOrScript(headerBytes)) {
            throw new BusinessException(
                    ExtFileResultCode.FILE_TYPE_NOT_ALLOWED,
                    "检测到伪装 HTML/SVG/脚本载荷，已拒绝入库"
            );
        }
        try {
            isolatedStorageGuard.inspect(
                    "check." + ext,
                    new ByteArrayInputStream(headerBytes),
                    declaredMime
            );
        } catch (StorageException ex) {
            throw new BusinessException(ExtFileResultCode.FILE_TYPE_NOT_ALLOWED, ex.getMsg(), ex);
        }
    }

    private String sanitizeFilename(String raw) {
        if (!StringUtils.hasText(raw)) {
            throw new BusinessException(ExtFileResultCode.FILE_TYPE_NOT_ALLOWED, "文件名不能为空");
        }
        String trimmed = raw.trim();
        if (trimmed.contains("..") || trimmed.indexOf('\0') >= 0) {
            throw new BusinessException(ExtFileResultCode.FILE_TYPE_NOT_ALLOWED, "文件名包含非法路径穿越字符");
        }
        int slashIdx = Math.max(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'));
        String baseName = slashIdx >= 0 ? trimmed.substring(slashIdx + 1).trim() : trimmed;
        if (baseName.isEmpty() || baseName.length() > 255) {
            throw new BusinessException(ExtFileResultCode.FILE_TYPE_NOT_ALLOWED, "文件名长度不合法");
        }
        return baseName;
    }

    private String extractAndCheckExtension(String safeFilename) {
        int dotIdx = safeFilename.lastIndexOf('.');
        if (dotIdx <= 0 || dotIdx == safeFilename.length() - 1) {
            throw new BusinessException(ExtFileResultCode.FILE_TYPE_NOT_ALLOWED, "文件必须包含合法扩展名");
        }
        String ext = safeFilename.substring(dotIdx + 1).trim().toLowerCase(Locale.ROOT);
        if (SolidExtFileProperties.FORBIDDEN_DANGEROUS_EXTENSIONS.contains(ext) || !allowedExtensions.contains(ext)) {
            throw new BusinessException(
                    ExtFileResultCode.FILE_TYPE_NOT_ALLOWED,
                    "不支持的文件扩展名: " + ext
            );
        }
        return ext;
    }

    private static String sanitizeMime(String declaredMime, String ext) {
        if (!StringUtils.hasText(declaredMime)) {
            return "application/octet-stream";
        }
        String trimmed = declaredMime.trim();
        if (trimmed.indexOf('\r') >= 0 || trimmed.indexOf('\n') >= 0 || trimmed.length() > 128) {
            throw new BusinessException(ExtFileResultCode.FILE_TYPE_NOT_ALLOWED, "MIME 类型格式不合法");
        }
        if ("svg".equalsIgnoreCase(ext) || trimmed.toLowerCase(Locale.ROOT).contains("svg")) {
            throw new BusinessException(ExtFileResultCode.FILE_TYPE_NOT_ALLOWED, "不允许的 MIME 类型: " + trimmed);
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
     * 校验后的初始化文件元信息。
     *
     * @param originalName 净化后文件名
     * @param fileExt      规范化小写扩展名
     * @param contentType  安全 MIME 类型
     */
    public record ValidatedInitFile(String originalName, String fileExt, String contentType) {
    }
}
