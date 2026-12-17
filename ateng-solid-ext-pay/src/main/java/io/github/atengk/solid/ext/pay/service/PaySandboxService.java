package io.github.atengk.solid.ext.pay.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.pay.PayChannelType;
import io.github.atengk.solid.common.spi.pay.PayTradeScene;
import io.github.atengk.solid.common.spi.pay.PayUnifiedOrderCommand;
import io.github.atengk.solid.common.spi.pay.PayUnifiedOrderResult;
import io.github.atengk.solid.ext.pay.entity.ExtPayMerchant;
import io.github.atengk.solid.ext.pay.entity.ExtPayOrder;
import io.github.atengk.solid.ext.pay.entity.ExtPayRefund;
import io.github.atengk.solid.ext.pay.enums.ExtPayResultCode;
import io.github.atengk.solid.ext.pay.mapper.ExtPayMerchantMapper;
import io.github.atengk.solid.ext.pay.mapper.ExtPayOrderMapper;
import io.github.atengk.solid.ext.pay.model.MockNotifyPayload;
import io.github.atengk.solid.ext.pay.model.PayMerchantSecretConfig;
import io.github.atengk.solid.ext.pay.model.PayNotifyInboundRequest;
import io.github.atengk.solid.ext.pay.properties.SolidExtPayProperties;
import io.github.atengk.solid.ext.pay.request.PaySandboxMockNotifyRequest;
import io.github.atengk.solid.ext.pay.request.PaySandboxOrderCreateRequest;
import io.github.atengk.solid.ext.pay.support.MockPayChannelExecutor;
import io.github.atengk.solid.ext.pay.support.PayLogicalKeySupport;
import io.github.atengk.solid.ext.pay.support.PayMerchantCodec;
import io.github.atengk.solid.ext.pay.support.PayNoGenerator;
import io.github.atengk.solid.ext.pay.vo.PaySandboxMockNotifyVO;
import io.github.atengk.solid.ext.pay.vo.PaySandboxOrderVO;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 管理台沙箱收银测试与 {@code MOCK} 通道后端代签完整回调演练服务。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RequiredArgsConstructor
public class PaySandboxService {

    /**
     * 沙箱测试订单固定业务类型标记
     */
    public static final String SANDBOX_BIZ_TYPE = "SANDBOX_TEST";

    private final ExtPayMerchantMapper merchantMapper;
    private final ExtPayOrderMapper orderMapper;
    private final PayMerchantCodec merchantCodec;
    private final MockPayChannelExecutor mockExecutor;
    private final PayGatewayServiceImpl payGatewayService;
    private final PayNotifyService payNotifyService;
    private final SolidExtPayProperties properties;
    private final Environment environment;
    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;
    private final Clock clock;

