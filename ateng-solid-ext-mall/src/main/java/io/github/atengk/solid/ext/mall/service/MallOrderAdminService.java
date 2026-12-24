package io.github.atengk.solid.ext.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.solid.ext.mall.entity.ExtMallAfterSale;
import io.github.atengk.solid.ext.mall.entity.ExtMallOrder;
import io.github.atengk.solid.ext.mall.entity.ExtMallOrderItem;
import io.github.atengk.solid.ext.mall.enums.ExtMallResultCode;
import io.github.atengk.solid.ext.mall.enums.MallAfterSaleStatus;
import io.github.atengk.solid.ext.mall.enums.MallOrderAfterSaleStatus;
import io.github.atengk.solid.ext.mall.enums.MallOrderStatus;
import io.github.atengk.solid.ext.mall.mapper.ExtMallAfterSaleMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallOrderItemMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallOrderMapper;
import io.github.atengk.solid.ext.mall.request.MallOrderAdminPageQuery;
import io.github.atengk.solid.ext.mall.request.MallOrderRemarkRequest;
import io.github.atengk.solid.ext.mall.request.MallOrderShipRequest;
import io.github.atengk.solid.ext.mall.support.MallMediaUrlResolver;
import io.github.atengk.solid.ext.mall.support.MallPhoneCryptoSupport;
import io.github.atengk.solid.ext.mall.support.MallTenantGuardSupport;
import io.github.atengk.solid.ext.mall.vo.MallOrderAdminDetailVO;
import io.github.atengk.solid.ext.mall.vo.MallOrderAdminPageItemVO;
import io.github.atengk.solid.ext.mall.vo.MallOrderAfterSaleSummaryVO;
import io.github.atengk.solid.ext.mall.vo.MallOrderItemVO;
import io.github.atengk.solid.ext.member.api.dto.MemberSummaryDTO;
import io.github.atengk.solid.ext.member.api.service.RemoteMemberService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 后台商城订单履约管理服务（支持精确密文手机号筛选、列表脱敏详情明文、发货与已发货态修正物流）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@RequiredArgsConstructor
public class MallOrderAdminService {

    private final ExtMallOrderMapper orderMapper;
    private final ExtMallOrderItemMapper orderItemMapper;
    private final ExtMallAfterSaleMapper afterSaleMapper;
    private final MallTenantGuardSupport tenantGuardSupport;
    private final MallMediaUrlResolver mediaUrlResolver;
    private final ObjectProvider<RemoteMemberService> remoteMemberServiceProvider;

