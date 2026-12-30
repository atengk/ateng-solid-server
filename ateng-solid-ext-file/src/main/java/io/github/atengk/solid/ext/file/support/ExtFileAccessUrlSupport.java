package io.github.atengk.solid.ext.file.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.storage.exception.StorageException;
import io.github.atengk.boot.storage.model.PresignedDownloadRequest;
import io.github.atengk.boot.storage.model.PresignedUrl;
import io.github.atengk.boot.storage.properties.StorageProperties;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.ext.file.entity.ExtFile;
import io.github.atengk.solid.ext.file.enums.ExtFileResultCode;
import io.github.atengk.solid.ext.file.enums.ExtFileUrlType;
import io.github.atengk.solid.ext.file.enums.FileAccessLevelEnum;
import io.github.atengk.solid.ext.file.properties.SolidExtFileProperties;
import io.github.atengk.solid.ext.file.vo.FileAccessUrlVO;
import org.springframework.util.StringUtils;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Locale;

/**
 * 文件访问链接与公开直链降级策略协作者，统一执行 {@code PRIVATE}/{@code PUBLIC} 链接生成、
 * 公开域名降级及 {@code Asia/Shanghai} 过期时间转换。
 *
 * @author Ateng
 * @since 2026-12-04
 */
public final class ExtFileAccessUrlSupport {

    /**
     * 业务时间输出统一锁定东八区
     */
    public static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");

    private static final String DISPOSITION_ATTACHMENT = "attachment";
    private static final String DISPOSITION_INLINE = "inline";
    private static final String LOCAL_STORAGE_TYPE = "local";

    private ExtFileAccessUrlSupport() {
    }

    /**
     * 校验并规范化内容处置方式参数（默认 {@code attachment}，仅允许 {@code attachment} 或 {@code inline}）。
     *
     * @param rawDisposition 原始处置参数
     * @return 规范化后的小写处置方式
     */
    public static String normalizeDisposition(String rawDisposition) {
        if (!StringUtils.hasText(rawDisposition)) {
            return DISPOSITION_ATTACHMENT;
        }
        String normalized = rawDisposition.trim().toLowerCase(Locale.ROOT);
        if (!DISPOSITION_ATTACHMENT.equals(normalized) && !DISPOSITION_INLINE.equals(normalized)) {
            throw new BusinessException(
                    CommonBizResultCode.PARAM_INVALID,
                    "disposition 参数仅支持 attachment 或 inline"
            );
        }
        return normalized;
    }

    /**
     * 解析并签发附件访问链接（执行公开直链降级策略：仅 PUBLIC、非 local 存储且显式配置 public-base-url 时输出直链）。
     *
     * @param entity            附件台账实体
     * @param disposition       规范化处置方式
     * @param properties        扩展配置属性
     * @param storage           对象存储操作门面
     * @param storageProperties 底层存储配置（可为 {@code null}）
     * @return 包含链接地址、类型与过期时间的响应视图
     */
    public static FileAccessUrlVO resolveAccessUrl(
            ExtFile entity,
            String disposition,
            SolidExtFileProperties properties,
            StorageOperations storage,
            StorageProperties storageProperties
    ) {
        if (canUsePublicDirectUrl(entity, properties, storageProperties)) {
            String baseUrl = properties.getPublicBaseUrl().trim();
            if (baseUrl.endsWith("/")) {
                baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
            }
            String objectKey = entity.getObjectKey().trim();
            while (objectKey.startsWith("/")) {
                objectKey = objectKey.substring(1);
            }
            return FileAccessUrlVO.builder()
                    .id(entity.getId())
                    .url(baseUrl + "/" + objectKey)
                    .urlType(ExtFileUrlType.PUBLIC_DIRECT.name())
                    .disposition(disposition)
                    .expireAt(null)
                    .build();
        }

        PresignedDownloadRequest request = PresignedDownloadRequest.builder()
                .path(entity.getObjectKey())
                .duration(properties.getAccessUrlTtl())
                .downloadFilename(entity.getOriginalName())
                .responseContentDisposition(buildContentDisposition(disposition, entity.getOriginalName()))
                .responseContentType(DISPOSITION_INLINE.equals(disposition) ? entity.getContentType() : null)
                .build();

        PresignedUrl presignedUrl;
        try {
            presignedUrl = storage.getPresignedUrl(request);
        } catch (StorageException ex) {
            throw new BusinessException(ExtFileResultCode.FILE_STORAGE_UNAVAILABLE, ex.getMsg(), ex);
        }
        if (presignedUrl == null || !StringUtils.hasText(presignedUrl.getUrl())) {
            throw new BusinessException(ExtFileResultCode.FILE_STORAGE_UNAVAILABLE, "无法生成文件访问预签名链接");
        }

        Instant expiration = presignedUrl.getExpiration();
        LocalDateTime expireAt = expiration != null
                ? LocalDateTime.ofInstant(expiration, SHANGHAI_ZONE)
                : LocalDateTime.now(SHANGHAI_ZONE).plus(properties.getAccessUrlTtl());

        return FileAccessUrlVO.builder()
                .id(entity.getId())
                .url(presignedUrl.getUrl())
                .urlType(ExtFileUrlType.PRESIGNED.name())
                .disposition(disposition)
                .expireAt(expireAt)
                .build();
    }

