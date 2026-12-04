package io.github.atengk.solid.ext.file.enums;

import io.github.atengk.boot.core.annotation.EnumAlias;
import io.github.atengk.boot.core.enums.IBaseEnum;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 附件访问级别枚举（{@code fileAccessLevel}），决定物理存储前缀与访问链接签发策略。
 *
 * @author Ateng
 * @since 2026-12-04
 */
@Getter
@AllArgsConstructor
@EnumAlias("fileAccessLevel")
public enum FileAccessLevelEnum implements IBaseEnum<String> {

    /**
     * 私有附件（存储于 {@code private/{tenantId}/...}，仅签发短效预签名访问链接）
     */
    PRIVATE("PRIVATE", "私有"),

    /**
     * 公开附件（存储于 {@code public/{tenantId}/...}，未配独立公开域名或本地存储时自动降级预签名链接）
     */
    PUBLIC("PUBLIC", "公开");

    /**
     * 枚举编码
     */
    private final String code;

    /**
     * 展示标签
     */
    private final String label;
}
