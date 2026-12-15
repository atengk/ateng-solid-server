package io.github.atengk.solid.ext.taskcenter.support;

import io.github.atengk.solid.ext.taskcenter.enums.TaskUploadMode;
import io.github.atengk.solid.ext.taskcenter.properties.SolidExtTaskCenterProperties;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 异步任务中心专属对象存储键生成、三模上传裁决与浏览器禁用请求头过滤工具。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public final class TaskObjectKeySupport {

    /**
     * 导入源文件前缀（与产物前缀及 ext-file 前缀物理隔离）
     */
    public static final String INPUT_PREFIX = "task-center/input/";

    /**
     * 导出及纠错产物前缀
     */
    public static final String ARTIFACT_PREFIX = "task-center/artifact/";

    /**
     * 单文件预签名直传模式标识
     */
    public static final String MODE_PRESIGNED_SINGLE = "PRESIGNED_SINGLE";

    /**
     * 分片预签名直传模式标识
     */
    public static final String MODE_PRESIGNED_MULTIPART = "PRESIGNED_MULTIPART";

    /**
     * 服务端原始二进制流分片代理模式标识
     */
    public static final String MODE_SERVER_PROXY = "SERVER_PROXY";

    private static final DateTimeFormatter COMPACT_DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMdd");

    private TaskObjectKeySupport() {
    }

    /**
     * 生成保留真实后缀的导入源文件对象键：{@code task-center/input/{tenantId}/{yyyyMMdd}/{uploadToken}.{ext}}（严禁 {@code .tmp}）。
     *
     * @param tenantId    工作租户主键
     * @param uploadToken 上传会话令牌
     * @param ext         小写安全扩展名（不含点）
     * @param date        当前日期（东八区）
     * @return 标准对象存储相对键
     */
    public static String generateInputObjectKey(Long tenantId, String uploadToken, String ext, LocalDate date) {
        String dateSegment = date.format(COMPACT_DATE_FORMATTER);
        return String.format("%s%d/%s/%s.%s", INPUT_PREFIX, tenantId, dateSegment, uploadToken, ext);
    }

    /**
     * 生成导出或纠错清单产物对象键：{@code task-center/artifact/{tenantId}/{yyyyMMdd}/{taskId}.{ext}}。
     *
     * @param tenantId 工作租户主键
     * @param taskId   任务主键
     * @param ext      小写安全扩展名（不含点）
     * @param date     当前日期（东八区）
     * @return 标准对象存储相对键
     */
    public static String generateArtifactObjectKey(Long tenantId, Long taskId, String ext, LocalDate date) {
        String dateSegment = date.format(COMPACT_DATE_FORMATTER);
        return String.format("%s%d/%s/%d.%s", ARTIFACT_PREFIX, tenantId, dateSegment, taskId, ext);
    }

    /**
     * 提取文件安全扩展名（用于落盘对象后缀，默认为 {@code xlsx}）。
     *
     * @param filename 文件名
     * @return 规范化小写扩展名
     */
    public static String resolveSafeArtifactExtension(String filename) {
        if (!StringUtils.hasText(filename)) {
            return "xlsx";
        }
        String clean = TaskContextSupport.sanitizeDownloadFilename(filename, "xlsx");
        int dotIdx = clean.lastIndexOf('.');
        if (dotIdx <= 0 || dotIdx == clean.length() - 1) {
            return "xlsx";
        }
        String ext = clean.substring(dotIdx + 1).trim().toLowerCase(Locale.ROOT);
        if (!ext.matches("^[a-z0-9]{1,12}$") || TaskUploadSecurityGuard.FORBIDDEN_DANGEROUS_EXTENSIONS.contains(ext)) {
            return "xlsx";
        }
        return ext;
    }

    /**
     * 裁决本次初始化上传实际生效的三态协议模式。
     *
     * @param properties  扩展配置属性
     * @param storageType 底层存储驱动类型（s3 / local）
     * @param fileSize    文件总字节数
     * @return 三态模式标识
     */
    public static String resolveEffectiveUploadMode(
            SolidExtTaskCenterProperties properties,
            String storageType,
            long fileSize
    ) {
        if (properties.getUploadMode() == TaskUploadMode.SERVER_PROXY
                || "local".equalsIgnoreCase(storageType)) {
            return MODE_SERVER_PROXY;
        }
        if (fileSize < properties.getPresignedSingleThreshold().toBytes()) {
            return MODE_PRESIGNED_SINGLE;
        }
        return MODE_PRESIGNED_MULTIPART;
    }

    /**
     * 剥离浏览器 Fetch 禁止覆盖的标头（{@code Content-Length} / {@code Host} / {@code Connection}）。
     *
     * @param rawHeaders 底座签名返回的请求头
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
}
