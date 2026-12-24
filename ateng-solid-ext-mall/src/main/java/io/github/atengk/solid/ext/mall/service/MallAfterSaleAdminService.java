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
import io.github.atengk.solid.ext.mall.enums.MallAfterSaleType;
import io.github.atengk.solid.ext.mall.enums.MallOrderAfterSaleStatus;
import io.github.atengk.solid.ext.mall.mapper.ExtMallAfterSaleMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallOrderItemMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallOrderMapper;
import io.github.atengk.solid.ext.mall.request.MallAfterSaleAdminPageQuery;
import io.github.atengk.solid.ext.mall.request.MallAfterSaleAuditRequest;
import io.github.atengk.solid.ext.mall.support.MallLockSupport;
import io.github.atengk.solid.ext.mall.support.MallMediaUrlResolver;
import io.github.atengk.solid.ext.mall.support.MallTenantGuardSupport;
import io.github.atengk.solid.ext.mall.vo.MallAfterSaleAdminDetailVO;
import io.github.atengk.solid.ext.mall.vo.MallAfterSaleAdminPageItemVO;
import io.github.atengk.solid.ext.mall.vo.MallOrderItemVO;
import io.github.atengk.solid.ext.member.api.dto.MemberSummaryDTO;
import io.github.atengk.solid.ext.member.api.service.RemoteMemberService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 后台售后审批、确认退货并触发原路退款以及手动同步退款状态服务。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@RequiredArgsConstructor
public class MallAfterSaleAdminService {

    private final ExtMallAfterSaleMapper afterSaleMapper;
    private final ExtMallOrderMapper orderMapper;
    private final ExtMallOrderItemMapper orderItemMapper;
    private final MallTenantGuardSupport tenantGuardSupport;
    private final MallMediaUrlResolver mediaUrlResolver;
    private final MallLockSupport lockSupport;
    private final MallAfterSaleLifecycleService afterSaleLifecycleService;
    private final ObjectProvider<RemoteMemberService> remoteMemberServiceProvider;
    private final TransactionTemplate transactionTemplate;

    /**
     * 分页查询后台售后退款台账。
     *
     * @param query 分页筛选参数
     * @return 标准分页结果
     */
    public PageResult<MallAfterSaleAdminPageItemVO> pageAfterSales(MallAfterSaleAdminPageQuery query) {
        long tenantId = tenantGuardSupport.resolveAdminTenantId();
        LambdaQueryWrapper<ExtMallAfterSale> wrapper = Wrappers.<ExtMallAfterSale>lambdaQuery()
                .eq(ExtMallAfterSale::getTenantId, tenantId)
                .orderByDesc(ExtMallAfterSale::getCreateTime)
                .orderByDesc(ExtMallAfterSale::getId);
        if (query != null) {
            if (StringUtils.hasText(query.getAfterSaleNo())) {
                wrapper.likeRight(ExtMallAfterSale::getAfterSaleNo, query.getAfterSaleNo().trim());
            }
            if (StringUtils.hasText(query.getOrderNo())) {
                wrapper.likeRight(ExtMallAfterSale::getOrderNo, query.getOrderNo().trim());
            }
            if (StringUtils.hasText(query.getAfterSaleType())) {
                MallAfterSaleType type = MallAfterSaleType.fromCode(query.getAfterSaleType());
                wrapper.eq(ExtMallAfterSale::getAfterSaleType, type != null ? type.getCode() : query.getAfterSaleType().trim());
            }
            if (StringUtils.hasText(query.getStatus())) {
                MallAfterSaleStatus status = MallAfterSaleStatus.fromCode(query.getStatus());
                wrapper.eq(ExtMallAfterSale::getStatus, status != null ? status.getCode() : query.getStatus().trim());
            }
            if (query.getCreateTimeStart() != null) {
                wrapper.ge(ExtMallAfterSale::getCreateTime, query.getCreateTimeStart());
            }
            if (query.getCreateTimeEnd() != null) {
                wrapper.le(ExtMallAfterSale::getCreateTime, query.getCreateTimeEnd());
            }
        }
        long pageNum = query != null ? query.safeCurrent() : 1L;
        long pageSize = query != null ? query.safeSize() : 10L;
        Page<ExtMallAfterSale> page = TenantContextHolder.runWithTenant(
                tenantId,
                () -> afterSaleMapper.selectPage(new Page<>(pageNum, pageSize), wrapper)
        );
        List<ExtMallAfterSale> rows = page.getRecords();
        if (CollectionUtils.isEmpty(rows)) {
            return PageResult.of(Collections.emptyList(), page.getTotal(), pageNum, pageSize);
        }
        Map<Long, MemberSummaryDTO> memberMap = loadMemberMap(tenantId, rows);
        List<MallAfterSaleAdminPageItemVO> items = rows.stream()
                .map(row -> toPageItemVO(row, memberMap.get(row.getMemberId())))
                .toList();
        return PageResult.of(items, page.getTotal(), pageNum, pageSize);
    }