    /**
     * 分页查询当前租户商城订单列表（手机号使用确定性密文精确匹配，出参经 {@code @FieldSensitive} 动态脱敏）。
     *
     * @param query 分页与筛选参数
     * @return 标准分页结果
     */
    public PageResult<MallOrderAdminPageItemVO> pageOrders(MallOrderAdminPageQuery query) {
        long tenantId = tenantGuardSupport.resolveAdminTenantId();
        LambdaQueryWrapper<ExtMallOrder> wrapper = Wrappers.<ExtMallOrder>lambdaQuery()
                .eq(ExtMallOrder::getTenantId, tenantId)
                .orderByDesc(ExtMallOrder::getCreateTime)
                .orderByDesc(ExtMallOrder::getId);
        if (query != null) {
            if (StringUtils.hasText(query.getOrderNo())) {
                wrapper.likeRight(ExtMallOrder::getOrderNo, query.getOrderNo().trim());
            }
            if (StringUtils.hasText(query.getStatus())) {
                MallOrderStatus status = MallOrderStatus.fromCode(query.getStatus());
                wrapper.eq(ExtMallOrder::getStatus, status != null ? status.getCode() : query.getStatus().trim());
            }
            if (StringUtils.hasText(query.getAfterSaleStatus())) {
                MallOrderAfterSaleStatus asStatus = MallOrderAfterSaleStatus.fromCode(query.getAfterSaleStatus());
                wrapper.eq(ExtMallOrder::getAfterSaleStatus,
                        asStatus != null ? asStatus.getCode() : query.getAfterSaleStatus().trim());
            }
            if (query.getPayAnomaly() != null) {
                wrapper.eq(ExtMallOrder::getPayAnomaly, query.getPayAnomaly());
            }
            if (StringUtils.hasText(query.getReceiverPhone())) {
                String encrypted = MallPhoneCryptoSupport.encryptPhoneForQuery(query.getReceiverPhone());
                wrapper.eq(ExtMallOrder::getReceiverPhone, encrypted);
            }
            if (query.getCreateTimeStart() != null) {
                wrapper.ge(ExtMallOrder::getCreateTime, query.getCreateTimeStart());
            }
            if (query.getCreateTimeEnd() != null) {
                wrapper.le(ExtMallOrder::getCreateTime, query.getCreateTimeEnd());
            }
        }
        long pageNum = query != null ? query.safeCurrent() : 1L;
        long pageSize = query != null ? query.safeSize() : 10L;
        Page<ExtMallOrder> page = TenantContextHolder.runWithTenant(
                tenantId,
                () -> orderMapper.selectPage(new Page<>(pageNum, pageSize), wrapper)
        );
        List<ExtMallOrder> orders = page.getRecords();
        if (CollectionUtils.isEmpty(orders)) {
            return PageResult.of(Collections.emptyList(), page.getTotal(), pageNum, pageSize);
        }
        Map<Long, MemberSummaryDTO> memberMap = loadMemberMap(tenantId, orders);
        Map<Long, List<ExtMallOrderItem>> itemsMap = loadOrderItemsMap(tenantId, orders);
        List<MallOrderAdminPageItemVO> records = orders.stream()
                .map(o -> toPageItemVO(o, memberMap.get(o.getMemberId()), itemsMap.getOrDefault(o.getId(), List.of())))
                .toList();
        return PageResult.of(records, page.getTotal(), pageNum, pageSize);
    }

    /**
     * 查询商城订单详情（遵循 ADR-0007 返回明文收货手机号、不可变明细快照与关联售后记录）。
     *
     * @param id 订单主键
     * @return 订单详情视图
     */
    public MallOrderAdminDetailVO getOrderDetail(Long id) {
        long tenantId = tenantGuardSupport.resolveAdminTenantId();
        ExtMallOrder order = requireOrder(tenantId, id);
        return buildDetailVO(tenantId, order);
    }

    /**
     * 后台订单发货（强校验 {@code PENDING_SHIP} 且无进行中售后，否则抛 {@code 128022}/{@code 128026}）。
     *
     * @param id      订单主键
     * @param request 物流公司与单号
     * @return 更新后详情视图
     */
    public MallOrderAdminDetailVO shipOrder(Long id, MallOrderShipRequest request) {
        long tenantId = tenantGuardSupport.resolveAdminTenantId();
        ExtMallOrder order = requireOrder(tenantId, id);
        if (!MallOrderStatus.PENDING_SHIP.getCode().equals(order.getStatus())) {
            throw new BusinessException(ExtMallResultCode.ORDER_STATE_NOT_ALLOWED);
        }
        if (MallOrderAfterSaleStatus.IN_PROGRESS.getCode().equals(order.getAfterSaleStatus())) {
            throw new BusinessException(ExtMallResultCode.ORDER_HAS_ACTIVE_AFTER_SALE);
        }
        Long activeAfterSale = TenantContextHolder.runWithTenant(tenantId, () -> afterSaleMapper.selectCount(
                Wrappers.<ExtMallAfterSale>lambdaQuery()
                        .eq(ExtMallAfterSale::getTenantId, tenantId)
                        .eq(ExtMallAfterSale::getOrderId, order.getId())
                        .in(ExtMallAfterSale::getStatus, MallAfterSaleStatus.ACTIVE_STATUSES)
        ));
        if (activeAfterSale != null && activeAfterSale > 0) {
            throw new BusinessException(ExtMallResultCode.ORDER_HAS_ACTIVE_AFTER_SALE);
        }
        int updated = TenantContextHolder.runWithTenant(tenantId, () -> orderMapper.update(
                null,
                Wrappers.<ExtMallOrder>lambdaUpdate()
                        .eq(ExtMallOrder::getTenantId, tenantId)
                        .eq(ExtMallOrder::getId, order.getId())
                        .eq(ExtMallOrder::getStatus, MallOrderStatus.PENDING_SHIP.getCode())
                        .set(ExtMallOrder::getStatus, MallOrderStatus.SHIPPED.getCode())
                        .set(ExtMallOrder::getShipCompany, request.getShipCompany().trim())
                        .set(ExtMallOrder::getShipNo, request.getShipNo().trim())
                        .set(ExtMallOrder::getShipTime, LocalDateTime.now())
        ));
        if (updated <= 0) {
            throw new BusinessException(ExtMallResultCode.ORDER_STATE_NOT_ALLOWED);
        }
        return buildDetailVO(tenantId, requireOrder(tenantId, id));
    }

