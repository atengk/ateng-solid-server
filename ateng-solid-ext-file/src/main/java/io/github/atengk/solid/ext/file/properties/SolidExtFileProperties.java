package io.github.atengk.solid.ext.file.properties;

import io.github.atengk.solid.ext.file.enums.ExtFileUploadMode;
import lombok.Data;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;
import org.springframework.util.unit.DataSize;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 文件与附件管理中心（{@code ext-file}）强类型配置属性与启动期 Fail-Fast 安全基线校验。
 *
 * @author Ateng
 * @since 2026-12-04
 */
@Data
@ConfigurationProperties(prefix = "ateng.solid.ext.file")
public class SolidExtFileProperties implements InitializingBean {

    /**
     * 高危可执行及存储型 XSS 风险扩展名硬禁止集合（启动期配置与运行时接口双重阻断）
     */
    public static final Set<String> FORBIDDEN_DANGEROUS_EXTENSIONS = Set.of(
            "svg", "html", "htm", "xhtml", "xml",
            "js", "mjs", "cjs", "jsp", "jspx", "php", "phtml", "asp", "aspx",
            "sh", "bash", "zsh", "bat", "cmd", "ps1", "vbs",
            "exe", "msi", "dll", "so", "dylib", "jar", "war", "ear", "class",
            "py", "rb", "pl"
    );

    private static final DataSize MIN_PART_SIZE = DataSize.ofMegabytes(5);
    private static final DataSize MAX_SERVER_PROXY_PART_SIZE = DataSize.ofMegabytes(8);
    private static final DataSize MAX_TEXT_PREVIEW_UPPER_BOUND = DataSize.ofMegabytes(10);
    private static final int MIN_BATCH_DELETE_SIZE = 1;
    private static final int MAX_BATCH_DELETE_SIZE = 100;
    private static final int MAX_SHARE_EXPIRE_DAYS_UPPER_BOUND = 3650;
    private static final int MAX_SHARE_DOWNLOADS_CAP_UPPER_BOUND = 1_000_000;
    private static final Duration MAX_SHARE_DOWNLOAD_URL_TTL = Duration.ofHours(1);
    private static final int MAX_SHARE_VERIFY_FAILURES_UPPER_BOUND = 50;

    /**
     * 是否启用文件与附件管理扩展（默认 false，双层可选）
     */
    private boolean enabled = false;

    /**
     * 上传模式裁决策略（默认 AUTO，可选 SERVER_PROXY）
     */
    private ExtFileUploadMode uploadMode = ExtFileUploadMode.AUTO;

    /**
     * 公开附件直链访问基址（独立配置，绝不隐式复用 storage.s3.domain）
     */
    private String publicBaseUrl = "";

    /**
     * 单文件最大允许字节上限（默认 500MB）
     */
    private DataSize maxFileSize = DataSize.ofMegabytes(500);

    /**
     * S3 单文件预签名直传与分片直传的切换阈值（默认 20MB）
     */
    private DataSize presignedSingleThreshold = DataSize.ofMegabytes(20);

    /**
     * 分片大小（默认 5MB；须 >= 5MB，代理模式下 <= 8MB）
     */
    private DataSize partSize = DataSize.ofMegabytes(5);

    /**
     * 上传会话令牌有效期（默认 2 小时）
     */
    private Duration sessionTtl = Duration.ofHours(2);

    /**
     * S3 预签名上传 URL 有效期（默认 1 小时，不得超过 sessionTtl）
     */
    private Duration presignedUploadTtl = Duration.ofHours(1);

    /**
     * 预签名访问/下载链接有效期（默认 15 分钟）
     */
    private Duration accessUrlTtl = Duration.ofMinutes(15);

    /**
     * 纯文本在线预览允许的最大文件体积（默认 2MB，上限 10MB）
     */
    private DataSize textPreviewMaxSize = DataSize.ofMegabytes(2);

    /**
     * 单次批量删除最大允许文件数（默认 50，范围 1~100）
     */
    private int batchDeleteMaxSize = 50;

    /**
     * 确认阶段同步服务端计算 SHA-256 的文件体积上限（默认 50MB；超过阈值交由异步线程回填）
     */
    private DataSize syncHashVerifyMaxSize = DataSize.ofMegabytes(50);

    /**
     * 受控外链默认有效天数（默认 7 天）
     */
    private int shareDefaultExpireDays = 7;

    /**
     * 受控外链允许设置的最大有效天数上限（默认 30 天）
     */
    private int shareMaxExpireDays = 30;

