package io.github.atengk.solid.ext.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.ext.mall.entity.ExtMallAfterSale;
import io.github.atengk.solid.ext.mall.entity.ExtMallOrder;
import io.github.atengk.solid.ext.mall.entity.ExtMallOrderItem;
import io.github.atengk.solid.ext.mall.enums.ExtMallResultCode;
import io.github.atengk.solid.ext.mall.enums.MallAfterSaleStatus;
import io.github.atengk.solid.ext.mall.enums.MallAfterSaleType;
import io.github.atengk.solid.ext.mall.enums.MallOrderAfterSaleStatus;
import io.github.atengk.solid.ext.mall.enums.MallOrderStatus;
import io.github.atengk.solid.ext.mall.mapper.ExtMallAfterSaleMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallOrderItemMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallOrderMapper;
import io.github.atengk.solid.ext.mall.properties.SolidExtMallProperties;
import io.github.atengk.solid.ext.mall.request.MallAfterSaleApplyRequest;
import io.github.atengk.solid.ext.mall.request.MallAfterSalePageQuery;
import io.github.atengk.solid.ext.mall.request.MallAfterSaleReturnLogisticsRequest;
import io.github.atengk.solid.ext.mall.support.MallLockSupport;
import io.github.atengk.solid.ext.mall.support.MallMediaStorageHelper;
import io.github.atengk.solid.ext.mall.support.MallMediaUrlResolver;
import io.github.atengk.solid.ext.mall.support.MallTenantGuardSupport;
import io.github.atengk.solid.ext.mall.vo.MallAfterSaleVO;
import io.github.atengk.solid.ext.mall.vo.MallMediaUploadVO;
import io.github.atengk.solid.ext.mall.vo.MallOrderItemVO;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * C 端私有售后凭证上传与整单售后申请/物流回填/撤销服务。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@RequiredArgsConstructor
public class MallAfterSaleService {

    private final ExtMallAfterSaleMapper afterSaleMapper;
    private final ExtMallOrderMapper orderMapper;
    private final ExtMallOrderItemMapper orderItemMapper;
    private final MallTenantGuardSupport tenantGuardSupport;
    private final MallMediaStorageHelper mediaStorageHelper;
    private final MallMediaUrlResolver mediaUrlResolver;
    private final MallLockSupport lockSupport;
    private final SolidExtMallProperties properties;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    /**
     * 上传私有售后凭证图片（路径 {@code mall-after-sale/{tenantId}/{memberId}/{uuid}.{ext}}，恒签发 2h inline 预签名）。
     *
     * @param tenantId         所属租户主键
     * @param memberId         当前会员主键
     * @param content          图片字节内容
     * @param originalFilename 原始文件名
     * @param contentType      MIME 类型
     * @return 相对对象键与 2 小时预签名访问地址
     */
    public MallMediaUploadVO uploadEvidence(
            long tenantId,
            long memberId,
            byte[] content,
            String originalFilename,
            String contentType
    ) {
        tenantGuardSupport.assertTenantAvailableAndDoublePackageGranted(tenantId);
        return mediaStorageHelper.uploadPrivateEvidence(tenantId, memberId, content, originalFilename, contentType);
    }

