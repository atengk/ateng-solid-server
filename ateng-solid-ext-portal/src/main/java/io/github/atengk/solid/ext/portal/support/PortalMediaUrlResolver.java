package io.github.atengk.solid.ext.portal.support;

import io.github.atengk.boot.storage.model.PresignedDownloadRequest;
import io.github.atengk.boot.storage.model.PresignedUrl;
import io.github.atengk.boot.storage.properties.StorageProperties;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.ext.portal.properties.SolidExtPortalProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;

import java.time.Duration;

/**
 * 门户公开媒体与公开资料下载访问地址解析器（零依赖 {@code ext-file}）。
 * <p>
 * 仅在非 {@code local} 存储且配置合法 {@code public-base-url} 时拼装稳定公开直链，
 * 否则自动降级签发临时预签名地址（图片默认 2 小时 {@code inline}，资料默认 30 分钟 {@code attachment}）。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Slf4j
@RequiredArgsConstructor
public class PortalMediaUrlResolver {

    /**
     * 公开媒体与资料存储根前缀
     */
    public static final String PUBLIC_PATH_PREFIX = "public/";

    private static final String INLINE_DISPOSITION = "inline";
    private static final String ATTACHMENT_DISPOSITION = "attachment";
    private static final String LOCAL_STORAGE_TYPE = "local";
    private static final String HTTP_PREFIX = "http://";
    private static final String HTTPS_PREFIX = "https://";

    private final ObjectProvider<StorageOperations> storageOperationsProvider;
    private final ObjectProvider<StorageProperties> storagePropertiesProvider;
    private final SolidExtPortalProperties properties;

    /**
     * 判断给定值是否为外部 HTTP/HTTPS 链接。
     *
     * @param value 对象键或链接
     * @return 为外链返回 {@code true}
     */
    public static boolean isExternalHttpUrl(String value) {
        if (!StringUtils.hasText(value)) {
            return false;
        }
        String trimmed = value.trim();
        return trimmed.regionMatches(true, 0, HTTP_PREFIX, 0, HTTP_PREFIX.length())
                || trimmed.regionMatches(true, 0, HTTPS_PREFIX, 0, HTTPS_PREFIX.length());
    }

    /**
     * 解析公开图片可渲染访问地址（优先公开基址直链，否则降级 2 小时 {@code inline} 预签名）。
     *
     * @param mediaKey 持久化的对象键、HTTPS 外链或空值
     * @return 可直接用于前端展示的 URL，空值返回 {@code null}
     */
    public String resolvePublicImageUrl(String mediaKey) {
        if (!StringUtils.hasText(mediaKey)) {
            return null;
        }
        String normalized = mediaKey.trim();
        if (isExternalHttpUrl(normalized)) {
            return normalized;
        }
        if (normalized.startsWith(PUBLIC_PATH_PREFIX) && canUsePublicDirectUrl()) {
            return joinPublicUrl(normalized);
        }
        Duration ttl = properties != null && properties.getMedia() != null
                && properties.getMedia().getImagePresignTtl() != null
                ? properties.getMedia().getImagePresignTtl()
                : Duration.ofHours(2);
        return presign(normalized, ttl, INLINE_DISPOSITION, "公开图片");
    }

    /**
     * 解析公开资料下载地址（优先公开基址直链，否则降级 30 分钟 {@code attachment} 预签名）。
     *
     * @param fileKey 持久化的资料对象键或 HTTPS 外链
     * @return 解析结果（包含地址、是否预签名及过期秒数）
     */
    public ResolvedDownloadUrl resolvePublicDownloadUrl(String fileKey) {
        if (!StringUtils.hasText(fileKey)) {
            return new ResolvedDownloadUrl(null, false, 0L);
        }
        String normalized = fileKey.trim();
        if (isExternalHttpUrl(normalized)) {
            return new ResolvedDownloadUrl(normalized, false, 0L);
        }
        if (normalized.startsWith(PUBLIC_PATH_PREFIX) && canUsePublicDirectUrl()) {
            return new ResolvedDownloadUrl(joinPublicUrl(normalized), false, 0L);
        }
        Duration ttl = properties != null && properties.getMedia() != null
                && properties.getMedia().getDownloadPresignTtl() != null
                ? properties.getMedia().getDownloadPresignTtl()
                : Duration.ofMinutes(30);
        String url = presign(normalized, ttl, ATTACHMENT_DISPOSITION, "公开资料");
        return new ResolvedDownloadUrl(url, true, ttl.toSeconds());
    }

    private boolean canUsePublicDirectUrl() {
        if (properties == null || !StringUtils.hasText(properties.getPublicBaseUrl())) {
            return false;
        }
        StorageProperties storageProperties = storagePropertiesProvider != null
                ? storagePropertiesProvider.getIfAvailable()
                : null;
        String driverType = storageProperties != null ? storageProperties.getType() : null;
        return !LOCAL_STORAGE_TYPE.equalsIgnoreCase(driverType);
    }

    private String joinPublicUrl(String objectKey) {
        String baseUrl = properties.getPublicBaseUrl().trim();
        while (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }
        String path = objectKey;
        while (path.startsWith("/")) {
            path = path.substring(1);
        }
        return baseUrl + "/" + path;
    }

    private String presign(String objectKey, Duration ttl, String disposition, String sceneLabel) {
        StorageOperations storage = storageOperationsProvider != null
                ? storageOperationsProvider.getIfAvailable()
                : null;
        if (storage == null) {
            return objectKey;
        }
        try {
            PresignedUrl presigned = storage.getPresignedUrl(
                    PresignedDownloadRequest.builder()
                            .path(objectKey)
                            .duration(ttl)
                            .responseContentDisposition(disposition)
                            .build()
            );
            if (presigned != null && StringUtils.hasText(presigned.getUrl())) {
                return presigned.getUrl();
            }
            return objectKey;
        } catch (RuntimeException ex) {
            log.warn("签发门户{}预签名地址失败，降级返回对象键: key={}", sceneLabel, objectKey, ex);
            return objectKey;
        }
    }

    /**
     * 公开资料下载地址解析结果。
     *
     * @param url              最终下载地址
     * @param presigned        是否为临时预签名地址
     * @param expiresInSeconds 预签名有效期秒数（直链为 0）
     */
    public record ResolvedDownloadUrl(String url, boolean presigned, long expiresInSeconds) {
    }
}
