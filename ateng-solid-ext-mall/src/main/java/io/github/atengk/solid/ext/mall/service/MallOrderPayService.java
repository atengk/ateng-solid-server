package io.github.atengk.solid.ext.mall.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.common.spi.pay.PayChannelType;
import io.github.atengk.solid.common.spi.pay.PayGatewayService;
import io.github.atengk.solid.common.spi.pay.PayMockConfirmCommand;
import io.github.atengk.solid.common.spi.pay.PayMockConfirmResult;
import io.github.atengk.solid.common.spi.pay.PayOrderDetailResult;
import io.github.atengk.solid.common.spi.pay.PayOrderQueryCommand;
import io.github.atengk.solid.common.spi.pay.PayOrderState;
import io.github.atengk.solid.common.spi.pay.PayTradeScene;
import io.github.atengk.solid.common.spi.pay.PayUnifiedOrderCommand;
import io.github.atengk.solid.common.spi.pay.PayUnifiedOrderResult;
import io.github.atengk.solid.ext.mall.entity.ExtMallOrder;
import io.github.atengk.solid.ext.mall.entity.ExtMallOrderItem;
import io.github.atengk.solid.ext.mall.enums.ExtMallResultCode;
import io.github.atengk.solid.ext.mall.enums.MallOrderStatus;
import io.github.atengk.solid.ext.mall.mapper.ExtMallOrderItemMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallOrderMapper;
import io.github.atengk.solid.ext.mall.properties.SolidExtMallProperties;
import io.github.atengk.solid.ext.mall.request.MallOrderMockPayRequest;
import io.github.atengk.solid.ext.mall.request.MallOrderPayRequest;
import io.github.atengk.solid.ext.mall.support.MallLockSupport;
import io.github.atengk.solid.ext.mall.support.MallTenantGuardSupport;
import io.github.atengk.solid.ext.mall.vo.MallMockPayResultVO;
import io.github.atengk.solid.ext.member.api.dto.MemberIdentityDTO;
import io.github.atengk.solid.ext.member.api.service.RemoteMemberService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * C 端订单支付发起、渠道切换先查后关与受控 {@code mock-pay} 编排服务。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@RequiredArgsConstructor
public class MallOrderPayService {

    private static final String CHANNEL_WECHAT_MP = "WECHAT_MP";

    private final ExtMallOrderMapper orderMapper;
    private final ExtMallOrderItemMapper orderItemMapper;
    private final MallTenantGuardSupport tenantGuardSupport;
    private final MallLockSupport lockSupport;
    private final MallOrderLifecycleService lifecycleService;
    private final ObjectProvider<RemoteMemberService> remoteMemberServiceProvider;
    private final SolidExtMallProperties properties;

    /**
     * 发起或重拉订单支付（默认 {@code merchantCode = null} 交 {@code ext-pay} 路由默认商户；
     * 换渠道时事务外先查关旧支付单防并发重付）。
     *
     * @param tenantId    所属租户主键
     * @param memberId    当前会员主键
     * @param orderNo     商城订单号
     * @param request     支付参数
     * @param headerAppId 可选请求头 {@code X-Mp-App-Id}
     * @param clientIp    客户端 IP
     * @return 统一支付调起凭据
     */
    public PayUnifiedOrderResult initiatePay(
            long tenantId,
            long memberId,
            String orderNo,
            MallOrderPayRequest request,
            String headerAppId,
            String clientIp
    ) {
        tenantGuardSupport.assertTenantAvailableAndDoublePackageGranted(tenantId);
        PayGatewayService gateway = lifecycleService.requirePayGateway();
        PayChannelType channel = parseChannel(request.getChannel());
        PayTradeScene tradeScene = parseTradeScene(request.getTradeScene(), channel);
        String openid = resolveOpenIdIfNeeded(tenantId, memberId, channel, tradeScene, headerAppId, request.getAppId());

        return lockSupport.executeWithOrderLock(orderNo, () ->
                initiatePayWithinLock(tenantId, memberId, orderNo, channel, tradeScene, openid, request.getReturnUrl(), clientIp, gateway)
        );
    }

