package io.github.atengk.solid.ext.member.storage.support;

import io.github.atengk.boot.storage.model.PresignedDownloadRequest;
import io.github.atengk.boot.storage.model.PresignedUrl;
import io.github.atengk.boot.storage.template.StorageOperations;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;

import java.time.Duration;

/**
 * C 端会员头像访问地址动态签发器：外链直通，相对对象键动态签发 2 小时 inline 预签名直链，存储不可用或异常时优雅降级返回对象键。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Slf4j
@RequiredArgsConstructor
public class MemberAvatarUrlResolver {

    /**
     * 会员头像临时预签名地址有效期（2 小时）
     */
    public static final Duration PRESIGNED_URL_TTL = Duration.ofHours(2);

    private static final String INLINE_DISPOSITION = "inline";
    private static final String HTTP_PREFIX = "http://";
    private static final String HTTPS_PREFIX = "https://";

    private final ObjectProvider<StorageOperations> storageOperationsProvider;

    /**
     * 判断给定地址是否为 {@code http://} 或 {@code https://} 外部直链。
     *
     * @param path 头像地址或对象键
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
     * 解析会员头像为前端可直接渲染的访问地址。
     *
     * @param avatarKey 持久化的相对对象键、外链或空值
     * @return 动态签名 URL、外链或降级对象键
     */
    public String resolve(String avatarKey) {
        if (!StringUtils.hasText(avatarKey)) {
            return null;
        }
        String normalized = avatarKey.trim();
        if (isExternalHttpUrl(normalized)) {
            return normalized;
        }
        StorageOperations storage = storageOperationsProvider != null ? storageOperationsProvider.getIfAvailable() : null;
        if (storage == null) {
            return normalized;
        }
        try {
            PresignedUrl presignedUrl = storage.getPresignedUrl(
                    PresignedDownloadRequest.builder()
                            .path(normalized)
                            .duration(PRESIGNED_URL_TTL)
                            .responseContentDisposition(INLINE_DISPOSITION)
                            .build()
            );
            if (presignedUrl != null && StringUtils.hasText(presignedUrl.getUrl())) {
                return presignedUrl.getUrl();
            }
            return normalized;
        } catch (RuntimeException ex) {
            log.warn("签发会员头像预签名地址失败，降级返回对象键: key={}", normalized, ex);
            return normalized;
        }
    }
}