    /**
     * 查询售后详情（含 2 小时 inline 预签名私有凭证与订单明文快照）。
     *
     * @param id 售后单主键
     * @return 售后详情视图
     */
    public MallAfterSaleAdminDetailVO getAfterSaleDetail(Long id) {
        long tenantId = tenantGuardSupport.resolveAdminTenantId();
        ExtMallAfterSale entity = requireAfterSale(tenantId, id);
        return buildDetailVO(tenantId, entity);
    }

    /**
     * 审核售后申请（{@code REFUND_ONLY} 同意即刻触发退款；{@code RETURN_REFUND} 同意进 {@code APPROVED} 待收货；驳回复位主单 {@code NONE}）。
     *
     * @param id      售后单主键
     * @param request 审核参数
     * @return 最新售后详情视图
     */
    public MallAfterSaleAdminDetailVO auditAfterSale(Long id, MallAfterSaleAuditRequest request) {
        long tenantId = tenantGuardSupport.resolveAdminTenantId();
        ExtMallAfterSale snapshot = requireAfterSale(tenantId, id);
        return lockSupport.executeWithAfterSaleLock(snapshot.getAfterSaleNo(), () -> {
            ExtMallAfterSale latest = requireAfterSale(tenantId, id);
            if (!MallAfterSaleStatus.APPLIED.getCode().equals(latest.getStatus())) {
                throw new BusinessException(ExtMallResultCode.AFTER_SALE_STATE_NOT_ALLOWED);
            }
            LocalDateTime now = LocalDateTime.now();
            String remark = trimToNull(request.getAuditRemark());
            if (!Boolean.TRUE.equals(request.getApproved())) {
                executeInTransaction(() -> TenantContextHolder.runWithTenant(tenantId, () -> {
                    afterSaleMapper.update(
                            null,
                            Wrappers.<ExtMallAfterSale>lambdaUpdate()
                                    .eq(ExtMallAfterSale::getTenantId, tenantId)
                                    .eq(ExtMallAfterSale::getId, latest.getId())
                                    .eq(ExtMallAfterSale::getStatus, MallAfterSaleStatus.APPLIED.getCode())
                                    .set(ExtMallAfterSale::getStatus, MallAfterSaleStatus.REJECTED.getCode())
                                    .set(ExtMallAfterSale::getAuditRemark, remark)
                                    .set(ExtMallAfterSale::getAuditTime, now)
                    );
                    orderMapper.update(
                            null,
                            Wrappers.<ExtMallOrder>lambdaUpdate()
                                    .eq(ExtMallOrder::getTenantId, tenantId)
                                    .eq(ExtMallOrder::getId, latest.getOrderId())
                                    .set(ExtMallOrder::getAfterSaleStatus, MallOrderAfterSaleStatus.NONE.getCode())
                    );
                    return null;
                }));
                return buildDetailVO(tenantId, requireAfterSale(tenantId, id));
            }

            if (MallAfterSaleType.RETURN_REFUND.getCode().equals(latest.getAfterSaleType())) {
                String returnInstructions = trimToNull(request.getReturnInstructions());
                TenantContextHolder.runWithTenant(tenantId, () -> afterSaleMapper.update(
                        null,
                        Wrappers.<ExtMallAfterSale>lambdaUpdate()
                                .eq(ExtMallAfterSale::getTenantId, tenantId)
                                .eq(ExtMallAfterSale::getId, latest.getId())
                                .eq(ExtMallAfterSale::getStatus, MallAfterSaleStatus.APPLIED.getCode())
                                .set(ExtMallAfterSale::getStatus, MallAfterSaleStatus.APPROVED.getCode())
                                .set(ExtMallAfterSale::getAuditRemark, remark)
                                .set(ExtMallAfterSale::getReturnInstructions, returnInstructions)
                                .set(ExtMallAfterSale::getAuditTime, now)
                ));
                return buildDetailVO(tenantId, requireAfterSale(tenantId, id));
            }

            // REFUND_ONLY 同意审核：落库审批意见后即刻触发原路退款
            TenantContextHolder.runWithTenant(tenantId, () -> afterSaleMapper.update(
                    null,
                    Wrappers.<ExtMallAfterSale>lambdaUpdate()
                            .eq(ExtMallAfterSale::getTenantId, tenantId)
                            .eq(ExtMallAfterSale::getId, latest.getId())
                            .eq(ExtMallAfterSale::getStatus, MallAfterSaleStatus.APPLIED.getCode())
                            .set(ExtMallAfterSale::getAuditRemark, remark)
                            .set(ExtMallAfterSale::getAuditTime, now)
            ));
            afterSaleLifecycleService.triggerPayRefund(tenantId, latest.getId(), latest.getReason());
            return buildDetailVO(tenantId, requireAfterSale(tenantId, id));
        });
    }

