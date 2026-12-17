package io.github.atengk.solid.ext.pay.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.annotation.FieldEncrypt;
import io.github.atengk.boot.mybatisplus.entity.BaseFullEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import io.github.atengk.boot.mybatisplus.handler.StrictEncryptTypeHandler;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;

/**
 * 支付中心多租户商户与渠道配置实体（映射 {@code ext_pay_merchant}，敏感凭据列启用严格解密报错加密）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true, exclude = {"secretConfigJson"})
@TableName(value = "ext_pay_merchant", autoResultMap = true)
public class ExtPayMerchant extends BaseFullEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键（严禁跨租户共享）
     */
    private Long tenantId;

    /**
     * 商户显示名称
     */
    private String merchantName;

    /**
     * 租户内唯一编码（创建后不可变，组成逻辑商户键 extpay:t{tenantId}:{merchantCode}）
     */
    private String merchantCode;

    /**
     * 支付渠道类型（WECHAT_PAY / ALIPAY / MOCK，创建后不可变）
     */
    private String channelType;

    /**
     * 公开应用 AppId 冗余（便于列表检索）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String appId;

    /**
     * 微信直连 mchId 等外部商户号冗余
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String externalMchId;

    /**
     * 全局唯一 24 位 URL-safe 高熵回调防伪令牌
     */
    private String notifyToken;

    /**
     * 非敏感公开配置 JSON（验签模式、网关地址、公钥 ID、证书模式等）
     */
    private String publicConfigJson;

    /**
     * 严格加密敏感凭据 JSON（私钥、APIv3Key、证书 PEM、mockSecret 等）
     */
    @FieldEncrypt(failOnDecryptError = true)
    @TableField(typeHandler = StrictEncryptTypeHandler.class)
    private String secretConfigJson;

    /**
     * 是否租户内同渠道默认商户（0 否，1 是；同租户同渠道互斥唯一）
     */
    private Integer isDefault;

    /**
     * 状态（0 启用，1 停用；停用仅禁新单，放行在途回调与退款）
     */
    private Integer status;

    /**
     * 备注说明
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String remark;
}