    /**
     * 非生产环境受控模拟确认支付（经 {@link PayGatewayService#confirmMockPayment} 穿透真实 HMAC 回调与结算闭环）。
     *
     * @param tenantId 所属租户主键
     * @param memberId 当前会员主键
     * @param orderNo  商城订单号
     * @param request  模拟支付请求（可选备注）
     * @param clientIp 客户端 IP
     * @return 模拟确认结果视图
     */
    public MallMockPayResultVO confirmMockPay(
            long tenantId,
            long memberId,
            String orderNo,
            MallOrderMockPayRequest request,
            String clientIp
    ) {
        tenantGuardSupport.assertTenantAvailableAndDoublePackageGranted(tenantId);
        if (!lifecycleService.isMockPayAllowed()) {
            throw new BusinessException(ExtMallResultCode.MOCK_PAY_DISABLED);
        }
        PayGatewayService gateway = lifecycleService.requirePayGateway();
        String reason = request != null && StringUtils.hasText(request.getReason())
                ? request.getReason().trim()
                : "商城模拟确认支付";

        return lockSupport.executeWithOrderLock(orderNo, () -> {
            ExtMallOrder order = requireOwnOrder(tenantId, memberId, orderNo);
            if (!MallOrderStatus.PENDING_PAY.getCode().equals(order.getStatus())) {
                throw new BusinessException(ExtMallResultCode.ORDER_STATE_NOT_ALLOWED);
            }
            if (isExpired(order)) {
                closeExpiredOrThrowPaid(tenantId, orderNo);
            }
            String payOrderNo = order.getPayOrderNo();
            if (!StringUtils.hasText(payOrderNo) || !PayChannelType.MOCK.name().equals(order.getPayChannel())) {
                PayUnifiedOrderResult unified = initiatePayWithinLock(
                        tenantId, memberId, orderNo, PayChannelType.MOCK, PayTradeScene.H5, null, null, clientIp, gateway
                );
                payOrderNo = unified.payOrderNo();
            }
            PayMockConfirmResult confirmResult = gateway.confirmMockPayment(
                    new PayMockConfirmCommand(tenantId, payOrderNo, reason)
            );
            if (confirmResult == null || !confirmResult.available()) {
                throw new BusinessException(ExtMallResultCode.PAY_SERVICE_UNAVAILABLE);
            }
            ExtMallOrder latest = requireOwnOrder(tenantId, memberId, orderNo);
            return MallMockPayResultVO.builder()
                    .orderNo(orderNo)
                    .payOrderNo(payOrderNo)
                    .confirmed(confirmResult.confirmed())
                    .orderStatus(latest.getStatus())
                    .payStatus(confirmResult.status())
                    .message(confirmResult.message())
                    .build();
        });
    }

