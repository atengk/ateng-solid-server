package io.github.atengk.solid.ext.portal.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;

import java.util.Locale;

/**
 * 门户公开图片存储目录白名单枚举（映射 {@code public/{tenantId}/portal/media/{folder}/}）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@RequiredArgsConstructor
public enum PortalMediaFolderEnum {

    /**
     * 站点品牌图（Logo、深色 Logo、Favicon 等）
     */
    SITE("site"),

    /**
     * 首页结构化区块配图与客户 Logo
     */
    BLOCK("block"),

    /**
     * 产品、案例、新闻、公告与单页插图及封面
     */
    ENTRY("entry"),

    /**
     * 帮助文档插图
     */
    DOC("doc"),

    /**
     * 公开资料封面图
     */
    DOWNLOAD("download");

    private final String code;

    /**
     * 忽略大小写解析目录白名单编码，非法返回 {@code null}。
     *
     * @param raw 原始目录编码
     * @return 对应枚举或 {@code null}
     */
    public static PortalMediaFolderEnum fromCode(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        for (PortalMediaFolderEnum value : values()) {
            if (value.code.equals(normalized)) {
                return value;
            }
        }
        return null;
    }
}
