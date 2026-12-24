package io.github.atengk.solid.ext.mall.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 后台商品 SPU 与 SKU 单事务聚合新增/编辑请求参数。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
public class MallProductSaveRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 商品编码（留空自动生成 SPU + 雪花 ID）
     */
    @Size(max = 64, message = "商品编码长度不能超过 64")
    private String spuCode;

    /**
     * 商品名称
     */
    @NotBlank(message = "商品名称不能为空")
    @Size(max = 160, message = "商品名称长度不能超过 160")
    private String spuName;

    /**
     * 商品副标题或卖点
     */
    @Size(max = 255, message = "商品副标题长度不能超过 255")
    private String subtitle;

    /**
     * 所属分类 ID（一级或二级）
     */
    @NotNull(message = "所属分类不能为空")
    private Long categoryId;

    /**
     * 规格模式（SINGLE / MULTI）
     */
    @NotBlank(message = "规格模式不能为空")
    private String specMode;

    /**
     * 多规格维度定义（单规格留空存为 []）
     */
    @Valid
    private List<MallSpecGroupDTO> specSchema;

    /**
     * 主封面图相对对象键或合法 HTTPS 外链
     */
    @NotBlank(message = "商品封面图不能为空")
    @Size(max = 512, message = "商品封面图引用长度不能超过 512")
    private String coverUrl;

    /**
     * 商品轮播图引用列表（仅存相对对象键或 HTTPS 外链）
     */
    private List<String> sliderImages;

    /**
     * 纯结构化详情图文块（仅允许 TEXT / IMAGE，严禁 HTML）
     */
    @Valid
    private List<MallDetailBlockDTO> detailBlocks;

    /**
     * 是否首页推荐（0否 1是，默认 0）
     */
    @Min(value = 0, message = "推荐标记只能为 0 或 1")
    @Max(value = 1, message = "推荐标记只能为 0 或 1")
    private Integer isRecommended;

    /**
     * 上架状态（DRAFT / ON_SALE / OFF_SALE，新增默认 DRAFT）
     */
    private String saleStatus;

    /**
     * 排序号（升序，默认 0）
     */
    private Integer sort;

    /**
     * 商品规格 SKU 列表（单规格仅允许 1 条）
     */
    @NotEmpty(message = "商品至少需要配置一个 SKU")
    @Valid
    private List<MallSkuSaveItemDTO> skus;
}
