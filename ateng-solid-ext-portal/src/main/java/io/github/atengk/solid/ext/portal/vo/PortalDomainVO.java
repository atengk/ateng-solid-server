package io.github.atengk.solid.ext.portal.vo;

import lombok.Builder;
import lombok.Getter;

import java.time.LocalDateTime;

/**
 * 门户独立绑定域名视图。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Builder
public class PortalDomainVO {

    private final Long id;
    private final Long siteId;
    private final String domain;
    private final Boolean primary;
    private final Integer status;
    private final String remark;
    private final LocalDateTime createTime;
    private final LocalDateTime updateTime;
}