    /**
     * 为受控公开外链强制签发短效 {@code Content-Disposition: attachment} 预签名下载链接（绝不返回公开直链）。
     *
     * @param entity  附件台账实体
     * @param ttl     预签名有效期（如 3 分钟）
     * @param storage 对象存储操作门面
     * @return 强制附件下载预签名响应视图
     */
    public static FileAccessUrlVO resolveForcedAttachmentPresignedUrl(
            ExtFile entity,
            Duration ttl,
            StorageOperations storage
    ) {
        PresignedDownloadRequest request = PresignedDownloadRequest.builder()
                .path(entity.getObjectKey())
                .duration(ttl)
                .downloadFilename(entity.getOriginalName())
                .responseContentDisposition(buildContentDisposition(DISPOSITION_ATTACHMENT, entity.getOriginalName()))
                .responseContentType(null)
                .build();

        PresignedUrl presignedUrl;
        try {
            presignedUrl = storage.getPresignedUrl(request);
        } catch (StorageException ex) {
            throw new BusinessException(ExtFileResultCode.FILE_STORAGE_UNAVAILABLE, ex.getMsg(), ex);
        }
        if (presignedUrl == null || !StringUtils.hasText(presignedUrl.getUrl())) {
            throw new BusinessException(ExtFileResultCode.FILE_STORAGE_UNAVAILABLE, "无法生成外链下载预签名链接");
        }

        Instant expiration = presignedUrl.getExpiration();
        LocalDateTime expireAt = expiration != null
                ? LocalDateTime.ofInstant(expiration, SHANGHAI_ZONE)
                : LocalDateTime.now(SHANGHAI_ZONE).plus(ttl);

        return FileAccessUrlVO.builder()
                .id(entity.getId())
                .url(presignedUrl.getUrl())
                .urlType(ExtFileUrlType.PRESIGNED.name())
                .disposition(DISPOSITION_ATTACHMENT)
                .expireAt(expireAt)
                .build();
    }

    private static boolean canUsePublicDirectUrl(
            ExtFile entity,
            SolidExtFileProperties properties,
            StorageProperties storageProperties
    ) {
        if (!FileAccessLevelEnum.PUBLIC.getCode().equalsIgnoreCase(entity.getAccessLevel())) {
            return false;
        }
        if (!StringUtils.hasText(properties.getPublicBaseUrl())) {
            return false;
        }
        if (LOCAL_STORAGE_TYPE.equalsIgnoreCase(entity.getStorageType())) {
            return false;
        }
        String currentDriverType = storageProperties != null ? storageProperties.getType() : null;
        return !LOCAL_STORAGE_TYPE.equalsIgnoreCase(currentDriverType);
    }

    private static String buildContentDisposition(String disposition, String originalName) {
        if (DISPOSITION_INLINE.equals(disposition)) {
            return DISPOSITION_INLINE;
        }
        String safeName = StringUtils.hasText(originalName) ? originalName.trim() : "download";
        String asciiFallback = safeName.replaceAll("[^\\x20-\\x7E]", "_").replace('"', '_');
        if (asciiFallback.isEmpty()) {
            asciiFallback = "download";
        }
        String encoded = URLEncoder.encode(safeName, StandardCharsets.UTF_8).replace("+", "%20");
        return "attachment; filename=\"" + asciiFallback + "\"; filename*=UTF-8''" + encoded;
    }
}
