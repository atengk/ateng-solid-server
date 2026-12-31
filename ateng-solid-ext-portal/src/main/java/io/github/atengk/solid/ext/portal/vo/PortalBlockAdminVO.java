package io.github.atengk.solid.ext.portal.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 门户首页结构化区块管理端列表与详情视图对象。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PortalBlockAdminVO {

    private Long id;
    private Long siteId;
    private String pageKey;
    private String blockType;
    private String blockCode;
    private String status;
    private Integer enabled;
    private Integer sort;
    private Map<String, Object> config;
    private List<PortalBlockI18nVO> translations;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
