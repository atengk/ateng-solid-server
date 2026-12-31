package io.github.atengk.solid.ext.portal.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.Map;

/**
 * 门户内容条目单语种译文管理视图对象。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PortalEntryI18nVO {

    private String localeCode;
    private String title;
    private String summary;
    private String contentMd;
    private Map<String, Object> extraI18n;
    private String seoTitle;
    private String seoDescription;
    private String seoKeywords;
}
