package io.github.atengk.solid.ext.portal.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;

/**
 * 门户公开首页聚合编排视图对象（{@code GET /portal/home}）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PortalHomeVO {

    private Long siteId;
    private String siteCode;
    private String currentLocale;
    private Long siteVersion;
    private boolean previewMode;
    private List<PortalHomeBlockVO> blocks;
}
