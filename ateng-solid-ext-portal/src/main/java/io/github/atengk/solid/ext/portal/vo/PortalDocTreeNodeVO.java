package io.github.atengk.solid.ext.portal.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;
import java.util.Map;

/**
 * 门户帮助文档多级目录树节点视图对象（同时承载子目录列表与当前目录下的轻量文档列表）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PortalDocTreeNodeVO {

    private Long categoryId;
    private Long parentId;
    private String code;
    private String name;
    private Map<String, String> nameI18n;
    private Integer sort;
    private Integer status;
    private List<PortalDocTreeNodeVO> children;
    private List<DocItem> docs;

    /**
     * 目录下轻量文档节点。
     */
    @Getter
    @Setter
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class DocItem {

        private Long id;
        private Long categoryId;
        private String slug;
        private String title;
        private String status;
        private Integer sort;
        private List<String> availableLocales;
    }
}
