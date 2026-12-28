package io.github.atengk.solid.ext.pay.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.boot.pay.core.PayTemplate;
import io.github.atengk.boot.pay.enums.PayChannel;
import io.github.atengk.boot.pay.enums.PayTradeState;
import io.github.atengk.boot.pay.enums.PayTradeType;
import io.github.atengk.boot.pay.exception.PayException;
import io.github.atengk.boot.pay.model.request.UnifiedCloseRequest;
import io.github.atengk.boot.pay.model.request.UnifiedPayRequest;
import io.github.atengk.boot.pay.model.request.UnifiedQueryRequest;
import io.github.atengk.boot.pay.model.request.UnifiedRefundQueryRequest;
import io.github.atengk.boot.pay.model.request.UnifiedRefundRequest;
import io.github.atengk.boot.pay.model.response.PayRefundResponse;
import io.github.atengk.boot.pay.model.response.PayResponse;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.pay.PayChannelType;
import io.github.atengk.solid.common.spi.pay.PayGatewayService;
import io.github.atengk.solid.common.spi.pay.PayMockConfirmCommand;
import io.github.atengk.solid.common.spi.pay.PayMockConfirmResult;
import io.github.atengk.solid.common.spi.pay.PayOrderCloseCommand;
import io.github.atengk.solid.common.spi.pay.PayOrderCloseResult;
import io.github.atengk.solid.common.spi.pay.PayOrderDetailResult;
import io.github.atengk.solid.common.spi.pay.PayOrderQueryCommand;
import io.github.atengk.solid.common.spi.pay.PayOrderRefundState;
import io.github.atengk.solid.common.spi.pay.PayOrderState;
import io.github.atengk.solid.common.spi.pay.PayRefundCommand;
import io.github.atengk.solid.common.spi.pay.PayRefundQueryCommand;
import io.github.atengk.solid.common.spi.pay.PayRefundResult;
import io.github.atengk.solid.common.spi.pay.PayRefundState;
import io.github.atengk.solid.common.spi.pay.PayTradeScene;
import io.github.atengk.solid.common.spi.pay.PayUnifiedOrderCommand;
import io.github.atengk.solid.common.spi.pay.PayUnifiedOrderResult;
import io.github.atengk.solid.ext.pay.entity.ExtPayMerchant;
import io.github.atengk.solid.ext.pay.entity.ExtPayOrder;
import io.github.atengk.solid.ext.pay.entity.ExtPayRefund;
import io.github.atengk.solid.ext.pay.enums.ExtPayResultCode;
import io.github.atengk.solid.ext.pay.mapper.ExtPayMerchantMapper;
import io.github.atengk.solid.ext.pay.mapper.ExtPayOrderMapper;
import io.github.atengk.solid.ext.pay.mapper.ExtPayRefundMapper;
import io.github.atengk.solid.ext.pay.model.MockNotifyPayload;
import io.github.atengk.solid.ext.pay.model.PayMerchantPublicConfig;
import io.github.atengk.solid.ext.pay.model.PayMerchantSecretConfig;
import io.github.atengk.solid.ext.pay.model.PayNotifyInboundRequest;
import io.github.atengk.solid.ext.pay.model.PayOrderCredentialSnapshot;
import io.github.atengk.solid.ext.pay.properties.SolidExtPayProperties;
import io.github.atengk.solid.ext.pay.support.MockPayChannelExecutor;
import io.github.atengk.solid.ext.pay.support.PayLockSupport;
import io.github.atengk.solid.ext.pay.support.PayLogicalKeySupport;
import io.github.atengk.solid.ext.pay.support.PayMerchantCodec;
import io.github.atengk.solid.ext.pay.support.PayNoGenerator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 统一商业支付网关核心实现（严格遵循三段式无长事务架构与单订单互斥防超退机制）。
 * <p>
 * 全类禁止方法级 {@code @Transactional}，所有数据库短事务均通过 {@link TransactionTemplate}
 * 显式圈定，确保调用微信/支付宝或 {@code MOCK} 外部执行器期间零持数据库连接。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Slf4j
public class PayGatewayServiceImpl implements PayGatewayService {

    private static final DateTimeFormatter RFC3339 = DateTimeFormatter.ISO_OFFSET_DATE_TIME;
    private static final DateTimeFormatter ALIPAY_TIME_EXPIRE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final List<PayChannelType> CHANNEL_DISPLAY_ORDER = List.of(
            PayChannelType.WECHAT_PAY,
            PayChannelType.ALIPAY,
            PayChannelType.MOCK
    );

    private final ExtPayMerchantMapper merchantMapper;
    private final ExtPayOrderMapper orderMapper;
    private final ExtPayRefundMapper refundMapper;
    private final PayMerchantCodec merchantCodec;
    private final MockPayChannelExecutor mockExecutor;
    private final PayTradeSettlementService settlementService;
    private final PayLockSupport lockSupport;
    private final SolidExtPayProperties properties;
    private final Environment environment;
    private final TransactionTemplate txTemplate;
    private final ObjectProvider<PayTemplate> payTemplateProvider;
    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;
    private final ObjectProvider<PayNotifyService> payNotifyServiceProvider;
    private final Clock clock;

    public PayGatewayServiceImpl(
            ExtPayMerchantMapper merchantMapper,
            ExtPayOrderMapper orderMapper,
            ExtPayRefundMapper refundMapper,
            PayMerchantCodec merchantCodec,
            MockPayChannelExecutor mockExecutor,
            PayTradeSettlementService settlementService,
            PayLockSupport lockSupport,
            SolidExtPayProperties properties,
            Environment environment,
            PlatformTransactionManager transactionManager,
            ObjectProvider<PayTemplate> payTemplateProvider,
            ObjectProvider<SolidTenantProperties> tenantPropertiesProvider,
            Clock clock
    ) {
        this(
                merchantMapper,
                orderMapper,
                refundMapper,
                merchantCodec,
                mockExecutor,
                settlementService,
                lockSupport,
                properties,
                environment,
                transactionManager,
                payTemplateProvider,
                tenantPropertiesProvider,
                null,
                clock
        );
    }

