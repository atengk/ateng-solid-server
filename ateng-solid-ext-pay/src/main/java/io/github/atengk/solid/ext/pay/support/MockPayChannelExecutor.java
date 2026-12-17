package io.github.atengk.solid.ext.pay.support;

import io.github.atengk.boot.pay.enums.PayTradeState;
import io.github.atengk.solid.common.spi.pay.PayOrderState;
import io.github.atengk.solid.common.spi.pay.PayTradeScene;
import io.github.atengk.solid.ext.pay.entity.ExtPayOrder;
import io.github.atengk.solid.ext.pay.entity.ExtPayRefund;
import io.github.atengk.solid.ext.pay.model.PayMerchantPublicConfig;
import io.github.atengk.solid.ext.pay.model.PayOrderCredentialSnapshot;
import org.springframework.util.StringUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;

/**
 * 离线 {@code MOCK} 模拟支付通道执行器与 HMAC-SHA256 回调签名/验签组件（零外部网络依赖）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class MockPayChannelExecutor {

    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private final Clock clock;

    public MockPayChannelExecutor() {
        this(Clock.systemDefaultZone());
    }

    public MockPayChannelExecutor(Clock clock) {
        this.clock = clock != null ? clock : Clock.systemDefaultZone();
    }

    /**
     * 生成确定性 {@code MOCK} 收单凭据快照。
     *
     * @param order 预落盘支付订单
     * @param pub   商户公开配置（预留扩展）
     * @return 调起支付凭据快照
     */
    public PayOrderCredentialSnapshot createOrder(ExtPayOrder order, PayMerchantPublicConfig pub) {
        String payOrderNo = order.getPayOrderNo();
        String amountText = order.getTotalAmount().toPlainString();
        String qrCode = "mockpay://cashier/" + payOrderNo + "?amount=" + amountText;
        String payUrl = "https://mock.pay.local/cashier/" + payOrderNo;
        String prepayId = "mock_prepay_" + payOrderNo;

        PayTradeScene scene;
        try {
            scene = PayTradeScene.valueOf(order.getTradeScene().toUpperCase(Locale.ROOT));
        } catch (Exception ex) {
            scene = PayTradeScene.NATIVE;
        }

        PayOrderCredentialSnapshot.PayOrderCredentialSnapshotBuilder builder = PayOrderCredentialSnapshot.builder()
                .qrCode(qrCode)
                .payUrl(payUrl)
                .prepayId(prepayId);

        if (scene == PayTradeScene.PC_PAGE) {
            builder.formHtml("<form action=\"" + payUrl + "\" method=\"get\"></form>");
        } else if (scene == PayTradeScene.APP) {
            builder.orderString("mock_order_string=" + payOrderNo + "&amount=" + amountText)
                    .appParamsJson("{\"prepayId\":\"" + prepayId + "\",\"channel\":\"MOCK\"}");
        } else if (scene == PayTradeScene.JSAPI) {
            builder.jsapiParamsJson("{\"prepayId\":\"" + prepayId + "\",\"channel\":\"MOCK\"}");
        }
        return builder.build();
    }

    /**
     * 模拟渠道主动查单返回状态（严格依据订单当前真实状态回放，避免凭空伪造支付成功）。
     *
     * @param order 本地支付订单
     * @return 模拟渠道交易状态
     */
    public PayTradeState queryOrder(ExtPayOrder order) {
        if (order == null || !StringUtils.hasText(order.getStatus())) {
            return PayTradeState.NOTPAY;
        }
        return switch (order.getStatus()) {
            case "SUCCESS" -> PayTradeState.SUCCESS;
            case "CLOSED", "EXPIRED" -> PayTradeState.CLOSED;
            default -> PayTradeState.NOTPAY;
        };
    }

    /**
     * 模拟关单操作。
     *
     * @param order 待关闭订单
     * @return 模拟始终允许关单返回 {@code true}
     */
    public boolean closeOrder(ExtPayOrder order) {
        return order != null && !PayOrderState.SUCCESS.name().equals(order.getStatus());
    }

    /**
     * 模拟同步原路退款成功结果。
     *
     * @param order  所属支付订单
     * @param refund 预落盘退款单
     * @return 模拟同步退款回执
     */
    public MockRefundReceipt refund(ExtPayOrder order, ExtPayRefund refund) {
        return new MockRefundReceipt(
                true,
                "MOCK_RF_" + refund.getRefundNo(),
                "MOCK模拟原路账户",
                LocalDateTime.now(clock)
        );
    }

    /**
     * 计算 {@code MOCK} 回调签名：{@code hexLower(HMAC-SHA256(mockSecret, timestamp + "\n" + rawBody))}。
     *
     * @param mockSecret 商户模拟签名密钥
     * @param timestamp  时间戳字符串
     * @param rawBody    原始 JSON 请求体
     * @return 小写十六进制 HMAC-SHA256 签名串
     */
    public String signMockNotify(String mockSecret, String timestamp, String rawBody) {
        byte[] digest = computeHmac(mockSecret, timestamp, rawBody);
        return HexFormat.of().formatHex(digest);
    }

    /**
     * 常量时间校验 {@code MOCK} 回调签名（兼容小写/大写 Hex 与 Base64 编码）。
     *
     * @param mockSecret        商户模拟签名密钥
     * @param timestamp         请求头时间戳
     * @param rawBody           原始 JSON 请求体
     * @param providedSignature 请求头传入签名
     * @return 验签通过返回 {@code true}
     */
    public boolean verifyMockNotifySignature(
            String mockSecret,
            String timestamp,
            String rawBody,
            String providedSignature
    ) {
        if (!StringUtils.hasText(mockSecret) || !StringUtils.hasText(timestamp)
                || !StringUtils.hasText(rawBody) || !StringUtils.hasText(providedSignature)) {
            return false;
        }
        byte[] expected = computeHmac(mockSecret, timestamp.trim(), rawBody);
        byte[] expectedHex = HexFormat.of().formatHex(expected).getBytes(StandardCharsets.UTF_8);
        byte[] expectedB64 = Base64.getEncoder().encode(expected);
        byte[] provided = providedSignature.trim().getBytes(StandardCharsets.UTF_8);
        byte[] providedLower = providedSignature.trim().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8);

        return MessageDigest.isEqual(expectedHex, providedLower)
                || MessageDigest.isEqual(expectedB64, provided);
    }

    private byte[] computeHmac(String mockSecret, String timestamp, String rawBody) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(mockSecret.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM));
            String signingContent = timestamp + "\n" + rawBody;
            return mac.doFinal(signingContent.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ex) {
            throw new IllegalStateException("计算 MOCK 回调 HMAC-SHA256 签名失败", ex);
        }
    }

    /**
     * {@code MOCK} 通道同步退款回执。
     *
     * @param success             是否成功
     * @param channelRefundNo     模拟渠道退款流水号
     * @param userReceivedAccount 模拟退款入账账户描述
     * @param refundTime          退款成功时间
     */
    public record MockRefundReceipt(
            boolean success,
            String channelRefundNo,
            String userReceivedAccount,
            LocalDateTime refundTime
    ) {
    }
}
