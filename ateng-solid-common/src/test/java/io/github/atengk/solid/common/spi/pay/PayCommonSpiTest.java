package io.github.atengk.solid.common.spi.pay;

import io.github.atengk.boot.core.enums.IBaseEnum;
import io.github.atengk.solid.common.autoconfigure.PayCommonAutoConfiguration;
import io.github.atengk.solid.common.event.DomainEvent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.io.ByteArrayOutputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code ateng-solid-common} 支付网关口 SPI 契约、事件模型与默认 {@code Noop} 降级装配单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class PayCommonSpiTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(PayCommonAutoConfiguration.class));

    @Test
    @DisplayName("5 项正交支付枚举严禁实现 IBaseEnum 以避免污染内核系统枚举接口")
    void shouldNotImplementIBaseEnumForOrthogonalPayEnums() {
        List<Class<? extends Enum<?>>> payEnums = List.of(
                PayChannelType.class,
                PayTradeScene.class,
                PayOrderState.class,
                PayOrderRefundState.class,
                PayRefundState.class
        );
        for (Class<? extends Enum<?>> enumClass : payEnums) {
            assertThat(IBaseEnum.class.isAssignableFrom(enumClass))
                    .as("支付枚举 %s 严禁实现 IBaseEnum", enumClass.getSimpleName())
                    .isFalse();
        }
    }

    @Test
    @DisplayName("全部枚举、指令/结果记录与领域事件均应支持 Java 序列化，事件 Builder 默认填充标识与时间戳")
    void shouldSerializeAllContractsAndPopulateDomainEventDefaults() throws Exception {
        LocalDateTime now = LocalDateTime.of(2026, 12, 17, 9, 0, 0);
        BigDecimal amount = new BigDecimal("19.90");

        PaySucceededEvent succeededEvent = PaySucceededEvent.builder()
                .tenantId(1L)
                .traceId("trace-1")
                .payOrderNo("PO202612170001")
                .bizType("SANDBOX_TEST")
                .bizOrderNo("BIZ001")
                .channel(PayChannelType.MOCK)
                .merchantCode("mock-default")
                .paidAmount(amount)
                .channelTradeNo("CH001")
                .attach("ext")
                .payTime(now)
                .build();
        PayClosedEvent closedEvent = PayClosedEvent.builder()
                .tenantId(1L)
                .payOrderNo("PO202612170002")
                .bizType("SANDBOX_TEST")
                .bizOrderNo("BIZ002")
                .closeStatus(PayOrderState.EXPIRED)
                .closeTime(now)
                .build();
        PayRefundedEvent refundedEvent = PayRefundedEvent.builder()
                .tenantId(1L)
                .refundNo("RF202612170001")
                .payOrderNo("PO202612170001")
                .bizType("SANDBOX_TEST")
                .bizOrderNo("BIZ001")
                .refundAmount(new BigDecimal("5.00"))
                .totalRefundedAmount(new BigDecimal("5.00"))
                .orderRefundStatus(PayOrderRefundState.PARTIAL)
                .refundTime(now)
                .build();

        for (DomainEvent event : List.of(succeededEvent, closedEvent, refundedEvent)) {
            assertThat(event.getEventId()).isNotBlank();
            assertThat(event.getOccurredAt()).isNotNull();
        }

        List<Serializable> payloads = List.of(
                PayChannelType.WECHAT_PAY,
                PayTradeScene.PC_PAGE,
                PayOrderState.SUCCESS,
                PayOrderRefundState.PARTIAL,
                PayRefundState.PENDING,
                new PayUnifiedOrderCommand(1L, PayChannelType.MOCK, PayTradeScene.NATIVE, "m1",
                        "ORDER", "B1", "K1", "测试商品", "描述", amount, "127.0.0.1",
                        null, null, null, null, 30),
                new PayUnifiedOrderResult(true, "PO1", PayChannelType.MOCK, PayTradeScene.NATIVE, "m1",
                        PayOrderState.WAITING, amount, "qr", "url", null, null, null, null, null, now),
                new PayOrderQueryCommand(1L, "PO1", false),
                new PayOrderDetailResult(true, "PO1", "ORDER", "B1", PayChannelType.MOCK, PayTradeScene.NATIVE,
                        "m1", PayOrderState.SUCCESS, PayOrderRefundState.NONE, amount, amount, BigDecimal.ZERO,
                        "CH1", null, now, now, null),
                new PayOrderCloseCommand(1L, "PO1", "timeout"),
                new PayOrderCloseResult(true, true, PayOrderState.EXPIRED),
                new PayRefundCommand(1L, "PO1", "RB1", new BigDecimal("1.00"), "reason"),
                new PayRefundResult(true, "RF1", "PO1", PayRefundState.SUCCESS, new BigDecimal("1.00"),
                        "CHR1", null, now),
                new PayRefundQueryCommand(1L, "RF1", true),
                succeededEvent,
                closedEvent,
                refundedEvent
        );

        for (Serializable payload : payloads) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (ObjectOutputStream oos = new ObjectOutputStream(out)) {
                oos.writeObject(payload);
            }
            assertThat(out.toByteArray()).isNotEmpty();
        }
    }

    @Test
    @DisplayName("未注册自定义实现时默认装配 NoopPayGatewayService，存在实现时自动让位")
    void shouldProvideNoopGatewayByDefaultAndYieldToCustomImplementation() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(PayGatewayService.class);
            PayGatewayService service = context.getBean(PayGatewayService.class);
            assertThat(service).isInstanceOf(NoopPayGatewayService.class);
            assertThat(service.isAvailable()).isFalse();

            assertThat(service.unifiedPay(null).available()).isFalse();
            assertThat(service.queryOrder(null).available()).isFalse();
            PayOrderCloseResult closeResult = service.closeOrder(null);
            assertThat(closeResult.available()).isFalse();
            assertThat(closeResult.closed()).isFalse();
            assertThat(closeResult.status()).isNull();
            assertThat(service.refund(null).available()).isFalse();
            assertThat(service.queryRefund(null).available()).isFalse();
            assertThat(service.listAvailableChannels(1L)).isEmpty();
            assertThat(service.listAvailableChannels(1L, "m1")).isEmpty();
        });

        contextRunner
                .withBean("customPayGatewayService", PayGatewayService.class, () -> new PayGatewayService() {
                    @Override
                    public boolean isAvailable() {
                        return true;
                    }

                    @Override
                    public PayUnifiedOrderResult unifiedPay(PayUnifiedOrderCommand command) {
                        return PayUnifiedOrderResult.unavailable();
                    }

                    @Override
                    public PayOrderDetailResult queryOrder(PayOrderQueryCommand command) {
                        return PayOrderDetailResult.unavailable();
                    }

                    @Override
                    public PayOrderCloseResult closeOrder(PayOrderCloseCommand command) {
                        return PayOrderCloseResult.unavailable();
                    }

                    @Override
                    public PayRefundResult refund(PayRefundCommand command) {
                        return PayRefundResult.unavailable();
                    }

                    @Override
                    public PayRefundResult queryRefund(PayRefundQueryCommand command) {
                        return PayRefundResult.unavailable();
                    }
                })
                .run(context -> {
                    assertThat(context).hasSingleBean(PayGatewayService.class);
                    PayGatewayService service = context.getBean(PayGatewayService.class);
                    assertThat(service).isNotInstanceOf(NoopPayGatewayService.class);
                    assertThat(service.isAvailable()).isTrue();
                    assertThat(service.listAvailableChannels(1L)).isEmpty();
                    assertThat(service.listAvailableChannels(1L, "m1")).isEmpty();
                });
    }
}