    /**
     * 是否允许创建永不过期外链（默认 false，严控外泄暴露面）
     */
    private boolean shareAllowPermanent = false;

    /**
     * 单条外链允许设置的最大下载次数上限（默认 10000）
     */
    private int shareMaxDownloadsCap = 10_000;

    /**
     * 公开外链提取通过后签发的强制下载预签名链接有效期（默认 3 分钟）
     */
    private Duration shareDownloadUrlTtl = Duration.ofMinutes(3);

    /**
     * 外链提取码连续校验失败触发临时锁定的阈值（默认 5 次）
     */
    private int shareVerifyMaxFailures = 5;

    /**
     * 外链提取码防爆破临时锁定时长（默认 15 分钟）
     */
    private Duration shareVerifyLockDuration = Duration.ofMinutes(15);

    /**
     * 允许上传的安全文件扩展名白名单（默认 21 项）
     */
    private List<String> allowedExtensions = new ArrayList<>(List.of(
            "jpg", "jpeg", "png", "gif", "webp", "bmp",
            "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
            "txt", "csv", "md", "json",
            "zip", "gz", "tar", "7z"
    ));

    @Override
    public void afterPropertiesSet() {
        validatePublicBaseUrl();
        validateSizesAndDurations();
        validateAndNormalizeExtensions();
    }

    /**
     * 返回服务端代理模式下单分片实际采用的字节上限（强制不超过 8MB）。
     *
     * @return 代理模式分片字节数
     */
    public long resolveEffectiveProxyPartSizeBytes() {
        long configured = partSize != null ? partSize.toBytes() : MIN_PART_SIZE.toBytes();
        return Math.min(configured, MAX_SERVER_PROXY_PART_SIZE.toBytes());
    }

    /**
     * 返回规范化小写（不含前导点）的允许扩展名集合。
     *
     * @return 不可变安全扩展名集合
     */
    public Set<String> resolveNormalizedAllowedExtensions() {
        if (allowedExtensions == null || allowedExtensions.isEmpty()) {
            return Set.of();
        }
        Set<String> normalized = new LinkedHashSet<>(allowedExtensions.size());
        for (String item : allowedExtensions) {
            if (!StringUtils.hasText(item)) {
                continue;
            }
            String clean = stripLeadingDot(item).toLowerCase(Locale.ROOT);
            if (!clean.isEmpty()) {
                normalized.add(clean);
            }
        }
        return Set.copyOf(normalized);
    }

