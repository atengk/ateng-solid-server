package io.github.atengk.solid.ext.portal.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 门户公开 5 类全站聚合检索命中项视图对象（{@code GET /portal/search}）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PortalSearchHitVO {

    private Long id;
    private String entryType;
    private Long categoryId;
    private String categoryName;
    private String slug;
    private String localeCode;
    private String title;
    private String snippet;
    private String coverUrl;
    private LocalDateTime publishTime;
}
