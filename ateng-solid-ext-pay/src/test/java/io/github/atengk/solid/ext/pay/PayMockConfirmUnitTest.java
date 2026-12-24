package io.github.atengk.solid.ext.pay;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.spi.pay.NoopPayGatewayService;
import io.github.atengk.solid.common.spi.pay.PayChannelType;
import io.github.atengk.solid.common.spi.pay.PayMockConfirmCommand;
import io.github.atengk.solid.common.spi.pay.PayMockConfirmResult;
import io.github.atengk.solid.common.spi.pay.PayOrderState;
import io.github.atengk.solid.ext.pay.entity.ExtPayMerchant;
import io.github.atengk.solid.ext.pay.entity.ExtPayOrder;
import io.github.atengk.solid.ext.pay.enums.ExtPayResultCode;
import io.github.atengk.solid.ext.pay.mapper.ExtPayMerchantMapper;
import io.github.atengk.solid.ext.pay.mapper.ExtPayOrderMapper;
import io.github.atengk.solid.ext.pay.mapper.ExtPayRefundMapper;
import io.github.atengk.solid.ext.pay.model.PayMerchantSecretConfig;
import io.github.atengk.solid.ext.pay.model.PayNotifyInboundRequest;
import io.github.atengk.solid.ext.pay.properties.SolidExtPayProperties;
import io.github.atengk.solid.ext.pay.service.PayGatewayServiceImpl;
import io.github.atengk.solid.ext.pay.service.PayNotifyService;
import io.github.atengk.solid.ext.pay.service.PayTradeSettlementService;
import io.github.atengk.solid.ext.pay.support.MockPayChannelExecutor;
import io.github.atengk.solid.ext.pay.support.PayLockSupport;
import io.github.atengk.solid.ext.pay.support.PayMerchantCodec;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.PlatformTransactionManager;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link PayGatewayServiceImpl#confirmMockPayment(PayMockConfirmCommand)} 与 {@link NoopPayGatewayService} 契约单元测试。
 *
 * @author Ateng
 * @since 2026-12-25
 */
class PayMockConfirmUnitTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-25T08:00:00Z"), ZoneOffset.UTC);
    private static final String MOCK_SECRET = "mock-unit-secret-0123456789abcdef";

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        if (TableInfoHelper.getTableInfo(ExtPayOrder.class) == null) {
            TableInfoHelper.initTableInfo(assistant, ExtPayOrder.class);
        }
        if (TableInfoHelper.getTableInfo(ExtPayMerchant.class) == null) {
            TableInfoHelper.initTableInfo(assistant, ExtPayMerchant.class);
        }
    }

    @Test
    @DisplayName("NoopPayGatewayService 应默认返回不可用确认结果")
    void shouldReturnUnavailableFromNoopGateway() {
        PayMockConfirmResult result = new NoopPayGatewayService()
                .confirmMockPayment(new PayMockConfirmCommand(0L, "PO_TEST", "test"));
        assertThat(result.available()).isFalse();
        assertThat(result.confirmed()).isFalse();
        assertThat(result.status()).isNull();
    }

    @Test
    @DisplayName("非生产 MOCK 待支付单应经 HMAC 代签穿透真实 PayNotifyService 验签回调")
    void shouldSignAndDelegateToNotifyServiceWhenWaitingMockOrder() {
        ExtPayOrder waiting = buildOrder(PayChannelType.MOCK, PayOrderState.WAITING);
        ExtPayOrder paid = buildOrder(PayChannelType.MOCK, PayOrderState.SUCCESS);
        ExtPayMerchant merchant = buildMerchant();
        PayMerchantSecretConfig secretConfig = new PayMerchantSecretConfig();
        secretConfig.setMockSecret(MOCK_SECRET);

        ExtPayOrderMapper orderMapper = mock(ExtPayOrderMapper.class);
        when(orderMapper.selectOne(any())).thenReturn(waiting, paid);
        ExtPayMerchantMapper merchantMapper = mock(ExtPayMerchantMapper.class);
        when(merchantMapper.selectById(10L)).thenReturn(merchant);
        PayMerchantCodec codec = mock(PayMerchantCodec.class);
        when(codec.decodeSecret("enc")).thenReturn(secretConfig);
        PayNotifyService notifyService = mock(PayNotifyService.class);
        when(notifyService.handleInboundNotify(any())).thenReturn(ResponseEntity.ok("{\"code\":\"SUCCESS\"}"));

        PayGatewayServiceImpl service = buildGateway(orderMapper, merchantMapper, codec, notifyService, "dev", false);
        PayMockConfirmResult result = service.confirmMockPayment(new PayMockConfirmCommand(0L, "PO_1001", "H5模拟"));

        assertThat(result.available()).isTrue();
        assertThat(result.confirmed()).isTrue();
        assertThat(result.status()).isEqualTo(PayOrderState.SUCCESS);

        ArgumentCaptor<PayNotifyInboundRequest> captor = ArgumentCaptor.forClass(PayNotifyInboundRequest.class);
        verify(notifyService).handleInboundNotify(captor.capture());
        PayNotifyInboundRequest inbound = captor.getValue();
        assertThat(inbound.channelSegment()).isEqualTo("mock");
        assertThat(inbound.notifyToken()).isEqualTo("tok_123456789012345678901234");
        assertThat(inbound.whitelistHeaders()).containsKeys("X-Mock-Pay-Timestamp", "X-Mock-Pay-Signature");
        MockPayChannelExecutor executor = new MockPayChannelExecutor(FIXED_CLOCK);
        assertThat(executor.verifyMockNotifySignature(
                MOCK_SECRET,
                inbound.whitelistHeaders().get("X-Mock-Pay-Timestamp"),
                inbound.rawBody(),
                inbound.whitelistHeaders().get("X-Mock-Pay-Signature")
        )).isTrue();
    }

    @Test
    @DisplayName("已支付单幂等返回、已关单返回未确认、非 MOCK 渠道与生产态均应拦截")
    void shouldHandleIdempotentClosedNonMockAndProdGuards() {
        ExtPayOrder paid = buildOrder(PayChannelType.MOCK, PayOrderState.SUCCESS);
        ExtPayOrder closed = buildOrder(PayChannelType.MOCK, PayOrderState.CLOSED);
        ExtPayOrder wechat = buildOrder(PayChannelType.WECHAT_PAY, PayOrderState.WAITING);

        ExtPayOrderMapper orderMapper = mock(ExtPayOrderMapper.class);
        when(orderMapper.selectOne(any())).thenReturn(paid, closed, wechat);
        PayNotifyService notifyService = mock(PayNotifyService.class);
        PayGatewayServiceImpl devService = buildGateway(
                orderMapper, mock(ExtPayMerchantMapper.class), mock(PayMerchantCodec.class), notifyService, "dev", false);

        PayMockConfirmResult alreadyPaid = devService.confirmMockPayment(new PayMockConfirmCommand(0L, "PO_1001", null));
        assertThat(alreadyPaid.available()).isTrue();
        assertThat(alreadyPaid.confirmed()).isFalse();
        assertThat(alreadyPaid.status()).isEqualTo(PayOrderState.SUCCESS);

        PayMockConfirmResult closedResult = devService.confirmMockPayment(new PayMockConfirmCommand(0L, "PO_1001", null));
        assertThat(closedResult.available()).isTrue();
        assertThat(closedResult.confirmed()).isFalse();
        assertThat(closedResult.status()).isEqualTo(PayOrderState.CLOSED);

        assertThatThrownBy(() -> devService.confirmMockPayment(new PayMockConfirmCommand(0L, "PO_1001", null)))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ExtPayResultCode.PAY_ORDER_STATE_NOT_ALLOWED.getCode());
        verify(notifyService, never()).handleInboundNotify(any());

        PayGatewayServiceImpl prodService = buildGateway(
                orderMapper, mock(ExtPayMerchantMapper.class), mock(PayMerchantCodec.class), notifyService, "prod", false);
        assertThatThrownBy(() -> prodService.confirmMockPayment(new PayMockConfirmCommand(0L, "PO_1001", null)))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ExtPayResultCode.PAY_MOCK_FORBIDDEN_IN_PROD.getCode());
    }

    @SuppressWarnings("unchecked")
    private static PayGatewayServiceImpl buildGateway(
            ExtPayOrderMapper orderMapper,
            ExtPayMerchantMapper merchantMapper,
            PayMerchantCodec codec,
            PayNotifyService notifyService,
            String profile,
            boolean allowMockInProd
    ) {
        SolidExtPayProperties props = new SolidExtPayProperties();
        props.setAllowMockInProd(allowMockInProd);
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles(profile);
        ObjectProvider<PayNotifyService> notifyProvider = mock(ObjectProvider.class);
        when(notifyProvider.getIfAvailable()).thenReturn(notifyService);
        return new PayGatewayServiceImpl(
                merchantMapper,
                orderMapper,
                mock(ExtPayRefundMapper.class),
                codec,
                new MockPayChannelExecutor(FIXED_CLOCK),
                mock(PayTradeSettlementService.class),
                mock(PayLockSupport.class),
                props,
                env,
                mock(PlatformTransactionManager.class),
                mock(ObjectProvider.class),
                mock(ObjectProvider.class),
                notifyProvider,
                FIXED_CLOCK
        );
    }

    private static ExtPayOrder buildOrder(PayChannelType channel, PayOrderState state) {
        ExtPayOrder order = new ExtPayOrder();
        order.setId(1L);
        order.setTenantId(0L);
        order.setPayOrderNo("PO_1001");
        order.setMerchantId(10L);
        order.setChannelType(channel.name());
        order.setTotalAmount(new BigDecimal("99.00"));
        order.setStatus(state.name());
        return order;
    }

    private static ExtPayMerchant buildMerchant() {
        ExtPayMerchant merchant = new ExtPayMerchant();
        merchant.setId(10L);
        merchant.setTenantId(0L);
        merchant.setNotifyToken("tok_123456789012345678901234");
        merchant.setSecretConfigJson("enc");
        return merchant;
    }
}
