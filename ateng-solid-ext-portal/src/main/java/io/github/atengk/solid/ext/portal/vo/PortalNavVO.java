package io.github.atengk.solid.ext.portal.vo;

import lombok.Builder;
import lombok.Getter;

import java.util.List;
import java.util.Map;

/**
 * 门户导航节点树视图（兼容管理端完整多语字典与公开端本地化标题输出）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Builder
public class PortalNavVO {

    private final Long id;
    private final Long parentId;
    private final String position;
    private final String title;
    private final Map<String, String> titleI18n;
    private final String linkType;
    private final String linkUrl;
    private final Boolean openNewTab;
    private final Integer sort;
    private final Boolean visible;
    private final List<PortalNavVO> children;
}
