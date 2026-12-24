package io.github.atengk.solid.ext.mall.support;

import io.github.atengk.boot.storage.model.PresignedDownloadRequest;
import io.github.atengk.boot.storage.model.PresignedUrl;
import io.github.atengk.boot.storage.properties.StorageProperties;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.ext.mall.properties.SolidExtMallProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;

import java.time.Duration;

/**
 * 商城双层媒体访问地址解析器。
 * <p>
 * 公开运营素材（{@code public/...}）仅在非 {@code local} 存储且配置合法 {@code public-base-url} 时拼接公开直链，
 * 否则自动降级签发 2 小时 {@code inline} 预签名地址；
 * 私有售后凭证（{@code mall-after-sale/...}）恒签发 2 小时 {@code inline} 预签名地址，绝不使用公开直链域名。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Slf4j
@RequiredArgsConstructor
public class MallMediaUrlResolver {

    /**
     * 临时预签名地址有效期（2 小时）
     */
    public static final Duration PRESIGNED_URL_TTL = Duration.ofHours(2);

    /**
     * 公开运营素材路径根前缀
     */
    public static final String PUBLIC_PATH_PREFIX = "public/";

    /**
     * 私有售后凭证路径根前缀
     */
    public static final String EVIDENCE_PATH_PREFIX = "mall-after-sale/";

    private static final String INLINE_DISPOSITION = "inline";
    private static final String LOCAL_STORAGE_TYPE = "local";
    private static final String HTTP_PREFIX = "http://";
    private static final String HTTPS_PREFIX = "https://";

    private final ObjectProvider<StorageOperations> storageOperationsProvider;
    private final ObjectProvider<StorageProperties> storagePropertiesProvider;
    private final SolidExtMallProperties properties;

    /**
     * 判断给定地址是否为 {@code http://} 或 {@code https://} 外部直链。
     *
     * @param path 媒体路径或地址
     * @return 为外链时返回 {@code true}
     */
    public static boolean isExternalHttpUrl(String path) {
        if (!StringUtils.hasText(path)) {
            return false;
        }
        String trimmed = path.trim();
        return trimmed.regionMatches(true, 0, HTTP_PREFIX, 0, HTTP_PREFIX.length())
                || trimmed.regionMatches(true, 0, HTTPS_PREFIX, 0, HTTPS_PREFIX.length());
    }

    /**
     * 判断给定地址是否为 {@code https://} 外链。
     *
     * @param path 媒体路径或地址
     * @return 为 HTTPS 外链返回 {@code true}
     */
    public static boolean isHttpsUrl(String path) {
        if (!StringUtils.hasText(path)) {
            return false;
        }
        String trimmed = path.trim();
        return trimmed.regionMatches(true, 0, HTTPS_PREFIX, 0, HTTPS_PREFIX.length());
    }

    /**
     * 解析公开运营素材可访问地址（直链或 2 小时 {@code inline} 预签名降级）。
     *
     * @param mediaKey 持久化的相对对象键、外链或空值
     * @return 前端可直接渲染的地址，空值返回 {@code null}
     */
    public String resolvePublicUrl(String mediaKey) {
        if (!StringUtils.hasText(mediaKey)) {
            return null;
        }
        String normalized = mediaKey.trim();
        if (isExternalHttpUrl(normalized)) {
            return normalized;
        }
        if (normalized.startsWith(PUBLIC_PATH_PREFIX) && canUsePublicDirectUrl()) {
            String baseUrl = properties.getPublicBaseUrl().trim();
            while (baseUrl.endsWith("/")) {
                baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
            }
            return baseUrl + "/" + stripLeadingSlashes(normalized);
        }
        return presignInline(normalized, "公开素材");
    }

    /**
     * 解析私有售后凭证可访问地址（恒签发 2 小时 {@code inline} 预签名，绝不拼接公开域名）。
     *
     * @param evidenceKey 持久化的相对对象键、HTTPS 外链或空值
     * @return 临时预签名地址、HTTPS 外链或降级对象键
     */
    public String resolvePrivateEvidenceUrl(String evidenceKey) {
        if (!StringUtils.hasText(evidenceKey)) {
            return null;
        }
        String normalized = evidenceKey.trim();
        if (isHttpsUrl(normalized)) {
            return normalized;
        }
        return presignInline(normalized, "售后凭证");
    }

    private boolean canUsePublicDirectUrl() {
        if (properties == null || !StringUtils.hasText(properties.getPublicBaseUrl())) {
            return false;
        }
        StorageProperties storageProperties = storagePropertiesProvider != null
                ? storagePropertiesProvider.getIfAvailable()
                : null;
        String currentDriverType = storageProperties != null ? storageProperties.getType() : null;
        return !LOCAL_STORAGE_TYPE.equalsIgnoreCase(currentDriverType);
    }

    private String presignInline(String objectKey, String sceneLabel) {
        StorageOperations storage = storageOperationsProvider != null
                ? storageOperationsProvider.getIfAvailable()
                : null;
        if (storage == null) {
            return objectKey;
        }
        try {
            PresignedUrl presignedUrl = storage.getPresignedUrl(
                    PresignedDownloadRequest.builder()
                            .path(objectKey)
                            .duration(PRESIGNED_URL_TTL)
                            .responseContentDisposition(INLINE_DISPOSITION)
                            .build()
            );
            if (presignedUrl != null && StringUtils.hasText(presignedUrl.getUrl())) {
                return presignedUrl.getUrl();
            }
            return objectKey;
        } catch (RuntimeException ex) {
            log.warn("签发商城{}预签名地址失败，降级返回对象键: key={}", sceneLabel, objectKey, ex);
            return objectKey;
        }
    }

    private static String stripLeadingSlashes(String value) {
        String result = value;
        while (result.startsWith("/")) {
            result = result.substring(1);
        }
        return result;
    }
}