    /**
     * 在确认收货前（{@code SHIPPED} 态）修正物流公司与运单号。
     *
     * @param id      订单主键
     * @param request 新物流信息
     * @return 更新后详情视图
     */
    public MallOrderAdminDetailVO updateLogistics(Long id, MallOrderShipRequest request) {
        long tenantId = tenantGuardSupport.resolveAdminTenantId();
        ExtMallOrder order = requireOrder(tenantId, id);
        if (!MallOrderStatus.SHIPPED.getCode().equals(order.getStatus())) {
            throw new BusinessException(ExtMallResultCode.ORDER_STATE_NOT_ALLOWED);
        }
        int updated = TenantContextHolder.runWithTenant(tenantId, () -> orderMapper.update(
                null,
                Wrappers.<ExtMallOrder>lambdaUpdate()
                        .eq(ExtMallOrder::getTenantId, tenantId)
                        .eq(ExtMallOrder::getId, order.getId())
                        .eq(ExtMallOrder::getStatus, MallOrderStatus.SHIPPED.getCode())
                        .set(ExtMallOrder::getShipCompany, request.getShipCompany().trim())
                        .set(ExtMallOrder::getShipNo, request.getShipNo().trim())
        ));
        if (updated <= 0) {
            throw new BusinessException(ExtMallResultCode.ORDER_STATE_NOT_ALLOWED);
        }
        return buildDetailVO(tenantId, requireOrder(tenantId, id));
    }

    /**
     * 更新订单商家内部备注。
     *
     * @param id      订单主键
     * @param request 备注参数
     * @return 更新后详情视图
     */
    public MallOrderAdminDetailVO updateRemark(Long id, MallOrderRemarkRequest request) {
        long tenantId = tenantGuardSupport.resolveAdminTenantId();
        ExtMallOrder order = requireOrder(tenantId, id);
        String remark = StringUtils.hasText(request.getMerchantRemark())
                ? request.getMerchantRemark().trim()
                : null;
        TenantContextHolder.runWithTenant(tenantId, () -> orderMapper.update(
                null,
                Wrappers.<ExtMallOrder>lambdaUpdate()
                        .eq(ExtMallOrder::getTenantId, tenantId)
                        .eq(ExtMallOrder::getId, order.getId())
                        .set(ExtMallOrder::getMerchantRemark, remark)
        ));
        return buildDetailVO(tenantId, requireOrder(tenantId, id));
    }

    private ExtMallOrder requireOrder(long tenantId, Long id) {
        ExtMallOrder order = TenantContextHolder.runWithTenant(tenantId, () -> orderMapper.selectOne(
                Wrappers.<ExtMallOrder>lambdaQuery()
                        .eq(ExtMallOrder::getTenantId, tenantId)
                        .eq(ExtMallOrder::getId, id)
        ));
        if (order == null) {
            throw new BusinessException(ExtMallResultCode.ORDER_NOT_FOUND);
        }
        return order;
    }