    private void validatePublicBaseUrl() {
        if (!StringUtils.hasText(publicBaseUrl)) {
            return;
        }
        String trimmed = publicBaseUrl.trim();
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("ateng.solid.ext.file.public-base-url 格式不合法: " + trimmed, ex);
        }
        String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.ROOT) : "";
        if ((!"http".equals(scheme) && !"https".equals(scheme))
                || !StringUtils.hasText(uri.getHost())
                || uri.getQuery() != null
                || uri.getFragment() != null) {
            throw new IllegalArgumentException(
                    "ateng.solid.ext.file.public-base-url 必须为合法的 http/https 基础 URL（不得含查询参数或片段）: " + trimmed
            );
        }
        this.publicBaseUrl = trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }

    private void validateSizesAndDurations() {
        if (uploadMode == null) {
            throw new IllegalArgumentException("ateng.solid.ext.file.upload-mode 不能为空");
        }
        if (maxFileSize == null || maxFileSize.toBytes() <= 0) {
            throw new IllegalArgumentException("ateng.solid.ext.file.max-file-size 必须大于 0");
        }
        if (presignedSingleThreshold == null || presignedSingleThreshold.toBytes() <= 0) {
            throw new IllegalArgumentException("ateng.solid.ext.file.presigned-single-threshold 必须大于 0");
        }
        if (partSize == null || partSize.toBytes() < MIN_PART_SIZE.toBytes()) {
            throw new IllegalArgumentException("ateng.solid.ext.file.part-size 不能小于 5MB");
        }
        if (uploadMode == ExtFileUploadMode.SERVER_PROXY
                && partSize.toBytes() > MAX_SERVER_PROXY_PART_SIZE.toBytes()) {
            throw new IllegalArgumentException("SERVER_PROXY 模式下 ateng.solid.ext.file.part-size 不能超过 8MB");
        }
        if (sessionTtl == null || sessionTtl.isZero() || sessionTtl.isNegative()) {
            throw new IllegalArgumentException("ateng.solid.ext.file.session-ttl 必须为正时长");
        }
        if (presignedUploadTtl == null
                || presignedUploadTtl.isZero()
                || presignedUploadTtl.isNegative()
                || presignedUploadTtl.compareTo(sessionTtl) > 0) {
            throw new IllegalArgumentException("ateng.solid.ext.file.presigned-upload-ttl 必须为正时长且不得超过 session-ttl");
        }
        if (accessUrlTtl == null || accessUrlTtl.isZero() || accessUrlTtl.isNegative()) {
            throw new IllegalArgumentException("ateng.solid.ext.file.access-url-ttl 必须为正时长");
        }
        if (textPreviewMaxSize == null
                || textPreviewMaxSize.toBytes() <= 0
                || textPreviewMaxSize.toBytes() > MAX_TEXT_PREVIEW_UPPER_BOUND.toBytes()) {
            throw new IllegalArgumentException("ateng.solid.ext.file.text-preview-max-size 必须位于 (0, 10MB] 范围内");
        }
        if (batchDeleteMaxSize < MIN_BATCH_DELETE_SIZE || batchDeleteMaxSize > MAX_BATCH_DELETE_SIZE) {
            throw new IllegalArgumentException("ateng.solid.ext.file.batch-delete-max-size 必须位于 [1, 100] 范围内");
        }
        if (syncHashVerifyMaxSize == null || syncHashVerifyMaxSize.toBytes() < 0) {
            throw new IllegalArgumentException("ateng.solid.ext.file.sync-hash-verify-max-size 必须为非负体积");
        }
        if (shareDefaultExpireDays < 1 || shareMaxExpireDays < shareDefaultExpireDays
                || shareMaxExpireDays > MAX_SHARE_EXPIRE_DAYS_UPPER_BOUND) {
            throw new IllegalArgumentException(
                    "ateng.solid.ext.file.share-default-expire-days 与 share-max-expire-days 须满足 1 <= default <= max <= 3650"
            );
        }
        if (shareMaxDownloadsCap < 1 || shareMaxDownloadsCap > MAX_SHARE_DOWNLOADS_CAP_UPPER_BOUND) {
            throw new IllegalArgumentException("ateng.solid.ext.file.share-max-downloads-cap 必须位于 [1, 1000000] 范围内");
        }
        if (shareDownloadUrlTtl == null
                || shareDownloadUrlTtl.isZero()
                || shareDownloadUrlTtl.isNegative()
                || shareDownloadUrlTtl.compareTo(MAX_SHARE_DOWNLOAD_URL_TTL) > 0) {
            throw new IllegalArgumentException("ateng.solid.ext.file.share-download-url-ttl 必须位于 (0, 1h] 范围内");
        }
        if (shareVerifyMaxFailures < 1 || shareVerifyMaxFailures > MAX_SHARE_VERIFY_FAILURES_UPPER_BOUND) {
            throw new IllegalArgumentException("ateng.solid.ext.file.share-verify-max-failures 必须位于 [1, 50] 范围内");
        }
        if (shareVerifyLockDuration == null
                || shareVerifyLockDuration.isZero()
                || shareVerifyLockDuration.isNegative()) {
            throw new IllegalArgumentException("ateng.solid.ext.file.share-verify-lock-duration 必须为正时长");
        }
    }

    private void validateAndNormalizeExtensions() {
        if (allowedExtensions == null || allowedExtensions.isEmpty()) {
            throw new IllegalArgumentException("ateng.solid.ext.file.allowed-extensions 不能为空");
        }
        Set<String> deduplicated = new LinkedHashSet<>(allowedExtensions.size());
        for (String raw : allowedExtensions) {
            if (!StringUtils.hasText(raw)) {
                throw new IllegalArgumentException("ateng.solid.ext.file.allowed-extensions 不得包含空白项");
            }
            String normalized = stripLeadingDot(raw).toLowerCase(Locale.ROOT);
            if (normalized.isEmpty() || !normalized.matches("^[a-z0-9]{1,16}$")) {
                throw new IllegalArgumentException("ateng.solid.ext.file.allowed-extensions 包含非法扩展名: " + raw);
            }
            if (FORBIDDEN_DANGEROUS_EXTENSIONS.contains(normalized)) {
                throw new IllegalArgumentException(
                        "ateng.solid.ext.file.allowed-extensions 严禁纳入高危脚本或可执行扩展名: " + normalized
                );
            }
            deduplicated.add(normalized);
        }
        this.allowedExtensions = new ArrayList<>(deduplicated);
    }

    private static String stripLeadingDot(String ext) {
        String trimmed = ext.trim();
        while (trimmed.startsWith(".")) {
            trimmed = trimmed.substring(1);
        }
        return trimmed.trim();
    }
}
