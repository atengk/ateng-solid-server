package io.github.atengk.solid.ext.portal.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.Map;

/**
 * 门户首页结构化区块单语种翻译管理视图对象。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PortalBlockI18nVO {

    private String localeCode;
    private String title;
    private String subtitle;
    private Map<String, Object> content;
}
