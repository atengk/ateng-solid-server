package io.github.atengk.solid.ext.portal.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 门户内容详情上下篇精简导航视图对象。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PortalEntryBriefVO {

    private Long id;
    private String entryType;
    private String slug;
    private String title;
}
