package io.github.atengk.solid.ext.pay.support;

import io.github.atengk.solid.common.spi.open.OpenWebhookEventDefinition;
import io.github.atengk.solid.common.spi.open.OpenWebhookEventDescriptor;

import java.util.List;

/**
 * 支付中心标准出站 Webhook 事件目录声明器，注册支付成功、订单关闭与退款成功三项事件。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class ExtPayWebhookEventDescriptor implements OpenWebhookEventDescriptor {

    /**
     * 支付订单成功出站事件编码
     */
    public static final String EVENT_PAY_ORDER_SUCCEEDED = "pay.order.succeeded";

    /**
     * 支付订单关闭或超时过期出站事件编码
     */
    public static final String EVENT_PAY_ORDER_CLOSED = "pay.order.closed";

    /**
     * 原路退款成功出站事件编码
     */
    public static final String EVENT_PAY_REFUND_SUCCEEDED = "pay.refund.succeeded";

    private static final String GROUP_NAME = "支付中心";

    @Override
    public List<OpenWebhookEventDefinition> getEventDefinitions() {
        return List.of(
                new OpenWebhookEventDefinition(
                        EVENT_PAY_ORDER_SUCCEEDED,
                        GROUP_NAME,
                        "支付订单成功",
                        "支付订单完成渠道验签入账或主动查单补推进至 SUCCESS 终态后（事务提交后）触发",
                        "{\"payOrderNo\":\"PO261217100000ABCD1234\",\"bizType\":\"ORDER\",\"bizOrderNo\":\"ORD1001\",\"channel\":\"MOCK\",\"merchantCode\":\"mock-main\",\"paidAmount\":1.00,\"channelTradeNo\":\"MOCK_TX_1\",\"payTime\":\"2026-12-17T10:00:05\"}"
                ),
                new OpenWebhookEventDefinition(
                        EVENT_PAY_ORDER_CLOSED,
                        GROUP_NAME,
                        "支付订单关闭",
                        "支付订单被手动关单、渠道通知关单或超时自动扫单关闭置为 CLOSED/EXPIRED 后触发",
                        "{\"payOrderNo\":\"PO261217100000ABCD1234\",\"bizType\":\"ORDER\",\"bizOrderNo\":\"ORD1001\",\"closeStatus\":\"EXPIRED\",\"closeTime\":\"2026-12-17T10:30:00\"}"
                ),
                new OpenWebhookEventDefinition(
                        EVENT_PAY_REFUND_SUCCEEDED,
                        GROUP_NAME,
                        "原路退款成功",
                        "退款单经渠道同步回执、异步回调或主动查退确认为 SUCCESS 并更新主单 refundStatus 后触发",
                        "{\"refundNo\":\"RF261217100500ABCD1234\",\"payOrderNo\":\"PO261217100000ABCD1234\",\"bizType\":\"ORDER\",\"bizOrderNo\":\"ORD1001\",\"refundAmount\":0.50,\"totalRefundedAmount\":0.50,\"orderRefundStatus\":\"PARTIAL\",\"refundTime\":\"2026-12-17T10:05:10\"}"
                )
        );
    }
}