    public PayGatewayServiceImpl(
            ExtPayMerchantMapper merchantMapper,
            ExtPayOrderMapper orderMapper,
            ExtPayRefundMapper refundMapper,
            PayMerchantCodec merchantCodec,
            MockPayChannelExecutor mockExecutor,
            PayTradeSettlementService settlementService,
            PayLockSupport lockSupport,
            SolidExtPayProperties properties,
            Environment environment,
            PlatformTransactionManager transactionManager,
            ObjectProvider<PayTemplate> payTemplateProvider,
            ObjectProvider<SolidTenantProperties> tenantPropertiesProvider,
            ObjectProvider<PayNotifyService> payNotifyServiceProvider,
            Clock clock
    ) {
        this.merchantMapper = merchantMapper;
        this.orderMapper = orderMapper;
        this.refundMapper = refundMapper;
        this.merchantCodec = merchantCodec;
        this.mockExecutor = mockExecutor;
        this.settlementService = settlementService;
        this.lockSupport = lockSupport;
        this.properties = properties;
        this.environment = environment;
        this.txTemplate = new TransactionTemplate(transactionManager);
        this.payTemplateProvider = payTemplateProvider;
        this.tenantPropertiesProvider = tenantPropertiesProvider;
        this.payNotifyServiceProvider = payNotifyServiceProvider;
        this.clock = clock != null ? clock : Clock.systemDefaultZone();
    }

    @Override
    public boolean isAvailable() {
        return true;
    }

    @Override
    public List<PayChannelType> listAvailableChannels(long tenantId, String merchantCode) {
        String normalizedCode = PayLogicalKeySupport.trimToNull(merchantCode);
        boolean mockAllowed = isMockChannelAllowed();

        return TenantContextHolder.runWithTenant(tenantId, () -> {
            Set<PayChannelType> availableSet = EnumSet.noneOf(PayChannelType.class);
            if (normalizedCode != null) {
                ExtPayMerchant merchant = merchantMapper.selectOne(Wrappers.<ExtPayMerchant>lambdaQuery()
                        .eq(ExtPayMerchant::getTenantId, tenantId)
                        .eq(ExtPayMerchant::getMerchantCode, normalizedCode)
                        .eq(ExtPayMerchant::getStatus, 0)
                        .last("LIMIT 1"));
                addIfAvailableChannel(availableSet, merchant, mockAllowed);
            } else {
                List<ExtPayMerchant> defaults = merchantMapper.selectList(Wrappers.<ExtPayMerchant>lambdaQuery()
                        .eq(ExtPayMerchant::getTenantId, tenantId)
                        .eq(ExtPayMerchant::getStatus, 0)
                        .eq(ExtPayMerchant::getIsDefault, 1));
                if (defaults != null) {
                    for (ExtPayMerchant merchant : defaults) {
                        addIfAvailableChannel(availableSet, merchant, mockAllowed);
                    }
                }
            }
            if (availableSet.isEmpty()) {
                return List.of();
            }
            List<PayChannelType> ordered = new ArrayList<>(availableSet.size());
            for (PayChannelType candidate : CHANNEL_DISPLAY_ORDER) {
                if (availableSet.contains(candidate)) {
                    ordered.add(candidate);
                }
            }
            return List.copyOf(ordered);
        });
    }

    @Override
    public PayUnifiedOrderResult unifiedPay(PayUnifiedOrderCommand command) {
        return unifiedPayInternal(command, false);
    }

    /**
     * 供管理台沙箱收银测试复用的内部统一下单入口，支持显式标记 {@code isSandboxTest = 1}。
     *
     * @param command     统一下单指令
     * @param sandboxTest 是否沙箱试单
     * @return 统一下单结果
     */
    public PayUnifiedOrderResult unifiedPayInternal(PayUnifiedOrderCommand command, boolean sandboxTest) {
        if (command == null || command.channel() == null || command.tradeScene() == null
                || !StringUtils.hasText(command.bizType()) || !StringUtils.hasText(command.bizOrderNo())
                || !StringUtils.hasText(command.subject())) {
            throw new BusinessException(ExtPayResultCode.PAY_CREDENTIAL_FORMAT_INVALID, "统一下单必填参数缺失");
        }
        BigDecimal amount = PayNoGenerator.validatePositiveMoney(command.amount());
        assertMockAllowedIfNeeded(command.channel());

        Long tenantId = resolveEffectiveTenantId(command.tenantId());
        String bizType = command.bizType().trim();
        String bizOrderNo = command.bizOrderNo().trim();
        String lockKey = "extpay:lock:order:" + tenantId + ":" + bizType + ":" + bizOrderNo;

        return lockSupport.executeWithLock(lockKey, () -> TenantContextHolder.runWithTenant(tenantId, () -> {
            // 1. 短事务 1：商户校验、防双付拦截、WAITING 幂等复用与预落单
            PreCreateOrderOutcome pre = txTemplate.execute(status ->
                    preCreateOrderTx(tenantId, command, amount, bizType, bizOrderNo, sandboxTest));
            if (pre == null) {
                throw new BusinessException(ExtPayResultCode.PAY_CHANNEL_CALL_FAILED, "预落支付订单失败");
            }
            if (pre.idempotentResult() != null) {
                return pre.idempotentResult();
            }

            ExtPayOrder order = pre.order();
            ExtPayMerchant merchant = pre.merchant();
            PayMerchantPublicConfig pub = merchantCodec.decodePublic(merchant.getPublicConfigJson());
            String logicalKey = PayLogicalKeySupport.buildLogicalKey(tenantId, merchant.getMerchantCode());

            // 2. 事务外调用外部支付渠道或 MOCK 执行器（零 DB 连接持有）
            PayOrderCredentialSnapshot snapshot;
            try {
                snapshot = invokeChannelCreateOrder(command, order, pub, logicalKey);
            } catch (Exception ex) {
                String safeMsg = extractSafeErrorMessage(ex);
                log.warn("调用支付渠道下单失败: payOrderNo={}, channel={}, error={}",
                        order.getPayOrderNo(), order.getChannelType(), safeMsg);
                txTemplate.executeWithoutResult(status -> markOrderClosedAfterRejectTx(tenantId, order.getId(), safeMsg));
                if (ex instanceof BusinessException be && be.getCode() != null
                        && be.getCode() >= 126000 && be.getCode() <= 126999) {
                    throw be;
                }
                throw new BusinessException(ExtPayResultCode.PAY_CHANNEL_CALL_FAILED, "渠道下单失败: " + safeMsg, ex);
            }

            // 3. 短事务 2：CAS 回写凭据快照与过期时间
            String payloadJson = JsonUtil.toJsonString(snapshot);
            txTemplate.executeWithoutResult(status -> orderMapper.update(null,
                    Wrappers.<ExtPayOrder>lambdaUpdate()
                            .eq(ExtPayOrder::getId, order.getId())
                            .eq(ExtPayOrder::getTenantId, tenantId)
                            .eq(ExtPayOrder::getStatus, PayOrderState.WAITING.name())
                            .set(ExtPayOrder::getPayPayloadJson, payloadJson)));

            return toUnifiedOrderResult(order, snapshot);
        }));
    }