    private MallOrderAdminDetailVO buildDetailVO(long tenantId, ExtMallOrder order) {
        RemoteMemberService memberService = remoteMemberServiceProvider != null
                ? remoteMemberServiceProvider.getIfAvailable()
                : null;
        MemberSummaryDTO member = memberService != null && order.getMemberId() != null
                ? memberService.getMemberById(tenantId, order.getMemberId())
                : null;
        List<ExtMallOrderItem> items = TenantContextHolder.runWithTenant(tenantId, () -> orderItemMapper.selectList(
                Wrappers.<ExtMallOrderItem>lambdaQuery()
                        .eq(ExtMallOrderItem::getTenantId, tenantId)
                        .eq(ExtMallOrderItem::getOrderId, order.getId())
                        .orderByAsc(ExtMallOrderItem::getId)
        ));
        List<ExtMallAfterSale> afterSales = TenantContextHolder.runWithTenant(tenantId, () -> afterSaleMapper.selectList(
                Wrappers.<ExtMallAfterSale>lambdaQuery()
                        .eq(ExtMallAfterSale::getTenantId, tenantId)
                        .eq(ExtMallAfterSale::getOrderId, order.getId())
                        .orderByDesc(ExtMallAfterSale::getCreateTime)
                        .orderByDesc(ExtMallAfterSale::getId)
        ));
        List<MallOrderItemVO> itemVOs = CollectionUtils.isEmpty(items)
                ? Collections.emptyList()
                : items.stream().map(this::toOrderItemVO).toList();
        List<MallOrderAfterSaleSummaryVO> afterSaleVOs = CollectionUtils.isEmpty(afterSales)
                ? Collections.emptyList()
                : afterSales.stream().map(MallOrderAdminService::toAfterSaleSummaryVO).toList();
        return MallOrderAdminDetailVO.builder()
                .id(order.getId())
                .orderNo(order.getOrderNo())
                .memberId(order.getMemberId())
                .member(member)
                .status(order.getStatus())
                .afterSaleStatus(order.getAfterSaleStatus())
                .goodsAmount(order.getGoodsAmount())
                .freightAmount(order.getFreightAmount())
                .payAmount(order.getPayAmount())
                .receiverName(order.getReceiverName())
                .receiverPhone(order.getReceiverPhone())
                .receiverRegion(order.getReceiverRegion())
                .receiverAddress(order.getReceiverAddress())
                .buyerRemark(order.getBuyerRemark())
                .merchantRemark(order.getMerchantRemark())
                .payOrderNo(order.getPayOrderNo())
                .payChannel(order.getPayChannel())
                .payTime(order.getPayTime())
                .payAnomaly(order.getPayAnomaly())
                .expireTime(order.getExpireTime())
                .shipCompany(order.getShipCompany())
                .shipNo(order.getShipNo())
                .shipTime(order.getShipTime())
                .receiveTime(order.getReceiveTime())
                .closeTime(order.getCloseTime())
                .closeReason(order.getCloseReason())
                .items(itemVOs)
                .afterSales(afterSaleVOs)
                .createTime(order.getCreateTime())
                .updateTime(order.getUpdateTime())
                .build();
    }

