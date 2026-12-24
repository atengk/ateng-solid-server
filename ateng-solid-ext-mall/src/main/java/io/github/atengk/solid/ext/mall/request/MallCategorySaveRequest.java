package io.github.atengk.solid.ext.mall.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 后台两级商品分类新增/编辑请求参数。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
public class MallCategorySaveRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 父分类 ID（为空或 0 表示一级分类，最多支持两级）
     */
    private Long parentId;

    /**
     * 分类名称
     */
    @NotBlank(message = "分类名称不能为空")
    @Size(max = 64, message = "分类名称长度不能超过 64")
    private String categoryName;

    /**
     * 图标相对对象键或合法 HTTPS 外链
     */
    @Size(max = 512, message = "分类图标引用长度不能超过 512")
    private String iconUrl;

    /**
     * 排序号（升序，默认 0）
     */
    private Integer sort;

    /**
     * 状态（0启用 1停用，默认 0）
     */
    @Min(value = 0, message = "状态值只能为 0 或 1")
    @Max(value = 1, message = "状态值只能为 0 或 1")
    private Integer status;
}
