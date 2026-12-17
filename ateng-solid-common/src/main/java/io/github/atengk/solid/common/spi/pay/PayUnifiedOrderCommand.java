package io.github.atengk.solid.common.spi.pay;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 统一下单指令（金额单位为元，小数位不超过 2 位）。
 *
 * @param tenantId       所属租户主键
 * @param channel        支付渠道类型
 * @param tradeScene     交易场景类型
 * @param merchantCode   租户内逻辑商户编码（为空时按同租户同渠道默认启用商户路由）
 * @param bizType        上游业务域标签
 * @param bizOrderNo     上游业务单据号
 * @param idempotencyKey 调用方可选显式幂等键
 * @param subject        商品或订单标题
 * @param description    订单描述
 * @param amount         应付金额（元）
 * @param clientIp       下单客户端 IP
 * @param openid         微信 JSAPI 场景付款人 openid
 * @param buyerId        支付宝 JSAPI 场景付款人 buyerId
 * @param returnUrl      支付完成后前端回跳地址
 * @param attach         透传附加数据
 * @param expireMinutes  订单有效分钟数（为空时采用扩展默认值）
 * @author Ateng
 * @since 2026-12-17
 */
public record PayUnifiedOrderCommand(
        Long tenantId,
        PayChannelType channel,
        PayTradeScene tradeScene,
        String merchantCode,
        String bizType,
        String bizOrderNo,
        String idempotencyKey,
        String subject,
        String description,
        BigDecimal amount,
        String clientIp,
        String openid,
        String buyerId,
        String returnUrl,
        String attach,
        Integer expireMinutes
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
}
