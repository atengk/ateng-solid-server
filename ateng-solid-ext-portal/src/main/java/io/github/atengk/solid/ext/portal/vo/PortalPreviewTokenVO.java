package io.github.atengk.solid.ext.portal.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 门户 10 分钟只读草稿预览令牌签发响应视图对象。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PortalPreviewTokenVO {

    /**
     * 高熵只读草稿预览令牌（{@code ptk_} 前缀，有效期内可重复刷新）
     */
    private String previewToken;

    /**
     * 预览目标类型（{@code HOME} / {@code ENTRY}）
     */
    private String targetType;

    /**
     * 预览目标主键（{@code ENTRY} 时非空）
     */
    private Long targetId;

    /**
     * 过期时间
     */
    private LocalDateTime expireAt;

    /**
     * 建议前端预览跳转路径（不含后台登录 Token）
     */
    private String suggestedPath;
}
