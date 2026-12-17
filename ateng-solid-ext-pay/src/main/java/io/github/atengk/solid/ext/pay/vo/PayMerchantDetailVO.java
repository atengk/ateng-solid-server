package io.github.atengk.solid.ext.pay.vo;

import io.github.atengk.solid.ext.pay.model.PayMerchantPublicConfig;
import lombok.Builder;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 支付商户详情视图（公开字段 + 敏感凭据配置状态与掩码摘要 + 只读完整回调 URL）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
public class PayMerchantDetailVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private String merchantName;
    private String merchantCode;
    private String channelType;
    private String appId;
    private String externalMchId;
    private String verifyMode;
    private String notifyUrl;
    private String notifyTokenMasked;
    private PayMerchantPublicConfig publicConfig;
    private PayMerchantSecretStatusVO secretStatus;
    private Boolean isDefault;
    private Boolean enabled;
    private String remark;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
