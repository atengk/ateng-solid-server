package io.github.atengk.solid.ext.portal.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;
import java.util.Map;

/**
 * 门户公开首页单条结构化区块视图对象（橱窗类区块内嵌服务端装配的精选摘要卡片）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PortalHomeBlockVO {

    private Long id;
    private String blockType;
    private String blockCode;
    private String status;
    private Integer sort;
    private String localeCode;
    private String title;
    private String subtitle;
    private Map<String, Object> config;
    private Map<String, Object> content;
    private List<PortalEntryCardVO> embeddedItems;
}