    /**
     * 发起整单售后申请（严格按主状态分流、防重复、校验窗口期与私有凭证防穿越）。
     *
     * @param tenantId 所属租户主键
     * @param memberId 当前会员主键
     * @param request  申请参数
     * @return 售后单详情视图
     */
    public MallAfterSaleVO applyAfterSale(long tenantId, long memberId, MallAfterSaleApplyRequest request) {
        tenantGuardSupport.assertTenantAvailableAndDoublePackageGranted(tenantId);
        MallAfterSaleType type = MallAfterSaleType.fromCode(request.getAfterSaleType());
        if (type == null) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "售后类型仅支持 REFUND_ONLY 或 RETURN_REFUND");
        }
        String evidenceJson = validateAndEncodeEvidence(tenantId, memberId, request.getEvidenceKeys());

        String orderNo = request.getOrderNo().trim();
        return lockSupport.executeWithOrderLock(orderNo, () -> executeInTransaction(() ->
                TenantContextHolder.runWithTenant(tenantId, () -> {
                    ExtMallOrder order = orderMapper.selectOne(
                            Wrappers.<ExtMallOrder>lambdaQuery()
                                    .eq(ExtMallOrder::getTenantId, tenantId)
                                    .eq(ExtMallOrder::getMemberId, memberId)
                                    .eq(ExtMallOrder::getOrderNo, orderNo)
                    );
                    if (order == null) {
                        throw new BusinessException(ExtMallResultCode.ORDER_NOT_FOUND);
                    }
                    assertNoActiveAfterSale(tenantId, order);
                    validateOrderStateAndTypeMatch(order, type);

                    ExtMallAfterSale entity = new ExtMallAfterSale();
                    entity.setTenantId(tenantId);
                    entity.setAfterSaleNo("MA" + IdWorker.getIdStr());
                    entity.setOrderId(order.getId());
                    entity.setOrderNo(order.getOrderNo());
                    entity.setMemberId(memberId);
                    entity.setAfterSaleType(type.getCode());
                    entity.setStatus(MallAfterSaleStatus.APPLIED.getCode());
                    entity.setRefundAmount(order.getPayAmount());
                    entity.setReason(request.getReason().trim());
                    entity.setDescription(trimToNull(request.getDescription()));
                    entity.setEvidenceJson(evidenceJson);
                    entity.setRetrySeq(0);
                    afterSaleMapper.insert(entity);

                    orderMapper.update(
                            null,
                            Wrappers.<ExtMallOrder>lambdaUpdate()
                                    .eq(ExtMallOrder::getTenantId, tenantId)
                                    .eq(ExtMallOrder::getId, order.getId())
                                    .set(ExtMallOrder::getAfterSaleStatus, MallOrderAfterSaleStatus.IN_PROGRESS.getCode())
                    );
                    return toVO(entity, loadOrderItems(tenantId, order.getId()));
                })
        ));
    }

    /**
     * 分页查询当前会员本人售后单列表。
     *
     * @param tenantId 所属租户主键
     * @param memberId 当前会员主键
     * @param query    分页筛选参数
     * @return 标准分页结果
     */
    public PageResult<MallAfterSaleVO> pageMemberAfterSales(
            long tenantId,
            long memberId,
            MallAfterSalePageQuery query
    ) {
        tenantGuardSupport.assertTenantAvailableAndDoublePackageGranted(tenantId);
        long pageNum = query != null ? query.safeCurrent() : 1L;
        long pageSize = query != null ? query.safeSize() : 10L;
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            LambdaQueryWrapper<ExtMallAfterSale> wrapper = Wrappers.<ExtMallAfterSale>lambdaQuery()
                    .eq(ExtMallAfterSale::getTenantId, tenantId)
                    .eq(ExtMallAfterSale::getMemberId, memberId)
                    .orderByDesc(ExtMallAfterSale::getCreateTime)
                    .orderByDesc(ExtMallAfterSale::getId);
            if (query != null) {
                if (StringUtils.hasText(query.getStatus())) {
                    MallAfterSaleStatus status = MallAfterSaleStatus.fromCode(query.getStatus());
                    wrapper.eq(ExtMallAfterSale::getStatus, status != null ? status.getCode() : query.getStatus().trim());
                }
                if (StringUtils.hasText(query.getAfterSaleType())) {
                    MallAfterSaleType type = MallAfterSaleType.fromCode(query.getAfterSaleType());
                    wrapper.eq(ExtMallAfterSale::getAfterSaleType, type != null ? type.getCode() : query.getAfterSaleType().trim());
                }
            }
            Page<ExtMallAfterSale> page = afterSaleMapper.selectPage(new Page<>(pageNum, pageSize), wrapper);
            List<ExtMallAfterSale> records = page.getRecords();
            if (CollectionUtils.isEmpty(records)) {
                return PageResult.of(Collections.emptyList(), page.getTotal(), pageNum, pageSize);
            }
            Map<Long, List<ExtMallOrderItem>> itemsMap = loadOrderItemsMap(tenantId, records);
            List<MallAfterSaleVO> vos = records.stream()
                    .map(row -> toVO(row, itemsMap.getOrDefault(row.getOrderId(), List.of())))
                    .toList();
            return PageResult.of(vos, page.getTotal(), pageNum, pageSize);
        });
    }

    /**
     * 查询本人售后单详情（含 2 小时 inline 预签名私有凭证与订单明细快照）。
     *
     * @param tenantId    所属租户主键
     * @param memberId    当前会员主键
     * @param afterSaleNo 售后单号
     * @return 售后详情视图
     */
    public MallAfterSaleVO getMemberAfterSaleDetail(long tenantId, long memberId, String afterSaleNo) {
        tenantGuardSupport.assertTenantAvailableAndDoublePackageGranted(tenantId);
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtMallAfterSale entity = requireOwnAfterSale(tenantId, memberId, afterSaleNo);
            return toVO(entity, loadOrderItems(tenantId, entity.getOrderId()));
        });
    }

    /**
     * 买家在 {@code RETURN_REFUND && APPROVED} 态回填或更新退货物流单号（保持 {@code APPROVED} 状态）。
     *
     * @param tenantId    所属租户主键
     * @param memberId    当前会员主键
     * @param afterSaleNo 售后单号
     * @param request     退货物流参数
     * @return 更新后详情视图
     */
    public MallAfterSaleVO submitReturnLogistics(
            long tenantId,
            long memberId,
            String afterSaleNo,
            MallAfterSaleReturnLogisticsRequest request
    ) {
        tenantGuardSupport.assertTenantAvailableAndDoublePackageGranted(tenantId);
        return lockSupport.executeWithAfterSaleLock(afterSaleNo, () ->
                TenantContextHolder.runWithTenant(tenantId, () -> {
                    ExtMallAfterSale entity = requireOwnAfterSale(tenantId, memberId, afterSaleNo);
                    if (!MallAfterSaleType.RETURN_REFUND.getCode().equals(entity.getAfterSaleType())
                            || !MallAfterSaleStatus.APPROVED.getCode().equals(entity.getStatus())) {
                        throw new BusinessException(ExtMallResultCode.AFTER_SALE_STATE_NOT_ALLOWED);
                    }
                    entity.setReturnCompany(request.getReturnCompany().trim());
                    entity.setReturnNo(request.getReturnNo().trim());
                    afterSaleMapper.updateById(entity);
                    return toVO(entity, loadOrderItems(tenantId, entity.getOrderId()));
                })
        );
    }

    /**
     * 退款发起前主动撤销售后单（仅允许 {@code APPLIED} 或 {@code RETURN_REFUND && APPROVED}），复位主单 {@code after_sale_status = NONE}。
     *
     * @param tenantId    所属租户主键
     * @param memberId    当前会员主键
     * @param afterSaleNo 售后单号
     * @return 更新后详情视图
     */
    public MallAfterSaleVO cancelAfterSale(long tenantId, long memberId, String afterSaleNo) {
        tenantGuardSupport.assertTenantAvailableAndDoublePackageGranted(tenantId);
        return lockSupport.executeWithAfterSaleLock(afterSaleNo, () -> executeInTransaction(() ->
                TenantContextHolder.runWithTenant(tenantId, () -> {
                    ExtMallAfterSale entity = requireOwnAfterSale(tenantId, memberId, afterSaleNo);
                    boolean canCancel = MallAfterSaleStatus.APPLIED.getCode().equals(entity.getStatus())
                            || (MallAfterSaleType.RETURN_REFUND.getCode().equals(entity.getAfterSaleType())
                            && MallAfterSaleStatus.APPROVED.getCode().equals(entity.getStatus()));
                    if (!canCancel) {
                        throw new BusinessException(ExtMallResultCode.AFTER_SALE_STATE_NOT_ALLOWED);
                    }
                    int updated = afterSaleMapper.update(
                            null,
                            Wrappers.<ExtMallAfterSale>lambdaUpdate()
                                    .eq(ExtMallAfterSale::getTenantId, tenantId)
                                    .eq(ExtMallAfterSale::getId, entity.getId())
                                    .eq(ExtMallAfterSale::getStatus, entity.getStatus())
                                    .set(ExtMallAfterSale::getStatus, MallAfterSaleStatus.CANCELED.getCode())
                    );
                    if (updated <= 0) {
                        throw new BusinessException(ExtMallResultCode.AFTER_SALE_STATE_NOT_ALLOWED);
                    }
                    orderMapper.update(
                            null,
                            Wrappers.<ExtMallOrder>lambdaUpdate()
                                    .eq(ExtMallOrder::getTenantId, tenantId)
                                    .eq(ExtMallOrder::getId, entity.getOrderId())
                                    .set(ExtMallOrder::getAfterSaleStatus, MallOrderAfterSaleStatus.NONE.getCode())
                    );
                    entity.setStatus(MallAfterSaleStatus.CANCELED.getCode());
                    return toVO(entity, loadOrderItems(tenantId, entity.getOrderId()));
                })
        ));
    }

    private void assertNoActiveAfterSale(long tenantId, ExtMallOrder order) {
        if (MallOrderAfterSaleStatus.IN_PROGRESS.getCode().equals(order.getAfterSaleStatus())) {
            throw new BusinessException(ExtMallResultCode.AFTER_SALE_DUPLICATE);
        }
        Long activeCount = afterSaleMapper.selectCount(
                Wrappers.<ExtMallAfterSale>lambdaQuery()
                        .eq(ExtMallAfterSale::getTenantId, tenantId)
                        .eq(ExtMallAfterSale::getOrderId, order.getId())
                        .in(ExtMallAfterSale::getStatus, MallAfterSaleStatus.ACTIVE_STATUSES)
        );
        if (activeCount != null && activeCount > 0) {
            throw new BusinessException(ExtMallResultCode.AFTER_SALE_DUPLICATE);
        }
    }

    private void validateOrderStateAndTypeMatch(ExtMallOrder order, MallAfterSaleType type) {
        String orderStatus = order.getStatus();
        if (MallOrderStatus.PENDING_SHIP.getCode().equals(orderStatus)) {
            if (type != MallAfterSaleType.REFUND_ONLY) {
                throw new BusinessException(ExtMallResultCode.AFTER_SALE_STATE_NOT_ALLOWED);
            }
            return;
        }
        if (MallOrderStatus.SHIPPED.getCode().equals(orderStatus)) {
            if (type != MallAfterSaleType.RETURN_REFUND) {
                throw new BusinessException(ExtMallResultCode.AFTER_SALE_STATE_NOT_ALLOWED);
            }
            return;
        }
        if (MallOrderStatus.COMPLETED.getCode().equals(orderStatus)) {
            if (type != MallAfterSaleType.RETURN_REFUND) {
                throw new BusinessException(ExtMallResultCode.AFTER_SALE_STATE_NOT_ALLOWED);
            }
            int windowDays = properties != null ? properties.getAfterSaleWindowDays() : 7;
            if (windowDays <= 0 || order.getReceiveTime() == null) {
                throw new BusinessException(ExtMallResultCode.AFTER_SALE_WINDOW_EXPIRED);
            }
            LocalDateTime now = LocalDateTime.now(clock != null ? clock : Clock.systemDefaultZone());
            if (now.isAfter(order.getReceiveTime().plusDays(windowDays))) {
                throw new BusinessException(ExtMallResultCode.AFTER_SALE_WINDOW_EXPIRED);
            }
            return;
        }
        throw new BusinessException(ExtMallResultCode.AFTER_SALE_STATE_NOT_ALLOWED);
    }

    private String validateAndEncodeEvidence(long tenantId, long memberId, List<String> rawKeys) {
        if (CollectionUtils.isEmpty(rawKeys)) {
            return "[]";
        }
        int maxCount = properties != null && properties.getLimits() != null
                ? properties.getLimits().getMaxAfterSaleEvidence()
                : 6;
        if (rawKeys.size() > maxCount) {
            throw new BusinessException(ExtMallResultCode.AFTER_SALE_EVIDENCE_INVALID);
        }
        List<String> validKeys = new ArrayList<>(rawKeys.size());
        for (String key : rawKeys) {
            validKeys.add(mediaStorageHelper.validatePersistableEvidenceKey(tenantId, memberId, key));
        }
        return JsonUtil.toJsonString(validKeys);
    }

    private ExtMallAfterSale requireOwnAfterSale(long tenantId, long memberId, String afterSaleNo) {
        ExtMallAfterSale entity = afterSaleMapper.selectOne(
                Wrappers.<ExtMallAfterSale>lambdaQuery()
                        .eq(ExtMallAfterSale::getTenantId, tenantId)
                        .eq(ExtMallAfterSale::getMemberId, memberId)
                        .eq(ExtMallAfterSale::getAfterSaleNo, afterSaleNo)
        );
        if (entity == null) {
            throw new BusinessException(ExtMallResultCode.AFTER_SALE_NOT_FOUND);
        }
        return entity;
    }

    private List<ExtMallOrderItem> loadOrderItems(long tenantId, Long orderId) {
        List<ExtMallOrderItem> items = orderItemMapper.selectList(
                Wrappers.<ExtMallOrderItem>lambdaQuery()
                        .eq(ExtMallOrderItem::getTenantId, tenantId)
                        .eq(ExtMallOrderItem::getOrderId, orderId)
                        .orderByAsc(ExtMallOrderItem::getId)
        );
        return items != null ? items : Collections.emptyList();
    }

    private Map<Long, List<ExtMallOrderItem>> loadOrderItemsMap(long tenantId, List<ExtMallAfterSale> rows) {
        List<Long> orderIds = rows.stream().map(ExtMallAfterSale::getOrderId).distinct().toList();
        List<ExtMallOrderItem> items = orderItemMapper.selectList(
                Wrappers.<ExtMallOrderItem>lambdaQuery()
                        .eq(ExtMallOrderItem::getTenantId, tenantId)
                        .in(ExtMallOrderItem::getOrderId, orderIds)
                        .orderByAsc(ExtMallOrderItem::getId)
        );
        if (CollectionUtils.isEmpty(items)) {
            return Collections.emptyMap();
        }
        Map<Long, List<ExtMallOrderItem>> map = new HashMap<>();
        for (ExtMallOrderItem item : items) {
            map.computeIfAbsent(item.getOrderId(), k -> new ArrayList<>()).add(item);
        }
        return map;
    }

    private MallAfterSaleVO toVO(ExtMallAfterSale entity, List<ExtMallOrderItem> items) {
        List<String> evidenceKeys = parseEvidenceKeys(entity.getEvidenceJson());
        List<String> evidenceUrls = evidenceKeys.stream()
                .map(mediaUrlResolver::resolvePrivateEvidenceUrl)
                .toList();
        List<MallOrderItemVO> itemVOs = items.stream()
                .map(i -> MallOrderItemVO.builder()
                        .id(i.getId())
                        .spuId(i.getSpuId())
                        .skuId(i.getSkuId())
                        .spuName(i.getSpuName())
                        .specLabel(i.getSpecLabel())
                        .imageKey(i.getImageUrl())
                        .imageUrl(mediaUrlResolver.resolvePublicUrl(i.getImageUrl()))
                        .unitPrice(i.getUnitPrice())
                        .qty(i.getQty())
                        .subtotal(i.getSubtotal())
                        .build())
                .toList();
        return MallAfterSaleVO.builder()
                .id(entity.getId())
                .afterSaleNo(entity.getAfterSaleNo())
                .orderId(entity.getOrderId())
                .orderNo(entity.getOrderNo())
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
                .refundFailReason(entity.getRefundFailReason())
                .refundTime(entity.getRefundTime())
                .createTime(entity.getCreateTime())
                .updateTime(entity.getUpdateTime())
                .items(itemVOs)
                .build();
    }

    static List<String> parseEvidenceKeys(String json) {
        if (!StringUtils.hasText(json)) {
            return Collections.emptyList();
        }
        List<String> parsed = JsonUtil.parseList(json, String.class);
        return parsed != null ? parsed : Collections.emptyList();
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
