package io.github.atengk.solid.ext.portal.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

import java.util.Map;

/**
 * 门户内容分类与多级帮助文档目录树新增/编辑请求参数。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
public class PortalCategorySaveRequest {

    /**
     * 所属域类型（{@code PRODUCT}/{@code CASE}/{@code NEWS}/{@code NOTICE}/{@code DOC}/{@code DOWNLOAD}）
     */
    @NotBlank(message = "分类所属域类型不能为空")
    private String entryType;

    /**
     * 父分类主键（0 为顶层；仅 {@code DOC} 允许非 0 多级嵌套）
     */
    private Long parentId = 0L;

    /**
     * 分类唯一编码（小写字母、数字、下划线或连字符，1~64 位）
     */
    @NotBlank(message = "分类编码不能为空")
    @Size(max = 64, message = "分类编码长度不能超过 64 个字符")
    private String code;

    /**
     * 多语种分类名称字典（如 {@code {"zh-CN":"快速开始","en-US":"Quick Start"}}）
     */
    @NotEmpty(message = "多语种分类名称不能为空")
    private Map<String, String> nameI18n;

    /**
     * 可选多语种分类简介字典
     */
    private Map<String, String> descI18n;

    /**
     * 排序号（升序，默认 0）
     */
    private Integer sort = 0;

    /**
     * 状态（1启用 0停用，默认 1）
     */
    private Integer status = 1;
}
