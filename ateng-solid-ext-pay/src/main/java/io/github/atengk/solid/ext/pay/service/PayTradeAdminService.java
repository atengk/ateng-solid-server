package io.github.atengk.solid.ext.pay.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.pay.PayOrderCloseCommand;
import io.github.atengk.solid.common.spi.pay.PayOrderQueryCommand;
import io.github.atengk.solid.common.spi.pay.PayRefundCommand;
import io.github.atengk.solid.common.spi.pay.PayRefundQueryCommand;
import io.github.atengk.solid.common.spi.pay.PayRefundResult;
import io.github.atengk.solid.ext.pay.entity.ExtPayOrder;
import io.github.atengk.solid.ext.pay.entity.ExtPayRefund;
import io.github.atengk.solid.ext.pay.enums.ExtPayResultCode;
import io.github.atengk.solid.ext.pay.mapper.ExtPayOrderMapper;
import io.github.atengk.solid.ext.pay.mapper.ExtPayRefundMapper;
import io.github.atengk.solid.ext.pay.request.PayOrderCloseRequest;
import io.github.atengk.solid.ext.pay.request.PayOrderPageQuery;
import io.github.atengk.solid.ext.pay.request.PayRefundCreateRequest;
import io.github.atengk.solid.ext.pay.request.PayRefundPageQuery;
import io.github.atengk.solid.ext.pay.support.PayLogicalKeySupport;
import io.github.atengk.solid.ext.pay.vo.PayOrderDetailVO;
import io.github.atengk.solid.ext.pay.vo.PayOrderPageItemVO;
import io.github.atengk.solid.ext.pay.vo.PayRefundItemVO;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collections;
import java.util.List;