    private PayUnifiedOrderResult initiatePayWithinLock(
            long tenantId,
            long memberId,
            String orderNo,
            PayChannelType channel,
            PayTradeScene tradeScene,
            String openid,
            String returnUrl,
            String clientIp,
            PayGatewayService gateway
    ) {
        ExtMallOrder order = requireOwnOrder(tenantId, memberId, orderNo);
        if (!MallOrderStatus.PENDING_PAY.getCode().equals(order.getStatus())) {
            throw new BusinessException(ExtMallResultCode.ORDER_STATE_NOT_ALLOWED);
        }
        LocalDateTime now = LocalDateTime.now();
        if (order.getExpireTime() == null || !now.isBefore(order.getExpireTime())) {
            closeExpiredOrThrowPaid(tenantId, orderNo);
        }
        long remainingSeconds = Math.max(1L, Duration.between(now, order.getExpireTime()).getSeconds());
        int expireMinutes = (int) Math.max(5L, (remainingSeconds + 59L) / 60L);

        String idempotencyKey = orderNo + ":" + channel.name() + ":" + tradeScene.name();
        if (StringUtils.hasText(order.getPayOrderNo())) {
            boolean switchingChannel = !channel.name().equalsIgnoreCase(order.getPayChannel());
            if (switchingChannel) {
                idempotencyKey = closeExistingAndBuildFreshIdempotencyKey(
                        tenantId, order.getPayOrderNo(), orderNo, channel, tradeScene, "买家切换支付渠道"
                );
            } else {
                // 同渠道重拉先做本地只读查单，避免误复用跨场景（如 JSAPI -> APP）或已关闭的旧支付单
                PayOrderDetailResult existingPay = gateway.queryOrder(
                        new PayOrderQueryCommand(tenantId, order.getPayOrderNo(), false)
                );
                boolean canReuseExisting = existingPay != null
                        && existingPay.available()
                        && existingPay.status() == PayOrderState.WAITING
                        && (existingPay.channel() == null || existingPay.channel() == channel)
                        && existingPay.tradeScene() == tradeScene;
                if (!canReuseExisting) {
                    String closeReason = (existingPay != null
                            && existingPay.available()
                            && existingPay.status() == PayOrderState.WAITING
                            && existingPay.tradeScene() != tradeScene)
                            ? "买家切换支付场景"
                            : "重建商城支付单";
                    idempotencyKey = closeExistingAndBuildFreshIdempotencyKey(
                            tenantId, order.getPayOrderNo(), orderNo, channel, tradeScene, closeReason
                    );
                }
            }
        }

        String subject = buildOrderSubject(tenantId, order.getId(), orderNo);
        String merchantCode = properties != null && StringUtils.hasText(properties.getPayMerchantCode())
                ? properties.getPayMerchantCode().trim()
                : null;
        PayUnifiedOrderResult result = gateway.unifiedPay(new PayUnifiedOrderCommand(
                tenantId,
                channel,
                tradeScene,
                merchantCode,
                MallOrderLifecycleService.PAY_BIZ_TYPE,
                orderNo,
                idempotencyKey,
                subject,
                subject,
                order.getPayAmount(),
                clientIp,
                openid,
                null,
                trimToNull(returnUrl),
                orderNo,
                expireMinutes
        ));
        if (result == null || !result.available()) {
            throw new BusinessException(ExtMallResultCode.PAY_SERVICE_UNAVAILABLE);
        }
        TenantContextHolder.runWithTenant(tenantId, () -> orderMapper.update(
                null,
                Wrappers.<ExtMallOrder>lambdaUpdate()
                        .eq(ExtMallOrder::getTenantId, tenantId)
                        .eq(ExtMallOrder::getId, order.getId())
                        .eq(ExtMallOrder::getStatus, MallOrderStatus.PENDING_PAY.getCode())
                        .set(ExtMallOrder::getPayOrderNo, result.payOrderNo())
                        .set(ExtMallOrder::getPayChannel, channel.name())
        ));
        return result;
    }

    private String closeExistingAndBuildFreshIdempotencyKey(
            long tenantId,
            String payOrderNo,
            String orderNo,
            PayChannelType channel,
            PayTradeScene tradeScene,
            String closeReason
    ) {
        boolean safe = lifecycleService.queryAndClosePayOrderSafely(tenantId, payOrderNo, orderNo, closeReason);
        if (!safe) {
            throw new BusinessException(ExtMallResultCode.ORDER_STATE_NOT_ALLOWED, "订单已支付成功，无需重新发起支付");
        }
        return orderNo + ":" + channel.name() + ":" + tradeScene.name() + ":" + IdWorker.getIdStr();
    }

    private void closeExpiredOrThrowPaid(long tenantId, String orderNo) {
        // 已持有订单互斥锁：直接调用先查关内部方法避免重入等待
        ExtMallOrder order = TenantContextHolder.runWithTenant(tenantId, () -> orderMapper.selectOne(
                Wrappers.<ExtMallOrder>lambdaQuery()
                        .eq(ExtMallOrder::getTenantId, tenantId)
                        .eq(ExtMallOrder::getOrderNo, orderNo)
        ));
        if (order != null && MallOrderStatus.PENDING_PAY.getCode().equals(order.getStatus())) {
            boolean safe = lifecycleService.queryAndClosePayOrderSafely(
                    tenantId, order.getPayOrderNo(), orderNo, "支付超时自动关闭"
            );
            if (!safe) {
                throw new BusinessException(ExtMallResultCode.ORDER_STATE_NOT_ALLOWED, "订单已支付成功");
            }
            int closed = TenantContextHolder.runWithTenant(tenantId, () -> orderMapper.update(
                    null,
                    Wrappers.<ExtMallOrder>lambdaUpdate()
                            .eq(ExtMallOrder::getTenantId, tenantId)
                            .eq(ExtMallOrder::getId, order.getId())
                            .eq(ExtMallOrder::getStatus, MallOrderStatus.PENDING_PAY.getCode())
                            .set(ExtMallOrder::getStatus, MallOrderStatus.CLOSED.getCode())
                            .set(ExtMallOrder::getCloseTime, LocalDateTime.now())
                            .set(ExtMallOrder::getCloseReason, "支付超时自动关闭")
            ));
            if (closed > 0) {
                TenantContextHolder.runWithTenant(tenantId, () ->
                        lifecycleService.restoreStockForOrder(tenantId, order.getId())
                );
            }
        }
        throw new BusinessException(ExtMallResultCode.ORDER_EXPIRED);
    }

