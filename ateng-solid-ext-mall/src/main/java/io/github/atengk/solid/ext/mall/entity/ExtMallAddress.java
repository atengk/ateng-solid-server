package io.github.atengk.solid.ext.mall.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.annotation.FieldEncrypt;
import io.github.atengk.boot.mybatisplus.entity.BaseLogicEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import io.github.atengk.boot.mybatisplus.handler.DeterministicEncryptTypeHandler;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;

/**
 * 商城会员收货地址实体（映射 {@code ext_mall_address}，收货手机号采用确定性加密存储）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true, exclude = {"receiverPhone"})
@TableName(value = "ext_mall_address", autoResultMap = true)
public class ExtMallAddress extends BaseLogicEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键ID
     */
    private Long tenantId;

    /**
     * 会员主键ID（ext_member_user.id）
     */
    private Long memberId;

    /**
     * 收货人姓名
     */
    private String receiverName;

    /**
     * 收货手机号（DeterministicEncryptTypeHandler 确定性加密）
     */
    @FieldEncrypt(deterministic = true)
    @TableField(typeHandler = DeterministicEncryptTypeHandler.class)
    private String receiverPhone;

    /**
     * 省份名称
     */
    private String provinceName;

    /**
     * 省份行政编码（可选）
     */
    private String provinceCode;

    /**
     * 城市名称
     */
    private String cityName;

    /**
     * 城市行政编码（可选）
     */
    private String cityCode;

    /**
     * 区县名称
     */
    private String districtName;

    /**
     * 区县行政编码（可选）
     */
    private String districtCode;

    /**
     * 详细门牌地址
     */
    private String detailAddress;

    /**
     * 是否默认地址（0否 1是）
     */
    private Integer isDefault;
}