    /**
     * 退货退款单确认收到退货并触发原路退款（退款成功后不自动回补库存）。
     *
     * @param id 售后单主键
     * @return 最新售后详情视图
     */
    public MallAfterSaleAdminDetailVO confirmReceiveAndRefund(Long id) {
        long tenantId = tenantGuardSupport.resolveAdminTenantId();
        ExtMallAfterSale snapshot = requireAfterSale(tenantId, id);
        return lockSupport.executeWithAfterSaleLock(snapshot.getAfterSaleNo(), () -> {
            ExtMallAfterSale latest = requireAfterSale(tenantId, id);
            if (!MallAfterSaleType.RETURN_REFUND.getCode().equals(latest.getAfterSaleType())
                    || !MallAfterSaleStatus.APPROVED.getCode().equals(latest.getStatus())) {
                throw new BusinessException(ExtMallResultCode.AFTER_SALE_STATE_NOT_ALLOWED);
            }
            afterSaleLifecycleService.triggerPayRefund(tenantId, latest.getId(), latest.getReason());
            return buildDetailVO(tenantId, requireAfterSale(tenantId, id));
        });
    }

    /**
     * 手动主动同步 {@code REFUNDING} 售后单退款终态。
     *
     * @param id 售后单主键
     * @return 最新售后详情视图
     */
    public MallAfterSaleAdminDetailVO syncRefundStatus(Long id) {
        long tenantId = tenantGuardSupport.resolveAdminTenantId();
        ExtMallAfterSale snapshot = requireAfterSale(tenantId, id);
        return lockSupport.executeWithAfterSaleLock(snapshot.getAfterSaleNo(), () -> {
            ExtMallAfterSale latest = requireAfterSale(tenantId, id);
            if (!MallAfterSaleStatus.REFUNDING.getCode().equals(latest.getStatus())
                    || !StringUtils.hasText(latest.getPayRefundNo())) {
                throw new BusinessException(ExtMallResultCode.AFTER_SALE_STATE_NOT_ALLOWED);
            }
            afterSaleLifecycleService.syncRefundingAfterSale(tenantId, latest.getId(), true);
            return buildDetailVO(tenantId, requireAfterSale(tenantId, id));
        });
    }

    private ExtMallAfterSale requireAfterSale(long tenantId, Long id) {
        ExtMallAfterSale entity = TenantContextHolder.runWithTenant(tenantId, () -> afterSaleMapper.selectOne(
                Wrappers.<ExtMallAfterSale>lambdaQuery()
                        .eq(ExtMallAfterSale::getTenantId, tenantId)
                        .eq(ExtMallAfterSale::getId, id)
        ));
        if (entity == null) {
            throw new BusinessException(ExtMallResultCode.AFTER_SALE_NOT_FOUND);
        }
        return entity;
    }

