package io.github.atengk.solid.ext.portal.request;

import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;

/**
 * 门户 10 分钟只读草稿预览令牌（{@code ptk_}）签发请求参数。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
public class PortalPreviewTokenCreateRequest {

    /**
     * 预览目标类型（{@code HOME} 首页整页 或 {@code ENTRY} 单条内容/帮助文档详情）
     */
    @NotBlank(message = "预览目标类型不能为空")
    private String targetType;

    /**
     * 目标主键（当 {@code targetType=ENTRY} 时必填内容条目主键；{@code HOME} 时留空）
     */
    private Long targetId;

    /**
     * 可选预览语种编码（用于生成建议跳转路径，未传默认站点默认语种）
     */
    private String locale;
}
