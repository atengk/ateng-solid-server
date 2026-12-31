package io.github.atengk.solid.ext.portal.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.storage.exception.StorageException;
import io.github.atengk.boot.storage.exception.StorageResultCode;
import io.github.atengk.boot.storage.guard.StorageGuard;
import io.github.atengk.boot.storage.model.StorageObject;
import io.github.atengk.boot.storage.model.StorageUploadRequest;
import io.github.atengk.boot.storage.properties.StorageGuardProperties;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.ext.portal.enums.ExtPortalResultCode;
import io.github.atengk.solid.ext.portal.enums.PortalMediaFolderEnum;
import io.github.atengk.solid.ext.portal.properties.SolidExtPortalProperties;
import io.github.atengk.solid.ext.portal.vo.PortalDownloadUploadVO;
import io.github.atengk.solid.ext.portal.vo.PortalMediaUploadVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;
import org.springframework.util.unit.DataSize;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * 门户公开图片安全上传与持久化引用校验组件（零依赖 {@code ext-file}）。
 * <p>
 * 仅放行经严格二进制魔数校验的栅格图片格式（{@code jpg}/{@code jpeg}/{@code png}/{@code webp}/{@code gif}/{@code ico}），
 * 永久封禁裸 {@code .svg} 上传防止 Stored XSS；图片默认体积上限 {@code 5MB}（对齐全局 Multipart 红线）；
 * 严禁持久化含临时签名参数的预签名链接。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Slf4j
public class PortalMediaStorageHelper {

    private static final Set<String> ALLOWED_IMAGE_EXTENSIONS = Set.of("jpg", "jpeg", "png", "webp", "gif", "ico");
    private static final Set<String> ALLOWED_DOWNLOAD_EXTENSIONS = Set.of("pdf", "docx", "xlsx", "pptx", "zip");
    private static final int STREAM_BUFFER_SIZE = 16 * 1024;

    private final ObjectProvider<StorageOperations> storageOperationsProvider;
    private final PortalMediaUrlResolver mediaUrlResolver;
    private final long imageMaxSizeBytes;
    private final long downloadMaxSizeBytes;
    private final StorageGuard imageGuard;
    private final StorageGuard downloadGuard;

    public PortalMediaStorageHelper(
            ObjectProvider<StorageOperations> storageOperationsProvider,
            PortalMediaUrlResolver mediaUrlResolver,
            SolidExtPortalProperties properties
    ) {
        this.storageOperationsProvider = storageOperationsProvider;
        this.mediaUrlResolver = mediaUrlResolver;
        this.imageMaxSizeBytes = properties != null && properties.getMedia() != null
                && properties.getMedia().getImageMaxSizeBytes() > 0L
                ? properties.getMedia().getImageMaxSizeBytes()
                : SolidExtPortalProperties.DEFAULT_IMAGE_MAX_SIZE_BYTES;
        this.downloadMaxSizeBytes = properties != null && properties.getMedia() != null
                && properties.getMedia().getDownloadMaxSizeBytes() > 0L
                ? properties.getMedia().getDownloadMaxSizeBytes()
                : SolidExtPortalProperties.DEFAULT_DOWNLOAD_MAX_SIZE_BYTES;
        this.imageGuard = createGuard(ALLOWED_IMAGE_EXTENSIONS, this.imageMaxSizeBytes);
        this.downloadGuard = createGuard(ALLOWED_DOWNLOAD_EXTENSIONS, this.downloadMaxSizeBytes);
    }