    /**
     * 创建沙箱测试订单（真实微信/支付宝通道强制单笔上限 {@code 1.00} 元）。
     *
     * @param request 沙箱试单参数
     * @return 试单结果（含二维码/跳转地址等凭据）
     */
    public PaySandboxOrderVO createSandboxOrder(PaySandboxOrderCreateRequest request) {
        BigDecimal amount = PayNoGenerator.validatePositiveMoney(request.getAmount());
        Long tenantId = resolveEffectiveTenantId();

        ExtPayMerchant merchant = merchantMapper.selectOne(Wrappers.<ExtPayMerchant>lambdaQuery()
                .eq(ExtPayMerchant::getTenantId, tenantId)
                .eq(ExtPayMerchant::getId, request.getMerchantId())
                .last("LIMIT 1"));
        if (merchant == null) {
            throw new BusinessException(ExtPayResultCode.PAY_MERCHANT_NOT_FOUND);
        }
        if (!Integer.valueOf(0).equals(merchant.getStatus())) {
            throw new BusinessException(ExtPayResultCode.PAY_MERCHANT_DISABLED);
        }

        PayChannelType channel = PayLogicalKeySupport.parseChannelTypeStrict(merchant.getChannelType());
        if (channel == PayChannelType.MOCK
                && PayLogicalKeySupport.isProductionProfile(environment)
                && !properties.isAllowMockInProd()) {
            throw new BusinessException(ExtPayResultCode.PAY_MOCK_FORBIDDEN_IN_PROD);
        }
        if (channel != PayChannelType.MOCK && amount.compareTo(properties.getSandboxRealChannelMaxAmount()) > 0) {
            throw new BusinessException(ExtPayResultCode.PAY_SANDBOX_REAL_AMOUNT_EXCEEDED);
        }

        PayTradeScene scene = parseTradeScene(request.getTradeScene());
        String subject = PayLogicalKeySupport.trimToNull(request.getSubject());
        if (subject == null) {
            subject = "支付中心沙箱试单";
        }
        PayUnifiedOrderCommand command = new PayUnifiedOrderCommand(
                tenantId,
                channel,
                scene,
                merchant.getMerchantCode(),
                SANDBOX_BIZ_TYPE,
                PayNoGenerator.nextSandboxBizOrderNo(clock),
                null,
                subject,
                request.getDescription(),
                amount,
                null,
                request.getOpenid(),
                request.getBuyerId(),
                request.getReturnUrl(),
                "sandbox=1",
                request.getExpireMinutes()
        );
        PayUnifiedOrderResult result = payGatewayService.unifiedPayInternal(command, true);
        return PaySandboxOrderVO.builder()
                .payOrderNo(result.payOrderNo())
                .channelType(result.channel().name())
                .tradeScene(result.tradeScene().name())
                .merchantCode(result.merchantCode())
                .status(result.status().name())
                .amount(result.amount())
                .qrCode(result.qrCode())
                .payUrl(result.payUrl())
                .formHtml(result.formHtml())
                .orderString(result.orderString())
                .prepayId(result.prepayId())
                .jsapiParamsJson(result.jsapiParamsJson())
                .appParamsJson(result.appParamsJson())
                .expireTime(result.expireTime())
                .build();
    }