/**
 * 支付订单与退款单管理端查询与人工运维动作编排服务。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RequiredArgsConstructor
public class PayTradeAdminService {

    private final ExtPayOrderMapper orderMapper;
    private final ExtPayRefundMapper refundMapper;
    private final PayGatewayServiceImpl payGatewayService;
    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;

    public PageResult<PayOrderPageItemVO> pageOrders(PayOrderPageQuery query) {
        Long tenantId = resolveEffectiveTenantId();
        PayOrderPageQuery safeQuery = query != null ? query : new PayOrderPageQuery();
        long current = Math.max(1L, safeQuery.getCurrent());
        long size = Math.min(100L, Math.max(1L, safeQuery.getSize()));

        LambdaQueryWrapper<ExtPayOrder> wrapper = Wrappers.lambdaQuery();
        wrapper.eq(ExtPayOrder::getTenantId, tenantId);
        PayLogicalKeySupport.applyContainsLike(wrapper, ExtPayOrder::getPayOrderNo, safeQuery.getPayOrderNo());
        PayLogicalKeySupport.applyContainsLike(wrapper, ExtPayOrder::getBizOrderNo, safeQuery.getBizOrderNo());
        PayLogicalKeySupport.applyContainsLike(wrapper, ExtPayOrder::getMerchantCode, safeQuery.getMerchantCode());
        eqIfHasText(wrapper, ExtPayOrder::getBizType, safeQuery.getBizType());
        eqIfHasText(wrapper, ExtPayOrder::getChannelType, safeQuery.getChannelType());
        eqIfHasText(wrapper, ExtPayOrder::getStatus, safeQuery.getStatus());
        eqIfHasText(wrapper, ExtPayOrder::getRefundStatus, safeQuery.getRefundStatus());
        if (safeQuery.getMerchantId() != null) {
            wrapper.eq(ExtPayOrder::getMerchantId, safeQuery.getMerchantId());
        }
        if (safeQuery.getIsSandboxTest() != null) {
            wrapper.eq(ExtPayOrder::getIsSandboxTest, safeQuery.getIsSandboxTest());
        }
        if (safeQuery.getCreateTimeStart() != null) {
            wrapper.ge(ExtPayOrder::getCreateTime, safeQuery.getCreateTimeStart());
        }
        if (safeQuery.getCreateTimeEnd() != null) {
            wrapper.le(ExtPayOrder::getCreateTime, safeQuery.getCreateTimeEnd());
        }
        wrapper.orderByDesc(ExtPayOrder::getCreateTime).orderByDesc(ExtPayOrder::getId);

        Page<ExtPayOrder> page = orderMapper.selectPage(new Page<>(current, size), wrapper);
        if (CollectionUtils.isEmpty(page.getRecords())) {
            return PageResult.empty(current, size);
        }
        return PayLogicalKeySupport.toPageResult(page, PayTradeAdminService::toOrderPageItemVO);
    }

    public PayOrderDetailVO getOrderDetail(Long id) {
        Long tenantId = resolveEffectiveTenantId();
        ExtPayOrder order = requireOrderById(tenantId, id);
        return buildOrderDetailVO(tenantId, order);
    }

    public PayOrderDetailVO syncOrder(Long id) {
        Long tenantId = resolveEffectiveTenantId();
        ExtPayOrder order = requireOrderById(tenantId, id);
        payGatewayService.queryOrder(new PayOrderQueryCommand(tenantId, order.getPayOrderNo(), true));
        return buildOrderDetailVO(tenantId, requireOrderById(tenantId, id));
    }

    public PayOrderDetailVO closeOrder(Long id, PayOrderCloseRequest request) {
        Long tenantId = resolveEffectiveTenantId();
        ExtPayOrder order = requireOrderById(tenantId, id);
        String reason = request != null ? request.getReason() : null;
        payGatewayService.closeOrder(new PayOrderCloseCommand(tenantId, order.getPayOrderNo(), reason));
        return buildOrderDetailVO(tenantId, requireOrderById(tenantId, id));
    }

    public PageResult<PayRefundItemVO> pageRefunds(PayRefundPageQuery query) {
        Long tenantId = resolveEffectiveTenantId();
        PayRefundPageQuery safeQuery = query != null ? query : new PayRefundPageQuery();
        long current = Math.max(1L, safeQuery.getCurrent());
        long size = Math.min(100L, Math.max(1L, safeQuery.getSize()));

        LambdaQueryWrapper<ExtPayRefund> wrapper = Wrappers.lambdaQuery();
        wrapper.eq(ExtPayRefund::getTenantId, tenantId);
        PayLogicalKeySupport.applyContainsLike(wrapper, ExtPayRefund::getRefundNo, safeQuery.getRefundNo());
        PayLogicalKeySupport.applyContainsLike(wrapper, ExtPayRefund::getPayOrderNo, safeQuery.getPayOrderNo());
        PayLogicalKeySupport.applyContainsLike(wrapper, ExtPayRefund::getOutRefundBizNo, safeQuery.getOutRefundBizNo());
        eqIfHasText(wrapper, ExtPayRefund::getChannelType, safeQuery.getChannelType());
        eqIfHasText(wrapper, ExtPayRefund::getStatus, safeQuery.getStatus());
        if (safeQuery.getMerchantId() != null) {
            wrapper.eq(ExtPayRefund::getMerchantId, safeQuery.getMerchantId());
        }
        if (safeQuery.getCreateTimeStart() != null) {
            wrapper.ge(ExtPayRefund::getCreateTime, safeQuery.getCreateTimeStart());
        }
        if (safeQuery.getCreateTimeEnd() != null) {
            wrapper.le(ExtPayRefund::getCreateTime, safeQuery.getCreateTimeEnd());
        }
        wrapper.orderByDesc(ExtPayRefund::getCreateTime).orderByDesc(ExtPayRefund::getId);

        Page<ExtPayRefund> page = refundMapper.selectPage(new Page<>(current, size), wrapper);
        if (CollectionUtils.isEmpty(page.getRecords())) {
            return PageResult.empty(current, size);
        }
        return PayLogicalKeySupport.toPageResult(page, PayTradeAdminService::toRefundItemVO);
    }

    public PayRefundItemVO getRefundDetail(Long id) {
        Long tenantId = resolveEffectiveTenantId();
        return toRefundItemVO(requireRefundById(tenantId, id));
    }

    public PayRefundItemVO createRefund(PayRefundCreateRequest request) {
        Long tenantId = resolveEffectiveTenantId();
        PayRefundResult result = payGatewayService.refund(new PayRefundCommand(
                tenantId,
                request.getPayOrderNo(),
                request.getOutRefundBizNo(),
                request.getRefundAmount(),
                request.getReason()
        ));
        ExtPayRefund refund = refundMapper.selectOne(Wrappers.<ExtPayRefund>lambdaQuery()
                .eq(ExtPayRefund::getTenantId, tenantId)
                .eq(ExtPayRefund::getRefundNo, result.refundNo())
                .last("LIMIT 1"));
        if (refund == null) {
            throw new BusinessException(ExtPayResultCode.PAY_REFUND_NOT_FOUND);
        }
        return toRefundItemVO(refund);
    }

    public PayRefundItemVO syncRefund(Long id) {
        Long tenantId = resolveEffectiveTenantId();
        ExtPayRefund refund = requireRefundById(tenantId, id);
        payGatewayService.queryRefund(new PayRefundQueryCommand(tenantId, refund.getRefundNo(), true));
        return toRefundItemVO(requireRefundById(tenantId, id));
    }

    private PayOrderDetailVO buildOrderDetailVO(Long tenantId, ExtPayOrder order) {
        List<ExtPayRefund> refunds = refundMapper.selectList(Wrappers.<ExtPayRefund>lambdaQuery()
                .eq(ExtPayRefund::getTenantId, tenantId)
                .eq(ExtPayRefund::getPayOrderNo, order.getPayOrderNo())
                .orderByDesc(ExtPayRefund::getCreateTime)
                .orderByDesc(ExtPayRefund::getId));
        List<PayRefundItemVO> refundVOs = CollectionUtils.isEmpty(refunds)
                ? Collections.emptyList()
                : refunds.stream().map(PayTradeAdminService::toRefundItemVO).toList();

        BigDecimal paid = order.getPaidAmount() != null ? order.getPaidAmount() : BigDecimal.ZERO;
        BigDecimal refunded = order.getRefundedAmount() != null ? order.getRefundedAmount() : BigDecimal.ZERO;
        BigDecimal refundable = paid.subtract(refunded).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);

        return PayOrderDetailVO.builder()
                .id(order.getId())
                .payOrderNo(order.getPayOrderNo())
                .merchantId(order.getMerchantId())
                .merchantCode(order.getMerchantCode())
                .channelType(order.getChannelType())
                .tradeScene(order.getTradeScene())
                .bizType(order.getBizType())
                .bizOrderNo(order.getBizOrderNo())
                .idempotencyKey(order.getIdempotencyKey())
                .subject(order.getSubject())
                .description(order.getDescription())
                .totalAmount(order.getTotalAmount())
                .paidAmount(order.getPaidAmount())
                .refundedAmount(order.getRefundedAmount())
                .refundableAmount(refundable)
                .currency(order.getCurrency())
                .status(order.getStatus())
                .refundStatus(order.getRefundStatus())
                .channelTradeNo(order.getChannelTradeNo())
                .payerIdentity(order.getPayerIdentity())
                .payPayloadJson(order.getPayPayloadJson())
                .attach(order.getAttach())
                .clientIp(order.getClientIp())
                .notifyUrl(order.getNotifyUrl())
                .sandboxTest(Integer.valueOf(1).equals(order.getIsSandboxTest()))
                .expireTime(order.getExpireTime())
                .payTime(order.getPayTime())
                .closeTime(order.getCloseTime())
                .closeReason(order.getCloseReason())
                .createTime(order.getCreateTime())
                .updateTime(order.getUpdateTime())
                .refunds(refundVOs)
                .build();
    }

    private ExtPayOrder requireOrderById(Long tenantId, Long id) {
        if (id == null) {
            throw new BusinessException(ExtPayResultCode.PAY_ORDER_NOT_FOUND);
        }
        ExtPayOrder order = orderMapper.selectOne(Wrappers.<ExtPayOrder>lambdaQuery()
                .eq(ExtPayOrder::getTenantId, tenantId)
                .eq(ExtPayOrder::getId, id)
                .last("LIMIT 1"));
        if (order == null) {
            throw new BusinessException(ExtPayResultCode.PAY_ORDER_NOT_FOUND);
        }
        return order;
    }

    private ExtPayRefund requireRefundById(Long tenantId, Long id) {
        if (id == null) {
            throw new BusinessException(ExtPayResultCode.PAY_REFUND_NOT_FOUND);
        }
        ExtPayRefund refund = refundMapper.selectOne(Wrappers.<ExtPayRefund>lambdaQuery()
                .eq(ExtPayRefund::getTenantId, tenantId)
                .eq(ExtPayRefund::getId, id)
                .last("LIMIT 1"));
        if (refund == null) {
            throw new BusinessException(ExtPayResultCode.PAY_REFUND_NOT_FOUND);
        }
        return refund;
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

    private static <T> void eqIfHasText(
            LambdaQueryWrapper<T> wrapper,
            SFunction<T, String> column,
            String value
    ) {
        String trimmed = PayLogicalKeySupport.trimToNull(value);
        if (trimmed != null) {
            wrapper.eq(column, trimmed);
        }
    }

    private static PayOrderPageItemVO toOrderPageItemVO(ExtPayOrder order) {
        return PayOrderPageItemVO.builder()
                .id(order.getId())
                .payOrderNo(order.getPayOrderNo())
                .merchantId(order.getMerchantId())
                .merchantCode(order.getMerchantCode())
                .channelType(order.getChannelType())
                .tradeScene(order.getTradeScene())
                .bizType(order.getBizType())
                .bizOrderNo(order.getBizOrderNo())
                .subject(order.getSubject())
                .totalAmount(order.getTotalAmount())
                .paidAmount(order.getPaidAmount())
                .refundedAmount(order.getRefundedAmount())
                .currency(order.getCurrency())
                .status(order.getStatus())
                .refundStatus(order.getRefundStatus())
                .channelTradeNo(order.getChannelTradeNo())
                .sandboxTest(Integer.valueOf(1).equals(order.getIsSandboxTest()))
                .expireTime(order.getExpireTime())
                .payTime(order.getPayTime())
                .closeTime(order.getCloseTime())
                .createTime(order.getCreateTime())
                .build();
    }

    private static PayRefundItemVO toRefundItemVO(ExtPayRefund refund) {
        return PayRefundItemVO.builder()
                .id(refund.getId())
                .refundNo(refund.getRefundNo())
                .outRefundBizNo(refund.getOutRefundBizNo())
                .payOrderId(refund.getPayOrderId())
                .payOrderNo(refund.getPayOrderNo())
                .merchantId(refund.getMerchantId())
                .channelType(refund.getChannelType())
                .refundAmount(refund.getRefundAmount())
                .status(refund.getStatus())
                .reason(refund.getReason())
                .channelRefundNo(refund.getChannelRefundNo())
                .userReceivedAccount(refund.getUserReceivedAccount())
                .failReason(refund.getFailReason())
                .refundTime(refund.getRefundTime())
                .createTime(refund.getCreateTime())
                .updateTime(refund.getUpdateTime())
                .build();
    }
}