    /**
     * 上传门户公开图片至 {@code public/{tenantId}/portal/media/{folder}/{uuid}.{ext}}（{@code publicRead = true}）。
     *
     * @param tenantId         当前工作租户主键
     * @param folderCode       目录白名单编码（{@code site}/{@code block}/{@code entry}/{@code doc}/{@code download}）
     * @param content          图片字节内容
     * @param originalFilename 原始文件名
     * @param contentType      声明的 MIME 类型
     * @return 上传结果（相对对象键、预览地址、文件大小与 MIME 类型）
     */
    public PortalMediaUploadVO uploadPublicImage(
            Long tenantId,
            String folderCode,
            byte[] content,
            String originalFilename,
            String contentType
    ) {
        PortalMediaFolderEnum folder = PortalMediaFolderEnum.fromCode(folderCode);
        if (folder == null) {
            throw new BusinessException(
                    ExtPortalResultCode.PORTAL_MEDIA_TYPE_NOT_ALLOWED,
                    "folder 仅支持 site、block、entry、doc、download"
            );
        }
        ValidatedImage validated = validateImageUpload(content, originalFilename, contentType);
        StorageOperations storage = requireStorageOperations();
        String objectPath = String.format(
                "%s%d/portal/media/%s/%s.%s",
                PortalMediaUrlResolver.PUBLIC_PATH_PREFIX,
                tenantId,
                folder.getCode(),
                UUID.randomUUID().toString().replace("-", ""),
                validated.extension()
        );
        StorageUploadRequest uploadRequest = StorageUploadRequest.builder()
                .path(objectPath)
                .inputStream(new ByteArrayInputStream(content))
                .contentType(validated.mimeType())
                .size(content.length)
                .publicRead(true)
                .overwrite(false)
                .build();
        try {
            StorageObject uploaded = storage.upload(uploadRequest);
            String storedKey = uploaded != null && StringUtils.hasText(uploaded.getPath())
                    ? uploaded.getPath().trim()
                    : objectPath;
            return new PortalMediaUploadVO(
                    storedKey,
                    mediaUrlResolver.resolvePublicImageUrl(storedKey),
                    (long) content.length,
                    validated.mimeType()
            );
        } catch (StorageException ex) {
            if (ex.getResultCode() == StorageResultCode.STORAGE_SIZE_EXCEEDED) {
                throw new BusinessException(ExtPortalResultCode.PORTAL_MEDIA_SIZE_EXCEEDED, ex.getMsg());
            }
            if (ex.getResultCode() == StorageResultCode.STORAGE_FILE_NOT_ALLOWED
                    || ex.getResultCode() == StorageResultCode.STORAGE_FILE_TYPE_MISMATCH
                    || ex.getResultCode() == StorageResultCode.INVALID_PATH) {
                throw new BusinessException(ExtPortalResultCode.PORTAL_MEDIA_TYPE_NOT_ALLOWED, ex.getMsg());
            }
            throw ex;
        }
    }

