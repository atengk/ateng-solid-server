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
 * 门户内容分类与帮助文档多级目录树视图对象。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PortalCategoryVO {

    private Long id;
    private String entryType;
    private Long parentId;
    private String code;
    private String name;
    private Map<String, String> nameI18n;
    private Map<String, String> descI18n;
    private Integer sort;
    private Integer status;
    private List<PortalCategoryVO> children;
    private LocalDateTime updateTime;
}