    private Map<Long, MemberSummaryDTO> loadMemberMap(long tenantId, List<ExtMallOrder> orders) {
        RemoteMemberService memberService = remoteMemberServiceProvider != null
                ? remoteMemberServiceProvider.getIfAvailable()
                : null;
        if (memberService == null) {
            return Collections.emptyMap();
        }
        Set<Long> memberIds = new HashSet<>();
        for (ExtMallOrder order : orders) {
            if (order.getMemberId() != null) {
                memberIds.add(order.getMemberId());
            }
        }
        if (memberIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<MemberSummaryDTO> summaries = memberService.listMembersByIds(tenantId, memberIds);
        if (CollectionUtils.isEmpty(summaries)) {
            return Collections.emptyMap();
        }
        Map<Long, MemberSummaryDTO> map = new HashMap<>(summaries.size());
        for (MemberSummaryDTO summary : summaries) {
            if (summary != null && summary.getMemberId() != null) {
                map.put(summary.getMemberId(), summary);
            }
        }
        return map;
    }

    private Map<Long, List<ExtMallOrderItem>> loadOrderItemsMap(long tenantId, List<ExtMallOrder> orders) {
        List<Long> orderIds = orders.stream().map(ExtMallOrder::getId).toList();
        List<ExtMallOrderItem> items = TenantContextHolder.runWithTenant(tenantId, () -> orderItemMapper.selectList(
                Wrappers.<ExtMallOrderItem>lambdaQuery()
                        .eq(ExtMallOrderItem::getTenantId, tenantId)
                        .in(ExtMallOrderItem::getOrderId, orderIds)
                        .orderByAsc(ExtMallOrderItem::getId)
        ));
        if (CollectionUtils.isEmpty(items)) {
            return Collections.emptyMap();
        }
        Map<Long, List<ExtMallOrderItem>> map = new HashMap<>();
        for (ExtMallOrderItem item : items) {
            map.computeIfAbsent(item.getOrderId(), k -> new ArrayList<>()).add(item);
        }
        return map;
    }

    private MallOrderAdminPageItemVO toPageItemVO(
            ExtMallOrder order,
            MemberSummaryDTO member,
            List<ExtMallOrderItem> items
    ) {
        int itemCount = items.stream().mapToInt(i -> i.getQty() != null ? i.getQty() : 0).sum();
        ExtMallOrderItem first = items.isEmpty() ? null : items.get(0);
        return MallOrderAdminPageItemVO.builder()
                .id(order.getId())
                .orderNo(order.getOrderNo())
                .memberId(order.getMemberId())
                .memberNo(member != null ? member.getMemberNo() : null)
                .memberNickname(member != null ? member.getNickname() : null)
                .status(order.getStatus())
                .afterSaleStatus(order.getAfterSaleStatus())
                .goodsAmount(order.getGoodsAmount())
                .freightAmount(order.getFreightAmount())
                .payAmount(order.getPayAmount())
                .receiverName(order.getReceiverName())
                .receiverPhone(order.getReceiverPhone())
                .payOrderNo(order.getPayOrderNo())
                .payChannel(order.getPayChannel())
                .payTime(order.getPayTime())
                .payAnomaly(order.getPayAnomaly())
                .expireTime(order.getExpireTime())
                .shipCompany(order.getShipCompany())
                .shipNo(order.getShipNo())
                .shipTime(order.getShipTime())
                .receiveTime(order.getReceiveTime())
                .closeTime(order.getCloseTime())
                .closeReason(order.getCloseReason())
                .merchantRemark(order.getMerchantRemark())
                .itemCount(itemCount)
                .firstItemName(first != null ? first.getSpuName() : null)
                .firstItemImageUrl(first != null ? mediaUrlResolver.resolvePublicUrl(first.getImageUrl()) : null)
                .createTime(order.getCreateTime())
                .build();
    }

    private MallOrderItemVO toOrderItemVO(ExtMallOrderItem item) {
        return MallOrderItemVO.builder()
                .id(item.getId())
                .spuId(item.getSpuId())
                .skuId(item.getSkuId())
                .spuName(item.getSpuName())
                .specLabel(item.getSpecLabel())
                .imageKey(item.getImageUrl())
                .imageUrl(mediaUrlResolver.resolvePublicUrl(item.getImageUrl()))
                .unitPrice(item.getUnitPrice())
                .qty(item.getQty())
                .subtotal(item.getSubtotal())
                .build();
    }

    private static MallOrderAfterSaleSummaryVO toAfterSaleSummaryVO(ExtMallAfterSale row) {
        return MallOrderAfterSaleSummaryVO.builder()
                .id(row.getId())
                .afterSaleNo(row.getAfterSaleNo())
                .afterSaleType(row.getAfterSaleType())
                .status(row.getStatus())
                .refundAmount(row.getRefundAmount())
                .createTime(row.getCreateTime())
                .build();
    }
}
