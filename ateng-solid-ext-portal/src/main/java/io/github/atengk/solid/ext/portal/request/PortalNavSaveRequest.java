package io.github.atengk.solid.ext.portal.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

import java.util.Map;

/**
 * 管理端新增或编辑门户页头/页脚两级导航节点请求参数。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
public class PortalNavSaveRequest {

    /**
     * 导航位置（{@code HEADER} / {@code FOOTER}）
     */
    @NotBlank(message = "导航位置不能为空")
    private String position;

    /**
     * 父节点主键（0 或留空为一级节点，最多支持两级）
     */
    private Long parentId;

    /**
     * 多语种导航标题字典（键为 BCP-47 语种码，值为标题文本）
     */
    @NotEmpty(message = "导航多语种标题不能为空")
    private Map<String, String> titleI18n;

    /**
     * 链接类型（{@code INTERNAL} / {@code EXTERNAL} / {@code GROUP}）
     */
    @NotBlank(message = "链接类型不能为空")
    private String linkType;

    /**
     * 站内相对路径或外部安全链接（{@code GROUP} 类型可为空）
     */
    @Size(max = 512, message = "导航链接长度不能超过 512 个字符")
    private String linkUrl;

    /**
     * 是否新窗口打开（默认 {@code false}）
     */
    private Boolean openNewTab;

    /**
     * 排序号（升序，默认 0）
     */
    private Integer sort;

    /**
     * 是否显示（默认 {@code true}）
     */
    private Boolean visible;
}
