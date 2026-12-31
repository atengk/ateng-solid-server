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
import io.github.atengk.solid.ext.portal.vo.PortalMediaUploadVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;
import org.springframework.util.unit.DataSize;

import java.io.ByteArrayInputStream;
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

    private final ObjectProvider<StorageOperations> storageOperationsProvider;
    private final PortalMediaUrlResolver mediaUrlResolver;
    private final long imageMaxSizeBytes;
    private final StorageGuard imageGuard;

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
        this.imageGuard = createImageGuard(this.imageMaxSizeBytes);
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

    private static StorageGuard createImageGuard(long maxBytes) {
        StorageGuardProperties props = new StorageGuardProperties();
        props.setEnabled(true);
        props.setStrictMagicCheck(true);
        props.setAllowedExtensions(ALLOWED_IMAGE_EXTENSIONS);
        props.setMaxFileSize(DataSize.ofBytes(maxBytes));
        return new StorageGuard(props);
    }

    private record ValidatedImage(String extension, String mimeType) {
    }
}