    private String resolveOpenIdIfNeeded(
            long tenantId,
            long memberId,
            PayChannelType channel,
            PayTradeScene tradeScene,
            String headerAppId,
            String bodyAppId
    ) {
        if (channel != PayChannelType.WECHAT_PAY || tradeScene != PayTradeScene.JSAPI) {
            return null;
        }
        RemoteMemberService memberService = remoteMemberServiceProvider != null
                ? remoteMemberServiceProvider.getIfAvailable()
                : null;
        if (memberService == null) {
            throw new BusinessException(ExtMallResultCode.PAY_OPENID_REQUIRED);
        }
        String effectiveAppId = firstNonBlank(headerAppId, bodyAppId);
        if (StringUtils.hasText(effectiveAppId)) {
            String openId = memberService.findMemberOpenId(tenantId, memberId, CHANNEL_WECHAT_MP, effectiveAppId);
            if (StringUtils.hasText(openId)) {
                return openId.trim();
            }
        }
        List<MemberIdentityDTO> identities = memberService.listMemberIdentities(tenantId, memberId);
        if (!CollectionUtils.isEmpty(identities)) {
            String fallback = identities.stream()
                    .filter(i -> i != null
                            && CHANNEL_WECHAT_MP.equalsIgnoreCase(i.getChannelType())
                            && StringUtils.hasText(i.getOpenId()))
                    .max(Comparator.comparing(
                            MemberIdentityDTO::getLastLoginTime,
                            Comparator.nullsFirst(LocalDateTime::compareTo)
                    ))
                    .map(MemberIdentityDTO::getOpenId)
                    .orElse(null);
            if (StringUtils.hasText(fallback)) {
                return fallback.trim();
            }
        }
        throw new BusinessException(ExtMallResultCode.PAY_OPENID_REQUIRED);
    }

    private String buildOrderSubject(long tenantId, Long orderId, String orderNo) {
        ExtMallOrderItem firstItem = TenantContextHolder.runWithTenant(tenantId, () -> orderItemMapper.selectOne(
                Wrappers.<ExtMallOrderItem>lambdaQuery()
                        .select(ExtMallOrderItem::getSpuName)
                        .eq(ExtMallOrderItem::getTenantId, tenantId)
                        .eq(ExtMallOrderItem::getOrderId, orderId)
                        .orderByAsc(ExtMallOrderItem::getId)
                        .last("LIMIT 1")
        ));
        if (firstItem != null && StringUtils.hasText(firstItem.getSpuName())) {
            String name = firstItem.getSpuName().trim();
            return name.length() > 40 ? name.substring(0, 40) : name;
        }
        return "商城订单 " + orderNo;
    }

    private ExtMallOrder requireOwnOrder(long tenantId, long memberId, String orderNo) {
        ExtMallOrder order = TenantContextHolder.runWithTenant(tenantId, () -> orderMapper.selectOne(
                Wrappers.<ExtMallOrder>lambdaQuery()
                        .eq(ExtMallOrder::getTenantId, tenantId)
                        .eq(ExtMallOrder::getMemberId, memberId)
                        .eq(ExtMallOrder::getOrderNo, orderNo)
        ));
        if (order == null) {
            throw new BusinessException(ExtMallResultCode.ORDER_NOT_FOUND);
        }
        return order;
    }

    private static PayChannelType parseChannel(String raw) {
        if (!StringUtils.hasText(raw)) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "支付渠道不能为空");
        }
        try {
            return PayChannelType.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "不支持的支付渠道: " + raw);
        }
    }

    private static PayTradeScene parseTradeScene(String raw, PayChannelType channel) {
        if (!StringUtils.hasText(raw)) {
            return channel == PayChannelType.WECHAT_PAY ? PayTradeScene.JSAPI : PayTradeScene.H5;
        }
        try {
            return PayTradeScene.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "不支持的交易场景: " + raw);
        }
    }

    private static boolean isExpired(ExtMallOrder order) {
        return order.getExpireTime() == null || !LocalDateTime.now().isBefore(order.getExpireTime());
    }

    private static String firstNonBlank(String first, String second) {
        if (StringUtils.hasText(first)) {
            return first.trim();
        }
        return StringUtils.hasText(second) ? second.trim() : null;
    }

    private static String trimToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }
}
