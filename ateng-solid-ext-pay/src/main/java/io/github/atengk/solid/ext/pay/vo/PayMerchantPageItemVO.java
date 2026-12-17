package io.github.atengk.solid.ext.pay.vo;

import lombok.Builder;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 支付商户列表项视图（仅返回脱敏状态与只读回调地址）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
public class PayMerchantPageItemVO implements Serializable {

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
    private Boolean isDefault;
    private Boolean enabled;
    private PayMerchantSecretStatusVO secretStatus;
    private String remark;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
