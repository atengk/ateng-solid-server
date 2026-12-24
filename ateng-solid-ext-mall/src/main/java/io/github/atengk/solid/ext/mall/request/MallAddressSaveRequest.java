package io.github.atengk.solid.ext.mall.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * C 端会员收货地址新增/编辑请求参数（省市区名称必填，行政编码可选）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
public class MallAddressSaveRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 收货人姓名
     */
    @NotBlank(message = "收货人姓名不能为空")
    @Size(max = 64, message = "收货人姓名长度不能超过 64")
    private String receiverName;

    /**
     * 收货手机号（中国大陆 11 位）
     */
    @NotBlank(message = "收货手机号不能为空")
    @Size(max = 20, message = "收货手机号长度不能超过 20")
    private String receiverPhone;

    /**
     * 省份名称
     */
    @NotBlank(message = "省份名称不能为空")
    @Size(max = 64, message = "省份名称长度不能超过 64")
    private String provinceName;

    /**
     * 省份行政编码（可选）
     */
    @Size(max = 16, message = "省份编码长度不能超过 16")
    private String provinceCode;

    /**
     * 城市名称
     */
    @NotBlank(message = "城市名称不能为空")
    @Size(max = 64, message = "城市名称长度不能超过 64")
    private String cityName;

    /**
     * 城市行政编码（可选）
     */
    @Size(max = 16, message = "城市编码长度不能超过 16")
    private String cityCode;

    /**
     * 区县名称
     */
    @NotBlank(message = "区县名称不能为空")
    @Size(max = 64, message = "区县名称长度不能超过 64")
    private String districtName;

    /**
     * 区县行政编码（可选）
     */
    @Size(max = 16, message = "区县编码长度不能超过 16")
    private String districtCode;

    /**
     * 详细门牌地址
     */
    @NotBlank(message = "详细地址不能为空")
    @Size(max = 255, message = "详细地址长度不能超过 255")
    private String detailAddress;

    /**
     * 是否默认地址（0否 1是，首条地址自动置 1）
     */
    @Min(value = 0, message = "默认标记只能为 0 或 1")
    @Max(value = 1, message = "默认标记只能为 0 或 1")
    private Integer isDefault;
}
