package io.github.atengk.solid.ext.mall.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 后台首页轮播新增/编辑请求参数。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
public class MallBannerSaveRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 轮播标题
     */
    @NotBlank(message = "轮播标题不能为空")
    @Size(max = 120, message = "轮播标题长度不能超过 120")
    private String title;

    /**
     * 图片相对对象键或合法 HTTPS 外链（严禁临时预签名 URL）
     */
    @NotBlank(message = "轮播图片不能为空")
    @Size(max = 512, message = "轮播图片引用长度不能超过 512")
    private String imageUrl;

    /**
     * 站内白名单跳转类型（PRODUCT / CATEGORY / NONE）
     */
    @NotBlank(message = "跳转类型不能为空")
    private String linkType;

    /**
     * 跳转目标 ID（SPU 或分类雪花 ID 字符串）
     */
    @Size(max = 64, message = "跳转目标 ID 长度不能超过 64")
    private String linkTarget;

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