    /**
     * 以原始二进制流方式直传公开资料（上限 50MB，零放大宿主机全局 5MB Multipart 红线）。
     * <p>
     * 1. 先校验文件名扩展白名单（{@code pdf}/{@code docx}/{@code xlsx}/{@code pptx}/{@code zip}）与声明长度；
     * 2. 经有界缓冲区流式落受控临时文件，超出体积上限立即中止抛 {@code 131021}；
     * 3. 经独立 {@link StorageGuard} 严格魔数检测（伪造魔数抛 {@code 131020}）；
     * 4. 流式写入租户公开路径 {@code public/{tenantId}/portal/downloads/{uuid}.{ext}}；
     * 5. {@code finally} 块强制删除临时文件确保零磁盘残留。
     * </p>
     *
     * @param tenantId              当前工作租户主键
     * @param originalFilename      原始下载文件名
     * @param rawStream             原始二进制输入流
     * @param declaredContentLength 声明的 Content-Length（未知可传 {@code -1} 或 {@code null}）
     * @return 上传结果（相对对象键、规范文件名、扩展名、字节大小与预览下载地址）
     */
    public PortalDownloadUploadVO uploadPublicDownloadStream(
            Long tenantId,
            String originalFilename,
            InputStream rawStream,
            Long declaredContentLength
    ) {
        if (rawStream == null) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_MEDIA_TYPE_NOT_ALLOWED, "上传资料数据流不能为空");
        }
        String sanitizedFileName = sanitizeFileName(originalFilename);
        String extension = extractAllowedDownloadExtension(sanitizedFileName);
        if (declaredContentLength != null && declaredContentLength > downloadMaxSizeBytes) {
            throw new BusinessException(
                    ExtPortalResultCode.PORTAL_MEDIA_SIZE_EXCEEDED,
                    "公开资料单文件体积不得超过 " + (downloadMaxSizeBytes / (1024 * 1024)) + "MB"
            );
        }

        StorageOperations storage = requireStorageOperations();
        Path tempFile = null;
        try {
            tempFile = Files.createTempFile("portal-dl-", "." + extension);
            long totalBytes = copyWithHardLimit(rawStream, tempFile, downloadMaxSizeBytes);
            if (totalBytes <= 0L) {
                throw new BusinessException(ExtPortalResultCode.PORTAL_MEDIA_TYPE_NOT_ALLOWED, "上传资料文件内容不能为空");
            }

            // 严格魔数与白名单校验（阻断伪造后缀与不合规二进制）
            String detectedMime;
            try (InputStream inspectStream = new BufferedInputStream(Files.newInputStream(tempFile))) {
                downloadGuard.validateFileSize(totalBytes);
                StorageGuard.GuardResult guardResult = downloadGuard.inspect(
                        sanitizedFileName,
                        inspectStream,
                        fallbackDownloadMime(extension)
                );
                detectedMime = guardResult != null && StringUtils.hasText(guardResult.getDetectedMimeType())
                        ? guardResult.getDetectedMimeType()
                        : fallbackDownloadMime(extension);
            } catch (StorageException ex) {
                if (ex.getResultCode() == StorageResultCode.STORAGE_SIZE_EXCEEDED) {
                    throw new BusinessException(ExtPortalResultCode.PORTAL_MEDIA_SIZE_EXCEEDED, ex.getMsg());
                }
                log.warn("门户公开资料魔数安全校验未通过: filename={}, msg={}", sanitizedFileName, ex.getMsg());
                throw new BusinessException(ExtPortalResultCode.PORTAL_MEDIA_TYPE_NOT_ALLOWED, ex.getMsg());
            }

            String objectPath = String.format(
                    "%s%d/portal/downloads/%s.%s",
                    PortalMediaUrlResolver.PUBLIC_PATH_PREFIX,
                    tenantId,
                    UUID.randomUUID().toString().replace("-", ""),
                    extension
            );
            String storedKey;
            try (InputStream uploadIn = new BufferedInputStream(Files.newInputStream(tempFile))) {
                StorageUploadRequest uploadRequest = StorageUploadRequest.builder()
                        .path(objectPath)
                        .inputStream(uploadIn)
                        .contentType(detectedMime)
                        .size(totalBytes)
                        .publicRead(true)
                        .overwrite(false)
                        .build();
                StorageObject uploaded = storage.upload(uploadRequest);
                storedKey = uploaded != null && StringUtils.hasText(uploaded.getPath())
                        ? uploaded.getPath().trim()
                        : objectPath;
            } catch (StorageException ex) {
                if (ex.getResultCode() == StorageResultCode.STORAGE_SIZE_EXCEEDED) {
                    throw new BusinessException(ExtPortalResultCode.PORTAL_MEDIA_SIZE_EXCEEDED, ex.getMsg());
                }
                throw new BusinessException(ExtPortalResultCode.PORTAL_MEDIA_TYPE_NOT_ALLOWED, ex.getMsg());
            }

            PortalMediaUrlResolver.ResolvedDownloadUrl resolvedUrl = mediaUrlResolver.resolvePublicDownloadUrl(storedKey);
            return new PortalDownloadUploadVO(
                    storedKey,
                    sanitizedFileName,
                    extension,
                    totalBytes,
                    resolvedUrl != null ? resolvedUrl.url() : null
            );
        } catch (IOException ex) {
            log.warn("门户公开资料临时文件流式读写失败: filename={}, msg={}", sanitizedFileName, ex.getMessage());
            throw new BusinessException(ExtPortalResultCode.PORTAL_MEDIA_TYPE_NOT_ALLOWED, "读取上传资料文件流失败");
        } finally {
            if (tempFile != null) {
                try {
                    Files.deleteIfExists(tempFile);
                } catch (IOException ex) {
                    log.warn("清理门户公开资料临时文件失败: path={}", tempFile, ex);
                }
            }
        }
    }

    /**
     * 校验待落盘的公开资料文件引用（仅允许本租户 {@code public/{tenantId}/portal/downloads/} 对象键或无临时签名 HTTPS 外链）。
     *
     * @param tenantId   当前工作租户主键
     * @param value      待持久化资料对象键或外链
     * @param fieldLabel 字段语义名
     * @return 规范化后的持久化对象键或 HTTPS 外链
     */
    public String validatePersistablePublicDownloadKey(Long tenantId, String value, String fieldLabel) {
        if (!StringUtils.hasText(value)) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_URL_POLICY_VIOLATED, fieldLabel + "不能为空");
        }
        String trimmed = value.trim();
        if (trimmed.contains("..") || trimmed.contains("\\")
                || trimmed.chars().anyMatch(ch -> Character.isWhitespace(ch) || Character.isISOControl(ch))) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_URL_POLICY_VIOLATED, fieldLabel + "包含非法路径或空白字符");
        }
        if (PortalMediaUrlResolver.isExternalHttpUrl(trimmed)) {
            PortalUrlAndDomainValidator.validatePersistableHttpsMediaUrl(trimmed, fieldLabel);
            return trimmed;
        }
        String requiredPrefix = PortalMediaUrlResolver.PUBLIC_PATH_PREFIX + tenantId + "/portal/downloads/";
        if (trimmed.startsWith("/") || trimmed.contains("?") || trimmed.contains("#")
                || !trimmed.startsWith(requiredPrefix)
                || trimmed.length() <= requiredPrefix.length()) {
            throw new BusinessException(
                    ExtPortalResultCode.PORTAL_URL_POLICY_VIOLATED,
                    fieldLabel + "必须为本租户公开资料对象键或合法无签名 HTTPS 外链"
            );
        }
        return trimmed;
    }

    /**
     * 判断给定文件键是否归属指定租户的自管公开资料对象存储路径（用于替换/软删后安全回收物理对象）。
     *
     * @param tenantId 租户主键
     * @param fileKey  文件键
     * @return 归属本租户托管对象返回 {@code true}
     */
    public boolean isManagedTenantDownloadKey(Long tenantId, String fileKey) {
        if (tenantId == null || !StringUtils.hasText(fileKey)) {
            return false;
        }
        String requiredPrefix = PortalMediaUrlResolver.PUBLIC_PATH_PREFIX + tenantId + "/portal/downloads/";
        return fileKey.trim().startsWith(requiredPrefix);
    }

    /**
     * 校验公开资料文件扩展名是否在白名单内，返回规范小写扩展名。
     *
     * @param rawExt 原始扩展名
     * @return 规范小写扩展名
     */
    public static String validateDownloadExtension(String rawExt) {
        if (!StringUtils.hasText(rawExt)) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_MEDIA_TYPE_NOT_ALLOWED, "资料文件扩展名不能为空");
        }
        String lower = rawExt.trim().toLowerCase(Locale.ROOT);
        if (lower.startsWith(".")) {
            lower = lower.substring(1);
        }
        if (!ALLOWED_DOWNLOAD_EXTENSIONS.contains(lower)) {
            throw new BusinessException(
                    ExtPortalResultCode.PORTAL_MEDIA_TYPE_NOT_ALLOWED,
                    "公开资料仅支持 pdf、docx、xlsx、pptx、zip 格式"
            );
        }
        return lower;
    }

    /**
     * 校验待落盘的公开图片引用（仅允许本租户 {@code public/{tenantId}/portal/media/} 对象键或无临时签名 HTTPS 外链）。
     *
     * @param tenantId   当前工作租户主键
     * @param value      待持久化图片键或外链
     * @param required   是否必填
     * @param fieldLabel 字段语义名
     * @return 规范化后的持久化对象键或 HTTPS 外链（可为 {@code null}）
     */
    public String validatePersistablePublicImageKey(
            Long tenantId,
            String value,
            boolean required,
            String fieldLabel
    ) {
        if (!StringUtils.hasText(value)) {
            if (required) {
                throw new BusinessException(ExtPortalResultCode.PORTAL_URL_POLICY_VIOLATED, fieldLabel + "不能为空");
            }
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.contains("..") || trimmed.contains("\\")
                || trimmed.chars().anyMatch(ch -> Character.isWhitespace(ch) || Character.isISOControl(ch))) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_URL_POLICY_VIOLATED, fieldLabel + "包含非法路径或空白字符");
        }
        if (PortalMediaUrlResolver.isExternalHttpUrl(trimmed)) {
            PortalUrlAndDomainValidator.validatePersistableHttpsMediaUrl(trimmed, fieldLabel);
            return trimmed;
        }
        String requiredPrefix = PortalMediaUrlResolver.PUBLIC_PATH_PREFIX + tenantId + "/portal/media/";
        if (trimmed.startsWith("/") || trimmed.contains("?") || trimmed.contains("#")
                || !trimmed.startsWith(requiredPrefix)
                || trimmed.length() <= requiredPrefix.length()) {
            throw new BusinessException(
                    ExtPortalResultCode.PORTAL_URL_POLICY_VIOLATED,
                    fieldLabel + "必须为本租户公开图片对象键或合法无签名 HTTPS 外链"
            );
        }
        return trimmed;
    }

    /**
     * 解析公开图片实时访问地址（委派 {@link PortalMediaUrlResolver}）。
     *
     * @param mediaKey 对象键或 HTTPS 外链
     * @return 可渲染 URL 或 {@code null}
     */
    public String resolvePublicImageUrl(String mediaKey) {
        return mediaUrlResolver.resolvePublicImageUrl(mediaKey);
    }

    /**
     * 静默删除对象存储中的冗余对象（替换或删除资料后异步清理使用）。
     *
     * @param objectPath 待删除相对对象键
     */
    public void deleteQuietly(String objectPath) {
        StorageOperations storage = storageOperationsProvider != null
                ? storageOperationsProvider.getIfAvailable()
                : null;
        if (storage == null || !StringUtils.hasText(objectPath)) {
            return;
        }
        try {
            storage.delete(objectPath.trim());
        } catch (RuntimeException ex) {
            log.warn("门户媒体静默删除失败（已忽略保留主流程）: objectPath={}", objectPath, ex);
        }
    }

    private ValidatedImage validateImageUpload(byte[] content, String originalFilename, String contentType) {
        if (content == null || content.length == 0) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_MEDIA_TYPE_NOT_ALLOWED, "上传图片内容不能为空");
        }
        if (content.length > imageMaxSizeBytes) {
            throw new BusinessException(
                    ExtPortalResultCode.PORTAL_MEDIA_SIZE_EXCEEDED,
                    "公开图片单张体积不得超过 " + (imageMaxSizeBytes / (1024 * 1024)) + "MB"
            );
        }
        String extension = extractAllowedImageExtension(originalFilename);
        if (StringUtils.hasText(contentType) && contentType.toLowerCase(Locale.ROOT).contains("svg")) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_MEDIA_TYPE_NOT_ALLOWED, "禁止上传裸 SVG 文件");
        }
        try {
            imageGuard.validateFileSize(content.length);
            StorageGuard.GuardResult result = imageGuard.inspect(
                    "portal-media." + extension,
                    new ByteArrayInputStream(content),
                    contentType
            );
            String detectedMime = result != null && StringUtils.hasText(result.getDetectedMimeType())
                    ? result.getDetectedMimeType()
                    : fallbackMime(extension, contentType);
            if (detectedMime.toLowerCase(Locale.ROOT).contains("svg")) {
                throw new BusinessException(ExtPortalResultCode.PORTAL_MEDIA_TYPE_NOT_ALLOWED, "禁止上传裸 SVG 文件");
            }
            return new ValidatedImage(extension, detectedMime);
        } catch (StorageException ex) {
            if (ex.getResultCode() == StorageResultCode.STORAGE_SIZE_EXCEEDED) {
                throw new BusinessException(ExtPortalResultCode.PORTAL_MEDIA_SIZE_EXCEEDED, ex.getMsg());
            }
            log.warn("门户公开图片安全校验未通过: filename={}, msg={}", originalFilename, ex.getMsg());
            throw new BusinessException(ExtPortalResultCode.PORTAL_MEDIA_TYPE_NOT_ALLOWED, ex.getMsg());
        }
    }

    private StorageOperations requireStorageOperations() {
        StorageOperations storage = storageOperationsProvider != null
                ? storageOperationsProvider.getIfAvailable()
                : null;
        if (storage == null) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_MEDIA_TYPE_NOT_ALLOWED, "对象存储服务未启用，无法上传图片");
        }
        return storage;
    }

    private static String extractAllowedImageExtension(String originalFilename) {
        if (!StringUtils.hasText(originalFilename)) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_MEDIA_TYPE_NOT_ALLOWED, "图片文件名不能为空");
        }
        String cleanName = originalFilename.trim();
        int slashIdx = Math.max(cleanName.lastIndexOf('/'), cleanName.lastIndexOf('\\'));
        if (slashIdx >= 0) {
            cleanName = cleanName.substring(slashIdx + 1);
        }
        int dotIdx = cleanName.lastIndexOf('.');
        if (dotIdx <= 0 || dotIdx == cleanName.length() - 1) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_MEDIA_TYPE_NOT_ALLOWED, "图片文件必须包含合法扩展名");
        }
        String ext = cleanName.substring(dotIdx + 1).toLowerCase(Locale.ROOT);
        if ("svg".equals(ext)) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_MEDIA_TYPE_NOT_ALLOWED, "禁止上传裸 SVG 文件");
        }
        if (!ALLOWED_IMAGE_EXTENSIONS.contains(ext)) {
            throw new BusinessException(
                    ExtPortalResultCode.PORTAL_MEDIA_TYPE_NOT_ALLOWED,
                    "公开图片仅支持 jpg、jpeg、png、webp、gif、ico 格式"
            );
        }
        return ext;
    }

    private static String fallbackMime(String extension, String declaredContentType) {
        if (StringUtils.hasText(declaredContentType)) {
            return declaredContentType.trim();
        }
        return switch (extension) {
            case "jpg", "jpeg" -> "image/jpeg";
            case "ico" -> "image/x-icon";
            default -> "image/" + extension;
        };
    }

    private static long copyWithHardLimit(InputStream in, Path targetFile, long maxBytes) throws IOException {
        long total = 0L;
        byte[] buffer = new byte[STREAM_BUFFER_SIZE];
        try (OutputStream out = Files.newOutputStream(targetFile)) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > maxBytes) {
                    throw new BusinessException(
                            ExtPortalResultCode.PORTAL_MEDIA_SIZE_EXCEEDED,
                            "公开资料单文件体积不得超过 " + (maxBytes / (1024 * 1024)) + "MB"
                    );
                }
                out.write(buffer, 0, read);
            }
        }
        return total;
    }

    private static String sanitizeFileName(String originalFilename) {
        if (!StringUtils.hasText(originalFilename)) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_MEDIA_TYPE_NOT_ALLOWED, "上传文件名不能为空");
        }
        String cleanName = originalFilename.trim();
        int slashIdx = Math.max(cleanName.lastIndexOf('/'), cleanName.lastIndexOf('\\'));
        if (slashIdx >= 0) {
            cleanName = cleanName.substring(slashIdx + 1);
        }
        cleanName = cleanName.replaceAll("[\\r\\n\\t]", "").trim();
        if (cleanName.isEmpty() || cleanName.length() > 255 || cleanName.contains("..")) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_MEDIA_TYPE_NOT_ALLOWED, "上传文件名格式不合法");
        }
        return cleanName;
    }

    private static String extractAllowedDownloadExtension(String cleanName) {
        int dotIdx = cleanName.lastIndexOf('.');
        if (dotIdx <= 0 || dotIdx == cleanName.length() - 1) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_MEDIA_TYPE_NOT_ALLOWED, "公开资料必须包含合法扩展名");
        }
        return validateDownloadExtension(cleanName.substring(dotIdx + 1));
    }

    private static String fallbackDownloadMime(String extension) {
        return switch (extension) {
            case "pdf" -> "application/pdf";
            case "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            case "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            case "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation";
            case "zip" -> "application/zip";
            default -> "application/octet-stream";
        };
    }

    private static StorageGuard createGuard(Set<String> allowedExtensions, long maxBytes) {
        StorageGuardProperties props = new StorageGuardProperties();
        props.setEnabled(true);
        props.setStrictMagicCheck(true);
        props.setAllowedExtensions(allowedExtensions);
        props.setMaxFileSize(DataSize.ofBytes(maxBytes));
        return new StorageGuard(props);
    }

    private record ValidatedImage(String extension, String mimeType) {
    }
}