    @Override
    public PayOrderDetailResult queryOrder(PayOrderQueryCommand command) {
        if (command == null || !StringUtils.hasText(command.payOrderNo())) {
            throw new BusinessException(ExtPayResultCode.PAY_ORDER_NOT_FOUND);
        }
        Long tenantId = resolveEffectiveTenantId(command.tenantId());
        String payOrderNo = command.payOrderNo().trim();

        return TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtPayOrder order = requireOrderByNo(tenantId, payOrderNo);
            if (command.syncFromChannel() && PayOrderState.WAITING.name().equals(order.getStatus())) {
                syncOrderFromChannelOutsideTx(tenantId, order);
                order = requireOrderByNo(tenantId, payOrderNo);
            }
            return toOrderDetailResult(order);
        });
    }

    @Override
    public PayOrderCloseResult closeOrder(PayOrderCloseCommand command) {
        if (command == null || !StringUtils.hasText(command.payOrderNo())) {
            throw new BusinessException(ExtPayResultCode.PAY_ORDER_NOT_FOUND);
        }
        Long tenantId = resolveEffectiveTenantId(command.tenantId());
        String reason = PayLogicalKeySupport.trimToNull(command.reason());
        return closeOrderWithTargetState(tenantId, command.payOrderNo().trim(),
                PayOrderState.CLOSED, reason != null ? reason : "主动关闭订单", true);
    }

    /**
     * 先查后关推进订单至 {@code CLOSED} 或 {@code EXPIRED}（供超时扫单调度器与管理端关单复用）。
     *
     * @param tenantId         所属租户主键
     * @param payOrderNo       平台支付单号
     * @param targetCloseState 目标关闭终态（{@code CLOSED} / {@code EXPIRED}）
     * @param reason           关单原因
     * @param throwIfNotWait   当订单已非 {@code WAITING} 时是否抛出 {@code 126010}
     * @return 关单结果（若先查发现已实付则补推进 {@code SUCCESS} 并返回 {@code closed=false}）
     */
    public PayOrderCloseResult closeOrderWithTargetState(
            Long tenantId,
            String payOrderNo,
            PayOrderState targetCloseState,
            String reason,
            boolean throwIfNotWait
    ) {
        String lockKey = "extpay:lock:order-settle:" + payOrderNo;
        return lockSupport.executeWithLock(lockKey, () -> TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtPayOrder order = requireOrderByNo(tenantId, payOrderNo);
            if (!PayOrderState.WAITING.name().equals(order.getStatus())) {
                if (throwIfNotWait) {
                    throw new BusinessException(ExtPayResultCode.PAY_ORDER_STATE_NOT_ALLOWED);
                }
                return new PayOrderCloseResult(true, false, PayOrderState.valueOf(order.getStatus()));
            }

            // 事务外先主动查单：若渠道实际已实付，立即补推进 SUCCESS 并放弃关单
            PayResponse queried = invokeChannelQueryOrderOutsideTx(tenantId, order);
            if (queried != null && queried.getTradeState() == PayTradeState.SUCCESS) {
                settlementService.settlePaymentSuccess(
                        tenantId,
                        order.getPayOrderNo(),
                        queried.getAmount(),
                        queried.getTransactionId(),
                        null,
                        LocalDateTime.now(clock)
                );
                return new PayOrderCloseResult(true, false, PayOrderState.SUCCESS);
            }

            // 确认未付后事务外调用渠道关单
            invokeChannelCloseOrderOutsideTx(tenantId, order);
            PayOrderState finalState = targetCloseState == PayOrderState.EXPIRED
                    ? PayOrderState.EXPIRED
                    : PayOrderState.CLOSED;
            settlementService.settleOrderClosed(tenantId, order.getPayOrderNo(), finalState, reason, LocalDateTime.now(clock));
            return new PayOrderCloseResult(true, true, finalState);
        }));
    }

    @Override
    public PayRefundResult refund(PayRefundCommand command) {
        if (command == null || !StringUtils.hasText(command.payOrderNo())) {
            throw new BusinessException(ExtPayResultCode.PAY_ORDER_NOT_FOUND);
        }
        BigDecimal refundAmount = PayNoGenerator.validatePositiveMoney(command.refundAmount());
        Long tenantId = resolveEffectiveTenantId(command.tenantId());
        String payOrderNo = command.payOrderNo().trim();
        String outRefundBizNo = PayLogicalKeySupport.trimToNull(command.outRefundBizNo());
        String reason = PayLogicalKeySupport.trimToNull(command.reason());
        String lockKey = "extpay:lock:refund:" + payOrderNo;

        return lockSupport.executeWithLock(lockKey, () -> TenantContextHolder.runWithTenant(tenantId, () -> {
            // 1. 短事务 1：强校验主单 SUCCESS、外部幂等去重、防超退额度校验与预落 PENDING 退款单
            PreCreateRefundOutcome pre = txTemplate.execute(status ->
                    preCreateRefundTx(tenantId, payOrderNo, outRefundBizNo, refundAmount, reason));
            if (pre == null) {
                throw new BusinessException(ExtPayResultCode.PAY_CHANNEL_CALL_FAILED, "预落退款单失败");
            }
            if (pre.idempotentResult() != null) {
                return pre.idempotentResult();
            }

            ExtPayOrder order = pre.order();
            ExtPayRefund refund = pre.refund();
            String logicalKey = PayLogicalKeySupport.buildLogicalKey(tenantId, order.getMerchantCode());

            // 2. 事务外调用渠道或 MOCK 执行器（显式传逻辑商户键，允许已停用商户保障在途闭环）
            PayChannelType channelType = PayLogicalKeySupport.parseChannelTypeStrict(order.getChannelType());
            if (channelType == PayChannelType.MOCK) {
                MockPayChannelExecutor.MockRefundReceipt receipt = mockExecutor.refund(order, refund);
                if (receipt.success()) {
                    settlementService.settleRefundSuccess(
                            tenantId,
                            order.getPayOrderNo(),
                            refund.getRefundNo(),
                            refund.getRefundAmount(),
                            receipt.channelRefundNo(),
                            receipt.userReceivedAccount(),
                            receipt.refundTime()
                    );
                } else {
                    settlementService.settleRefundFailed(tenantId, refund.getRefundNo(), "MOCK 退款返回失败");
                }
                return toRefundResult(requireRefundByNo(tenantId, refund.getRefundNo()));
            }

            PayRefundResponse channelResp;
            try {
                PayTemplate payTemplate = requirePayTemplate();
                UnifiedRefundRequest req = new UnifiedRefundRequest();
                req.setChannel(toSdkChannel(channelType));
                req.setMerchantKey(logicalKey);
                req.setOutTradeNo(order.getPayOrderNo());
                req.setTransactionId(order.getChannelTradeNo());
                req.setOutRefundNo(refund.getRefundNo());
                req.setTotalAmount(order.getPaidAmount());
                req.setRefundAmount(refund.getRefundAmount());
                req.setReason(reason);
                req.setNotifyUrl(order.getNotifyUrl());
                channelResp = payTemplate.refund(req);
            } catch (Exception ex) {
                String safeMsg = extractSafeErrorMessage(ex);
                log.warn("调用支付渠道退款失败: refundNo={}, payOrderNo={}, error={}",
                        refund.getRefundNo(), order.getPayOrderNo(), safeMsg);
                settlementService.settleRefundFailed(tenantId, refund.getRefundNo(), safeMsg);
                throw new BusinessException(ExtPayResultCode.PAY_CHANNEL_CALL_FAILED, "渠道退款失败: " + safeMsg, ex);
            }

            // 3. 短事务 2：依据同步回执推进状态
            io.github.atengk.boot.pay.enums.PayRefundState sdkState = channelResp != null ? channelResp.getRefundState() : null;
            if (sdkState == io.github.atengk.boot.pay.enums.PayRefundState.SUCCESS
                    || (sdkState == null && channelResp != null && channelResp.isSuccess()
                    && channelType == PayChannelType.ALIPAY)) {
                settlementService.settleRefundSuccess(
                        tenantId,
                        order.getPayOrderNo(),
                        refund.getRefundNo(),
                        channelResp.getRefundAmount() != null ? channelResp.getRefundAmount() : refund.getRefundAmount(),
                        channelResp.getRefundId(),
                        channelResp.getUserReceivedAccount(),
                        PayNoGenerator.parseChannelTime(channelResp.getSuccessTime(), clock)
                );
            } else if (sdkState == io.github.atengk.boot.pay.enums.PayRefundState.CLOSED
                    || sdkState == io.github.atengk.boot.pay.enums.PayRefundState.ABNORMAL) {
                settlementService.settleRefundFailed(tenantId, refund.getRefundNo(),
                        channelResp.getRefundStateDesc() != null ? channelResp.getRefundStateDesc() : sdkState.getDescription());
            }
            return toRefundResult(requireRefundByNo(tenantId, refund.getRefundNo()));
        }));
    }

    @Override
    public PayRefundResult queryRefund(PayRefundQueryCommand command) {
        if (command == null || !StringUtils.hasText(command.refundNo())) {
            throw new BusinessException(ExtPayResultCode.PAY_REFUND_NOT_FOUND);
        }
        Long tenantId = resolveEffectiveTenantId(command.tenantId());
        String refundNo = command.refundNo().trim();

        return TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtPayRefund refund = requireRefundByNo(tenantId, refundNo);
            if (command.syncFromChannel() && PayRefundState.PENDING.name().equals(refund.getStatus())) {
                syncRefundFromChannelOutsideTx(tenantId, refund);
                refund = requireRefundByNo(tenantId, refundNo);
            }
            return toRefundResult(refund);
        });
    }

    @Override
    public PayMockConfirmResult confirmMockPayment(PayMockConfirmCommand command) {
        if (command == null || !StringUtils.hasText(command.payOrderNo())) {
            throw new BusinessException(ExtPayResultCode.PAY_ORDER_NOT_FOUND);
        }
        assertMockAllowedIfNeeded(PayChannelType.MOCK);

        Long tenantId = resolveEffectiveTenantId(command.tenantId());
        String payOrderNo = command.payOrderNo().trim();

        return TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtPayOrder order = requireOrderByNo(tenantId, payOrderNo);
            PayChannelType channelType = PayLogicalKeySupport.parseChannelTypeStrict(order.getChannelType());
            if (channelType != PayChannelType.MOCK) {
                throw new BusinessException(ExtPayResultCode.PAY_ORDER_STATE_NOT_ALLOWED,
                        "仅限 MOCK 渠道支付单支持模拟确认支付");
            }
            if (PayOrderState.SUCCESS.name().equals(order.getStatus())) {
                return new PayMockConfirmResult(true, false, PayOrderState.SUCCESS, "支付订单已支付成功");
            }
            if (!PayOrderState.WAITING.name().equals(order.getStatus())) {
                return new PayMockConfirmResult(true, false, PayOrderState.valueOf(order.getStatus()),
                        "当前支付订单状态不支持确认支付");
            }

            ExtPayMerchant merchant = merchantMapper.selectById(order.getMerchantId());
            if (merchant == null) {
                throw new BusinessException(ExtPayResultCode.PAY_MERCHANT_NOT_FOUND);
            }
            PayNotifyService notifyService = payNotifyServiceProvider != null
                    ? payNotifyServiceProvider.getIfAvailable()
                    : null;
            if (notifyService == null) {
                throw new BusinessException(ExtPayResultCode.PAY_CHANNEL_CALL_FAILED, "支付回调服务尚未装配");
            }

            // 事务外复用 HMAC-SHA256 代签穿透真实防伪回调验签、结算与领域事件释放管道
            PayMerchantSecretConfig secret = merchantCodec.decodeSecret(merchant.getSecretConfigJson());
            MockNotifyPayload payload = MockNotifyPayload.builder()
                    .eventType("PAYMENT")
                    .payOrderNo(order.getPayOrderNo())
                    .amount(order.getTotalAmount())
                    .channelTradeNo("MOCK_TX_" + order.getPayOrderNo())
                    .payerIdentity("mock_c_payer")
                    .occurredTime(LocalDateTime.now(clock).toString())
                    .build();
            String rawBody = JsonUtil.toJsonString(payload);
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
            notifyService.handleInboundNotify(inbound);

            ExtPayOrder refreshed = requireOrderByNo(tenantId, payOrderNo);
            PayOrderState latestState = PayOrderState.valueOf(refreshed.getStatus());
            boolean confirmed = latestState == PayOrderState.SUCCESS;
            return new PayMockConfirmResult(true, confirmed, latestState,
                    confirmed ? "MOCK 支付确认完成" : "MOCK 支付回调处理未达成成功终态");
        });
    }

    /**
     * 供沙箱 {@code MOCK} 退款通知触发前预创建待退单（复用单订单互斥锁与防超退校验）。
     *
     * @param tenantId     所属租户主键
     * @param payOrderNo   平台支付单号
     * @param refundAmount 退款金额（为空时自动取全部剩余可退金额）
     * @param reason       退款原因
     * @return 预落盘的 {@code PENDING} 退款单
     */
    ExtPayRefund reservePendingRefundForSandbox(
            Long tenantId,
            String payOrderNo,
            BigDecimal refundAmount,
            String reason
    ) {
        String lockKey = "extpay:lock:refund:" + payOrderNo;
        return lockSupport.executeWithLock(lockKey, () -> TenantContextHolder.runWithTenant(tenantId, () ->
                txTemplate.execute(status -> {
                    ExtPayOrder order = requireOrderByNo(tenantId, payOrderNo);
                    if (!PayOrderState.SUCCESS.name().equals(order.getStatus())) {
                        throw new BusinessException(ExtPayResultCode.PAY_ORDER_STATE_NOT_ALLOWED);
                    }
                    BigDecimal occupied = sumOccupiedRefundAmount(tenantId, payOrderNo);
                    BigDecimal remaining = order.getPaidAmount().subtract(occupied).setScale(2, RoundingMode.HALF_UP);
                    if (remaining.compareTo(BigDecimal.ZERO) <= 0) {
                        throw new BusinessException(ExtPayResultCode.PAY_REFUND_AMOUNT_EXCEEDED);
                    }
                    BigDecimal targetAmount = refundAmount != null
                            ? PayNoGenerator.validatePositiveMoney(refundAmount)
                            : remaining;
                    if (occupied.add(targetAmount).compareTo(order.getPaidAmount()) > 0) {
                        throw new BusinessException(ExtPayResultCode.PAY_REFUND_AMOUNT_EXCEEDED);
                    }
                    ExtPayRefund refund = new ExtPayRefund();
                    refund.setTenantId(tenantId);
                    refund.setRefundNo(PayNoGenerator.nextRefundNo(clock));
                    refund.setPayOrderId(order.getId());
                    refund.setPayOrderNo(order.getPayOrderNo());
                    refund.setMerchantId(order.getMerchantId());
                    refund.setChannelType(order.getChannelType());
                    refund.setRefundAmount(targetAmount);
                    refund.setStatus(PayRefundState.PENDING.name());
                    refund.setReason(PayLogicalKeySupport.trimToNull(reason));
                    refundMapper.insert(refund);
                    return refund;
                })
        ));
    }

    private PreCreateOrderOutcome preCreateOrderTx(
            Long tenantId,
            PayUnifiedOrderCommand command,
            BigDecimal amount,
            String bizType,
            String bizOrderNo,
            boolean sandboxTest
    ) {
        ExtPayMerchant merchant = resolveMerchantForNewOrder(tenantId, command.channel(), command.merchantCode());
        PayMerchantPublicConfig pub = merchantCodec.decodePublic(merchant.getPublicConfigJson());

        List<ExtPayOrder> existingList = orderMapper.selectList(Wrappers.<ExtPayOrder>lambdaQuery()
                .eq(ExtPayOrder::getTenantId, tenantId)
                .eq(ExtPayOrder::getBizType, bizType)
                .eq(ExtPayOrder::getBizOrderNo, bizOrderNo)
                .orderByDesc(ExtPayOrder::getCreateTime));

        LocalDateTime now = LocalDateTime.now(clock);
        String reqIdemKey = PayLogicalKeySupport.trimToNull(command.idempotencyKey());
        for (ExtPayOrder existing : existingList) {
            if (PayOrderState.SUCCESS.name().equals(existing.getStatus())) {
                throw new BusinessException(ExtPayResultCode.PAY_BIZ_ORDER_ALREADY_PAID);
            }
            if (PayOrderState.WAITING.name().equals(existing.getStatus())
                    && existing.getExpireTime() != null && existing.getExpireTime().isAfter(now)
                    && StringUtils.hasText(existing.getPayPayloadJson())) {
                boolean matched = reqIdemKey != null
                        ? reqIdemKey.equals(existing.getIdempotencyKey())
                        : (merchant.getMerchantCode().equals(existing.getMerchantCode())
                        && command.tradeScene().name().equals(existing.getTradeScene())
                        && amount.compareTo(existing.getTotalAmount()) == 0);
                if (matched) {
                    PayOrderCredentialSnapshot cached = JsonUtil.parseObject(
                            existing.getPayPayloadJson(), PayOrderCredentialSnapshot.class);
                    return new PreCreateOrderOutcome(null, null, toUnifiedOrderResult(existing, cached));
                }
            }
        }

        int expireMinutes = resolveExpireMinutes(command.expireMinutes(), pub);
        ExtPayOrder order = new ExtPayOrder();
        order.setTenantId(tenantId);
        order.setPayOrderNo(PayNoGenerator.nextPayOrderNo(clock));
        order.setMerchantId(merchant.getId());
        order.setMerchantCode(merchant.getMerchantCode());
        order.setChannelType(command.channel().name());
        order.setTradeScene(command.tradeScene().name());
        order.setBizType(bizType);
        order.setBizOrderNo(bizOrderNo);
        order.setIdempotencyKey(reqIdemKey);
        order.setSubject(command.subject().trim());
        order.setDescription(PayLogicalKeySupport.trimToNull(command.description()));
        order.setTotalAmount(amount);
        order.setPaidAmount(BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY));
        order.setRefundedAmount(BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY));
        order.setCurrency("CNY");
        order.setStatus(PayOrderState.WAITING.name());
        order.setRefundStatus(PayOrderRefundState.NONE.name());
        order.setAttach(PayLogicalKeySupport.trimToNull(command.attach()));
        order.setClientIp(PayLogicalKeySupport.trimToNull(command.clientIp()));
        order.setNotifyUrl(merchantCodec.resolveNotifyUrl(merchant, pub));
        order.setIsSandboxTest(sandboxTest ? 1 : 0);
        order.setExpireTime(now.plusMinutes(expireMinutes));
        orderMapper.insert(order);

        return new PreCreateOrderOutcome(order, merchant, null);
    }

    private PreCreateRefundOutcome preCreateRefundTx(
            Long tenantId,
            String payOrderNo,
            String outRefundBizNo,
            BigDecimal refundAmount,
            String reason
    ) {
        ExtPayOrder order = requireOrderByNo(tenantId, payOrderNo);
        if (!PayOrderState.SUCCESS.name().equals(order.getStatus())) {
            throw new BusinessException(ExtPayResultCode.PAY_ORDER_STATE_NOT_ALLOWED);
        }
        assertMockAllowedIfNeeded(PayLogicalKeySupport.parseChannelTypeStrict(order.getChannelType()));

        if (outRefundBizNo != null) {
            ExtPayRefund existing = refundMapper.selectOne(Wrappers.<ExtPayRefund>lambdaQuery()
                    .eq(ExtPayRefund::getTenantId, tenantId)
                    .eq(ExtPayRefund::getPayOrderNo, payOrderNo)
                    .eq(ExtPayRefund::getOutRefundBizNo, outRefundBizNo)
                    .ne(ExtPayRefund::getStatus, PayRefundState.FAILED.name())
                    .last("LIMIT 1"));
            if (existing != null) {
                return new PreCreateRefundOutcome(null, null, toRefundResult(existing));
            }
        }

        // 核对商户记录仍存在（故意不过滤 status=0，保障停用商户在途订单原路退款闭环）
        ExtPayMerchant merchant = merchantMapper.selectById(order.getMerchantId());
        if (merchant == null) {
            throw new BusinessException(ExtPayResultCode.PAY_MERCHANT_NOT_FOUND);
        }

        BigDecimal occupied = sumOccupiedRefundAmount(tenantId, payOrderNo);
        if (occupied.add(refundAmount).compareTo(order.getPaidAmount()) > 0) {
            throw new BusinessException(ExtPayResultCode.PAY_REFUND_AMOUNT_EXCEEDED);
        }

        ExtPayRefund refund = new ExtPayRefund();
        refund.setTenantId(tenantId);
        refund.setRefundNo(PayNoGenerator.nextRefundNo(clock));
        refund.setOutRefundBizNo(outRefundBizNo);
        refund.setPayOrderId(order.getId());
        refund.setPayOrderNo(order.getPayOrderNo());
        refund.setMerchantId(order.getMerchantId());
        refund.setChannelType(order.getChannelType());
        refund.setRefundAmount(refundAmount);
        refund.setStatus(PayRefundState.PENDING.name());
        refund.setReason(reason);
        refundMapper.insert(refund);

        return new PreCreateRefundOutcome(order, refund, null);
    }

    private BigDecimal sumOccupiedRefundAmount(Long tenantId, String payOrderNo) {
        List<ExtPayRefund> refunds = refundMapper.selectList(Wrappers.<ExtPayRefund>lambdaQuery()
                .eq(ExtPayRefund::getTenantId, tenantId)
                .eq(ExtPayRefund::getPayOrderNo, payOrderNo)
                .in(ExtPayRefund::getStatus, PayRefundState.SUCCESS.name(), PayRefundState.PENDING.name()));
        return refunds.stream()
                .map(ExtPayRefund::getRefundAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private void markOrderClosedAfterRejectTx(Long tenantId, Long orderId, String closeReason) {
        String safeReason = closeReason != null && closeReason.length() > 480
                ? closeReason.substring(0, 480)
                : closeReason;
        LambdaUpdateWrapper<ExtPayOrder> wrapper = Wrappers.<ExtPayOrder>lambdaUpdate()
                .eq(ExtPayOrder::getId, orderId)
                .eq(ExtPayOrder::getTenantId, tenantId)
                .eq(ExtPayOrder::getStatus, PayOrderState.WAITING.name())
                .set(ExtPayOrder::getStatus, PayOrderState.CLOSED.name())
                .set(ExtPayOrder::getCloseTime, LocalDateTime.now(clock))
                .set(ExtPayOrder::getCloseReason, safeReason);
        orderMapper.update(null, wrapper);
    }

    private PayOrderCredentialSnapshot invokeChannelCreateOrder(
            PayUnifiedOrderCommand command,
            ExtPayOrder order,
            PayMerchantPublicConfig pub,
            String logicalKey
    ) {
        if (command.channel() == PayChannelType.MOCK) {
            return mockExecutor.createOrder(order, pub);
        }
        PayTemplate payTemplate = requirePayTemplate();
        UnifiedPayRequest req = new UnifiedPayRequest();
        req.setChannel(toSdkChannel(command.channel()));
        req.setTradeType(toSdkTradeType(command.tradeScene()));
        req.setMerchantKey(logicalKey);
        if (command.channel() == PayChannelType.WECHAT_PAY
                && command.tradeScene() == PayTradeScene.APP
                && pub != null
                && StringUtils.hasText(pub.getAppPayAppId())) {
            req.setAppId(pub.getAppPayAppId().trim());
        }
        req.setOutTradeNo(order.getPayOrderNo());
        req.setSubject(order.getSubject());
        req.setDescription(order.getDescription());
        req.setAmount(order.getTotalAmount());
        req.setCurrency("CNY");
        req.setNotifyUrl(order.getNotifyUrl());
        req.setReturnUrl(PayLogicalKeySupport.trimToNull(command.returnUrl()));
        req.setOpenid(PayLogicalKeySupport.trimToNull(command.openid()));
        req.setBuyerId(PayLogicalKeySupport.trimToNull(command.buyerId()));
        req.setAttach(order.getAttach());
        if (order.getExpireTime() != null) {
            if (command.channel() == PayChannelType.ALIPAY) {
                req.setTimeExpire(order.getExpireTime().format(ALIPAY_TIME_EXPIRE));
            } else {
                OffsetDateTime odt = order.getExpireTime().atZone(clock.getZone()).toOffsetDateTime();
                req.setTimeExpire(odt.format(RFC3339));
            }
        }

        PayResponse resp = payTemplate.pay(req);
        if (resp == null || !resp.isSuccess()) {
            String desc = resp != null && StringUtils.hasText(resp.getTradeStateDesc())
                    ? resp.getTradeStateDesc()
                    : "渠道未返回成功下单状态";
            throw new BusinessException(ExtPayResultCode.PAY_CHANNEL_CALL_FAILED, desc);
        }
        return PayOrderCredentialSnapshot.builder()
                .qrCode(resp.getQrCode())
                .payUrl(resp.getPayUrl())
                .formHtml(resp.getFormHtml())
                .orderString(resp.getOrderString())
                .prepayId(resp.getPrepayId())
                .jsapiParamsJson(resp.getWechatJsapi() != null ? JsonUtil.toJsonString(resp.getWechatJsapi()) : null)
                .appParamsJson(resp.getWechatApp() != null ? JsonUtil.toJsonString(resp.getWechatApp()) : null)
                .build();
    }

    private void syncOrderFromChannelOutsideTx(Long tenantId, ExtPayOrder order) {
        PayResponse queried = invokeChannelQueryOrderOutsideTx(tenantId, order);
        if (queried == null || queried.getTradeState() == null) {
            return;
        }
        if (queried.getTradeState() == PayTradeState.SUCCESS) {
            settlementService.settlePaymentSuccess(
                    tenantId, order.getPayOrderNo(), queried.getAmount(),
                    queried.getTransactionId(), null, LocalDateTime.now(clock));
        } else if (queried.getTradeState() == PayTradeState.CLOSED
                || queried.getTradeState() == PayTradeState.REVOKED) {
            settlementService.settleOrderClosed(
                    tenantId, order.getPayOrderNo(), PayOrderState.CLOSED,
                    queried.getTradeStateDesc(), LocalDateTime.now(clock));
        }
    }

    private PayResponse invokeChannelQueryOrderOutsideTx(Long tenantId, ExtPayOrder order) {
        PayChannelType channelType = PayLogicalKeySupport.parseChannelTypeStrict(order.getChannelType());
        if (channelType == PayChannelType.MOCK) {
            PayResponse resp = new PayResponse();
            resp.setTradeState(mockExecutor.queryOrder(order));
            resp.setAmount(order.getTotalAmount());
            resp.setOutTradeNo(order.getPayOrderNo());
            resp.setTransactionId(order.getChannelTradeNo());
            resp.setSuccess(true);
            return resp;
        }
        PayTemplate payTemplate = requirePayTemplate();
        UnifiedQueryRequest req = new UnifiedQueryRequest();
        req.setChannel(toSdkChannel(channelType));
        req.setMerchantKey(PayLogicalKeySupport.buildLogicalKey(tenantId, order.getMerchantCode()));
        req.setOutTradeNo(order.getPayOrderNo());
        req.setTransactionId(order.getChannelTradeNo());
        return payTemplate.queryOrder(req);
    }

    private void invokeChannelCloseOrderOutsideTx(Long tenantId, ExtPayOrder order) {
        PayChannelType channelType = PayLogicalKeySupport.parseChannelTypeStrict(order.getChannelType());
        if (channelType == PayChannelType.MOCK) {
            mockExecutor.closeOrder(order);
            return;
        }
        try {
            PayTemplate payTemplate = requirePayTemplate();
            UnifiedCloseRequest req = new UnifiedCloseRequest();
            req.setChannel(toSdkChannel(channelType));
            req.setMerchantKey(PayLogicalKeySupport.buildLogicalKey(tenantId, order.getMerchantCode()));
            req.setOutTradeNo(order.getPayOrderNo());
            payTemplate.closeOrder(req);
        } catch (PayException ex) {
            log.warn("渠道关单返回异常（可能渠道侧已关闭），继续收敛本地终态: payOrderNo={}, error={}",
                    order.getPayOrderNo(), ex.getMessage());
        }
    }

    private void syncRefundFromChannelOutsideTx(Long tenantId, ExtPayRefund refund) {
        PayChannelType channelType = PayLogicalKeySupport.parseChannelTypeStrict(refund.getChannelType());
        if (channelType == PayChannelType.MOCK) {
            return;
        }
        ExtPayOrder order = requireOrderByNo(tenantId, refund.getPayOrderNo());
        PayTemplate payTemplate = requirePayTemplate();
        UnifiedRefundQueryRequest req = new UnifiedRefundQueryRequest();
        req.setChannel(toSdkChannel(channelType));
        req.setMerchantKey(PayLogicalKeySupport.buildLogicalKey(tenantId, order.getMerchantCode()));
        req.setOutTradeNo(order.getPayOrderNo());
        req.setOutRefundNo(refund.getRefundNo());
        req.setTransactionId(order.getChannelTradeNo());
        PayRefundResponse resp = payTemplate.queryRefund(req);
        if (resp == null || resp.getRefundState() == null) {
            return;
        }
        io.github.atengk.boot.pay.enums.PayRefundState sdkState = resp.getRefundState();
        if (sdkState == io.github.atengk.boot.pay.enums.PayRefundState.SUCCESS) {
            settlementService.settleRefundSuccess(
                    tenantId, order.getPayOrderNo(), refund.getRefundNo(),
                    resp.getRefundAmount() != null ? resp.getRefundAmount() : refund.getRefundAmount(),
                    resp.getRefundId(), resp.getUserReceivedAccount(),
                    PayNoGenerator.parseChannelTime(resp.getSuccessTime(), clock));
        } else if (sdkState == io.github.atengk.boot.pay.enums.PayRefundState.CLOSED
                || sdkState == io.github.atengk.boot.pay.enums.PayRefundState.ABNORMAL) {
            settlementService.settleRefundFailed(tenantId, refund.getRefundNo(),
                    resp.getRefundStateDesc() != null ? resp.getRefundStateDesc() : sdkState.getDescription());
        }
    }

    private ExtPayMerchant resolveMerchantForNewOrder(Long tenantId, PayChannelType channel, String merchantCode) {
        String code = PayLogicalKeySupport.trimToNull(merchantCode);
        ExtPayMerchant merchant;
        if (code != null) {
            merchant = merchantMapper.selectOne(Wrappers.<ExtPayMerchant>lambdaQuery()
                    .eq(ExtPayMerchant::getTenantId, tenantId)
                    .eq(ExtPayMerchant::getMerchantCode, code)
                    .last("LIMIT 1"));
            if (merchant == null || !channel.name().equals(merchant.getChannelType())) {
                throw new BusinessException(ExtPayResultCode.PAY_MERCHANT_NOT_FOUND);
            }
        } else {
            merchant = merchantMapper.selectOne(Wrappers.<ExtPayMerchant>lambdaQuery()
                    .eq(ExtPayMerchant::getTenantId, tenantId)
                    .eq(ExtPayMerchant::getChannelType, channel.name())
                    .eq(ExtPayMerchant::getStatus, 0)
                    .eq(ExtPayMerchant::getIsDefault, 1)
                    .last("LIMIT 1"));
            if (merchant == null) {
                throw new BusinessException(ExtPayResultCode.PAY_MERCHANT_NOT_FOUND);
            }
        }
        if (!Integer.valueOf(0).equals(merchant.getStatus())) {
            throw new BusinessException(ExtPayResultCode.PAY_MERCHANT_DISABLED);
        }
        return merchant;
    }

    private ExtPayOrder requireOrderByNo(Long tenantId, String payOrderNo) {
        ExtPayOrder order = orderMapper.selectOne(Wrappers.<ExtPayOrder>lambdaQuery()
                .eq(ExtPayOrder::getTenantId, tenantId)
                .eq(ExtPayOrder::getPayOrderNo, payOrderNo)
                .last("LIMIT 1"));
        if (order == null) {
            throw new BusinessException(ExtPayResultCode.PAY_ORDER_NOT_FOUND);
        }
        return order;
    }

    private ExtPayRefund requireRefundByNo(Long tenantId, String refundNo) {
        ExtPayRefund refund = refundMapper.selectOne(Wrappers.<ExtPayRefund>lambdaQuery()
                .eq(ExtPayRefund::getTenantId, tenantId)
                .eq(ExtPayRefund::getRefundNo, refundNo)
                .last("LIMIT 1"));
        if (refund == null) {
            throw new BusinessException(ExtPayResultCode.PAY_REFUND_NOT_FOUND);
        }
        return refund;
    }

    private int resolveExpireMinutes(Integer commandMinutes, PayMerchantPublicConfig pub) {
        int raw = commandMinutes != null ? commandMinutes
                : (pub.getDefaultExpireMinutes() != null ? pub.getDefaultExpireMinutes() : properties.getDefaultExpireMinutes());
        return Math.min(1440, Math.max(5, raw));
    }

    private boolean isMockChannelAllowed() {
        return !PayLogicalKeySupport.isProductionProfile(environment)
                || (properties != null && properties.isAllowMockInProd());
    }

    private void assertMockAllowedIfNeeded(PayChannelType channel) {
        if (channel == PayChannelType.MOCK && !isMockChannelAllowed()) {
            throw new BusinessException(ExtPayResultCode.PAY_MOCK_FORBIDDEN_IN_PROD);
        }
    }

    private static void addIfAvailableChannel(
            Set<PayChannelType> target,
            ExtPayMerchant merchant,
            boolean mockAllowed
    ) {
        if (merchant == null || !StringUtils.hasText(merchant.getChannelType())) {
            return;
        }
        try {
            PayChannelType parsed = PayChannelType.valueOf(merchant.getChannelType().trim().toUpperCase(Locale.ROOT));
            if (parsed == PayChannelType.MOCK && !mockAllowed) {
                return;
            }
            target.add(parsed);
        } catch (IllegalArgumentException ignored) {
            // 忽略历史未知渠道脏数据，避免阻塞正常收银台探测
        }
    }

    private PayTemplate requirePayTemplate() {
        PayTemplate payTemplate = payTemplateProvider != null ? payTemplateProvider.getIfAvailable() : null;
        if (payTemplate == null) {
            throw new BusinessException(ExtPayResultCode.PAY_CHANNEL_CALL_FAILED, "支付渠道模板尚未装配");
        }
        return payTemplate;
    }

    private Long resolveEffectiveTenantId(Long explicitTenantId) {
        if (explicitTenantId != null) {
            return explicitTenantId;
        }
        SolidTenantProperties tenantProps = tenantPropertiesProvider != null
                ? tenantPropertiesProvider.getIfAvailable()
                : null;
        if (tenantProps == null || !tenantProps.isEnabled()) {
            return SolidConstants.PLATFORM_TENANT_ID;
        }
        Long current = TenantContextHolder.getTenantIdAsLong();
        return current != null ? current : SolidConstants.PLATFORM_TENANT_ID;
    }

    private static PayChannel toSdkChannel(PayChannelType channel) {
        return switch (channel) {
            case WECHAT_PAY -> PayChannel.WECHAT_PAY;
            case ALIPAY -> PayChannel.ALIPAY;
            case MOCK -> throw new BusinessException(ExtPayResultCode.PAY_CHANNEL_CALL_FAILED, "MOCK 通道不应路由至真实 SDK");
        };
    }

    private static PayTradeType toSdkTradeType(PayTradeScene scene) {
        return switch (scene) {
            case NATIVE -> PayTradeType.NATIVE;
            case JSAPI -> PayTradeType.JSAPI;
            case H5 -> PayTradeType.H5;
            case APP -> PayTradeType.APP;
            case PC_PAGE -> PayTradeType.PAGE;
        };
    }

    private static PayUnifiedOrderResult toUnifiedOrderResult(ExtPayOrder order, PayOrderCredentialSnapshot snapshot) {
        return new PayUnifiedOrderResult(
                true,
                order.getPayOrderNo(),
                PayLogicalKeySupport.parseChannelTypeStrict(order.getChannelType()),
                PayTradeScene.valueOf(order.getTradeScene()),
                order.getMerchantCode(),
                PayOrderState.valueOf(order.getStatus()),
                order.getTotalAmount(),
                snapshot != null ? snapshot.getQrCode() : null,
                snapshot != null ? snapshot.getPayUrl() : null,
                snapshot != null ? snapshot.getFormHtml() : null,
                snapshot != null ? snapshot.getOrderString() : null,
                snapshot != null ? snapshot.getPrepayId() : null,
                snapshot != null ? snapshot.getJsapiParamsJson() : null,
                snapshot != null ? snapshot.getAppParamsJson() : null,
                order.getExpireTime()
        );
    }

    private static PayOrderDetailResult toOrderDetailResult(ExtPayOrder order) {
        return new PayOrderDetailResult(
                true,
                order.getPayOrderNo(),
                order.getBizType(),
                order.getBizOrderNo(),
                PayLogicalKeySupport.parseChannelTypeStrict(order.getChannelType()),
                PayTradeScene.valueOf(order.getTradeScene()),
                order.getMerchantCode(),
                PayOrderState.valueOf(order.getStatus()),
                PayOrderRefundState.valueOf(order.getRefundStatus()),
                order.getTotalAmount(),
                order.getPaidAmount(),
                order.getRefundedAmount(),
                order.getChannelTradeNo(),
                order.getAttach(),
                order.getPayTime(),
                order.getExpireTime(),
                order.getCloseTime()
        );
    }

    private static PayRefundResult toRefundResult(ExtPayRefund refund) {
        return new PayRefundResult(
                true,
                refund.getRefundNo(),
                refund.getPayOrderNo(),
                PayRefundState.valueOf(refund.getStatus()),
                refund.getRefundAmount(),
                refund.getChannelRefundNo(),
                refund.getFailReason(),
                refund.getRefundTime()
        );
    }

    private static String extractSafeErrorMessage(Exception ex) {
        String msg = ex.getMessage();
        if (!StringUtils.hasText(msg)) {
            return ex.getClass().getSimpleName();
        }
        String trimmed = msg.trim();
        return trimmed.length() <= 240 ? trimmed : trimmed.substring(0, 240);
    }

    private record PreCreateOrderOutcome(
            ExtPayOrder order,
            ExtPayMerchant merchant,
            PayUnifiedOrderResult idempotentResult
    ) {
    }

    private record PreCreateRefundOutcome(
            ExtPayOrder order,
            ExtPayRefund refund,
            PayRefundResult idempotentResult
    ) {
    }
}