    /**
     * 仅针对 {@code MOCK} 商户由后端代签构造真实入站回调请求，完整穿透防伪回调验签与状态机管道。
     *
     * @param request 模拟触发参数
     * @return 回调应答与订单最新状态
     */
    public PaySandboxMockNotifyVO triggerMockNotify(PaySandboxMockNotifyRequest request) {
        if (PayLogicalKeySupport.isProductionProfile(environment) && !properties.isAllowMockInProd()) {
            throw new BusinessException(ExtPayResultCode.PAY_MOCK_FORBIDDEN_IN_PROD);
        }
        Long tenantId = resolveEffectiveTenantId();
        String payOrderNo = request.getPayOrderNo().trim();
        ExtPayOrder order = orderMapper.selectOne(Wrappers.<ExtPayOrder>lambdaQuery()
                .eq(ExtPayOrder::getTenantId, tenantId)
                .eq(ExtPayOrder::getPayOrderNo, payOrderNo)
                .last("LIMIT 1"));
        if (order == null) {
            throw new BusinessException(ExtPayResultCode.PAY_ORDER_NOT_FOUND);
        }
        if (!PayChannelType.MOCK.name().equals(order.getChannelType())) {
            throw new BusinessException(ExtPayResultCode.PAY_ORDER_STATE_NOT_ALLOWED, "仅限 MOCK 商户订单支持代签模拟回调");
        }
        ExtPayMerchant merchant = merchantMapper.selectById(order.getMerchantId());
        if (merchant == null) {
            throw new BusinessException(ExtPayResultCode.PAY_MERCHANT_NOT_FOUND);
        }
        PayMerchantSecretConfig secret = merchantCodec.decodeSecret(merchant.getSecretConfigJson());

        String eventType = request.getEventType().trim().toUpperCase(Locale.ROOT);
        String refundNo = PayLogicalKeySupport.trimToNull(request.getRefundNo());
        MockNotifyPayload.MockNotifyPayloadBuilder payloadBuilder = MockNotifyPayload.builder()
                .eventType(eventType)
                .payOrderNo(order.getPayOrderNo())
                .occurredTime(LocalDateTime.now(clock).toString());

        switch (eventType) {
            case "PAYMENT" -> payloadBuilder
                    .amount(order.getTotalAmount())
                    .channelTradeNo("MOCK_TX_" + order.getPayOrderNo())
                    .payerIdentity("mock_payer_001");
            case "ORDER_CLOSED" -> payloadBuilder
                    .closeReason(StringUtils.hasText(request.getReason()) ? request.getReason().trim() : "沙箱模拟超时关单");
            case "REFUND" -> {
                BigDecimal refundAmount = request.getRefundAmount();
                if (refundNo == null) {
                    ExtPayRefund reserved = payGatewayService.reservePendingRefundForSandbox(
                            tenantId, order.getPayOrderNo(), refundAmount, request.getReason());
                    refundNo = reserved.getRefundNo();
                    refundAmount = reserved.getRefundAmount();
                } else if (refundAmount != null) {
                    refundAmount = PayNoGenerator.validatePositiveMoney(refundAmount);
                }
                payloadBuilder
                        .refundNo(refundNo)
                        .amount(refundAmount)
                        .channelRefundNo("MOCK_RF_" + refundNo)
                        .userReceivedAccount("MOCK模拟原路账户")
                        .refundStatus("SUCCESS");
            }
            default -> throw new BusinessException(ExtPayResultCode.PAY_ORDER_STATE_NOT_ALLOWED,
                    "不支持的模拟事件类型: " + eventType);
        }

        String rawBody = JsonUtil.toJsonString(payloadBuilder.build());
        String timestamp = String.valueOf(Instant.now(clock).getEpochSecond());
        String signature = mockExecutor.signMockNotify(secret.getMockSecret(), timestamp, rawBody);

        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/json;charset=utf-8");
        headers.put("X-Mock-Pay-Timestamp", timestamp);
        headers.put("X-Mock-Pay-Signature", signature);

        PayNotifyInboundRequest inbound = new PayNotifyInboundRequest(
                "mock",
                merchant.getNotifyToken(),
                rawBody,
                rawBody.getBytes(StandardCharsets.UTF_8).length,
                "application/json;charset=utf-8",
                headers,
                Collections.emptyMap(),
                "127.0.0.1"
        );
        ResponseEntity<String> response = payNotifyService.handleInboundNotify(inbound);

        ExtPayOrder refreshed = orderMapper.selectOne(Wrappers.<ExtPayOrder>lambdaQuery()
                .eq(ExtPayOrder::getTenantId, tenantId)
                .eq(ExtPayOrder::getPayOrderNo, payOrderNo)
                .last("LIMIT 1"));

        return PaySandboxMockNotifyVO.builder()
                .payOrderNo(payOrderNo)
                .refundNo(refundNo)
                .eventType(eventType)
                .notifyHttpStatus(response.getStatusCode().value())
                .notifyResponseBody(response.getBody())
                .orderStatus(refreshed != null ? refreshed.getStatus() : order.getStatus())
                .orderRefundStatus(refreshed != null ? refreshed.getRefundStatus() : order.getRefundStatus())
                .build();
    }

    private Long resolveEffectiveTenantId() {
        SolidTenantProperties tenantProps = tenantPropertiesProvider != null
                ? tenantPropertiesProvider.getIfAvailable()
                : null;
        if (tenantProps == null || !tenantProps.isEnabled()) {
            return SolidConstants.PLATFORM_TENANT_ID;
        }
        Long current = TenantContextHolder.getTenantIdAsLong();
        return current != null ? current : SolidConstants.PLATFORM_TENANT_ID;
    }

    private static PayTradeScene parseTradeScene(String raw) {
        try {
            return PayTradeScene.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (Exception ex) {
            throw new BusinessException(ExtPayResultCode.PAY_CREDENTIAL_FORMAT_INVALID, "不支持的交易场景: " + raw, ex);
        }
    }
}