    private MallAfterSaleAdminDetailVO buildDetailVO(long tenantId, ExtMallAfterSale entity) {
        ExtMallOrder order = TenantContextHolder.runWithTenant(tenantId, () -> orderMapper.selectOne(
                Wrappers.<ExtMallOrder>lambdaQuery()
                        .eq(ExtMallOrder::getTenantId, tenantId)
                        .eq(ExtMallOrder::getId, entity.getOrderId())
        ));
        List<ExtMallOrderItem> items = TenantContextHolder.runWithTenant(tenantId, () -> orderItemMapper.selectList(
                Wrappers.<ExtMallOrderItem>lambdaQuery()
                        .eq(ExtMallOrderItem::getTenantId, tenantId)
                        .eq(ExtMallOrderItem::getOrderId, entity.getOrderId())
                        .orderByAsc(ExtMallOrderItem::getId)
        ));
        RemoteMemberService memberService = remoteMemberServiceProvider != null
                ? remoteMemberServiceProvider.getIfAvailable()
                : null;
        MemberSummaryDTO member = memberService != null && entity.getMemberId() != null
                ? memberService.getMemberById(tenantId, entity.getMemberId())
                : null;
        List<String> evidenceKeys = MallAfterSaleService.parseEvidenceKeys(entity.getEvidenceJson());
        List<String> evidenceUrls = evidenceKeys.stream()
                .map(mediaUrlResolver::resolvePrivateEvidenceUrl)
                .toList();
        List<MallOrderItemVO> itemVOs = CollectionUtils.isEmpty(items)
                ? Collections.emptyList()
                : items.stream().map(this::toOrderItemVO).toList();
        return MallAfterSaleAdminDetailVO.builder()
                .id(entity.getId())
                .afterSaleNo(entity.getAfterSaleNo())
                .orderId(entity.getOrderId())
                .orderNo(entity.getOrderNo())
                .memberId(entity.getMemberId())
                .member(member)
                .afterSaleType(entity.getAfterSaleType())
                .status(entity.getStatus())
                .refundAmount(entity.getRefundAmount())
                .reason(entity.getReason())
                .description(entity.getDescription())
                .evidenceKeys(evidenceKeys)
                .evidenceUrls(evidenceUrls)
                .returnInstructions(entity.getReturnInstructions())
                .returnCompany(entity.getReturnCompany())
                .returnNo(entity.getReturnNo())
                .auditRemark(entity.getAuditRemark())
                .auditTime(entity.getAuditTime())
                .payRefundNo(entity.getPayRefundNo())
                .outRefundBizNo(entity.getOutRefundBizNo())
                .retrySeq(entity.getRetrySeq())
                .refundFailReason(entity.getRefundFailReason())
                .refundTime(entity.getRefundTime())
                .orderStatus(order != null ? order.getStatus() : null)
                .receiverName(order != null ? order.getReceiverName() : null)
                .receiverPhone(order != null ? order.getReceiverPhone() : null)
                .receiverRegion(order != null ? order.getReceiverRegion() : null)
                .receiverAddress(order != null ? order.getReceiverAddress() : null)
                .payOrderNo(order != null ? order.getPayOrderNo() : null)
                .payChannel(order != null ? order.getPayChannel() : null)
                .payTime(order != null ? order.getPayTime() : null)
                .shipCompany(order != null ? order.getShipCompany() : null)
                .shipNo(order != null ? order.getShipNo() : null)
                .shipTime(order != null ? order.getShipTime() : null)
                .receiveTime(order != null ? order.getReceiveTime() : null)
                .items(itemVOs)
                .createTime(entity.getCreateTime())
                .updateTime(entity.getUpdateTime())
                .build();
    }

    private Map<Long, MemberSummaryDTO> loadMemberMap(long tenantId, List<ExtMallAfterSale> rows) {
        RemoteMemberService memberService = remoteMemberServiceProvider != null
                ? remoteMemberServiceProvider.getIfAvailable()
                : null;
        if (memberService == null) {
            return Collections.emptyMap();
        }
        Set<Long> memberIds = new HashSet<>();
        for (ExtMallAfterSale row : rows) {
            if (row.getMemberId() != null) {
                memberIds.add(row.getMemberId());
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
        for (MemberSummaryDTO s : summaries) {
            if (s != null && s.getMemberId() != null) {
                map.put(s.getMemberId(), s);
            }
        }
        return map;
    }

    private MallAfterSaleAdminPageItemVO toPageItemVO(ExtMallAfterSale row, MemberSummaryDTO member) {
        return MallAfterSaleAdminPageItemVO.builder()
                .id(row.getId())
                .afterSaleNo(row.getAfterSaleNo())
                .orderId(row.getOrderId())
                .orderNo(row.getOrderNo())
                .memberId(row.getMemberId())
                .memberNo(member != null ? member.getMemberNo() : null)
                .memberNickname(member != null ? member.getNickname() : null)
                .afterSaleType(row.getAfterSaleType())
                .status(row.getStatus())
                .refundAmount(row.getRefundAmount())
                .reason(row.getReason())
                .returnCompany(row.getReturnCompany())
                .returnNo(row.getReturnNo())
                .payRefundNo(row.getPayRefundNo())
                .retrySeq(row.getRetrySeq())
                .refundFailReason(row.getRefundFailReason())
                .auditTime(row.getAuditTime())
                .refundTime(row.getRefundTime())
                .createTime(row.getCreateTime())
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

    private <T> T executeInTransaction(Supplier<T> action) {
        if (transactionTemplate == null) {
            return action.get();
        }
        return transactionTemplate.execute(status -> action.get());
    }

    private static String trimToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }
}
