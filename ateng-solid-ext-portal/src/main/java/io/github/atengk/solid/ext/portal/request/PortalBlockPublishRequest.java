package io.github.atengk.solid.ext.portal.request;

import lombok.Getter;
import lombok.Setter;

/**
 * 门户首页结构化区块发布或撤回草稿请求参数。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
public class PortalBlockPublishRequest {

    /**
     * 目标状态（{@code PUBLISHED} 或 {@code DRAFT}，为空默认发布为 {@code PUBLISHED}）
     */
    private String status = "PUBLISHED";
}
