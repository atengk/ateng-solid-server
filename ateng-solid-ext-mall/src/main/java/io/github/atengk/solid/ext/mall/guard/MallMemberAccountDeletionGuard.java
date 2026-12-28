package io.github.atengk.solid.ext.mall.guard;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.common.spi.member.MemberAccountDeletionGuard;
import io.github.atengk.solid.common.spi.member.MemberDeletionBlockResult;
import io.github.atengk.solid.ext.mall.entity.ExtMallAfterSale;
import io.github.atengk.solid.ext.mall.entity.ExtMallOrder;
import io.github.atengk.solid.ext.mall.enums.MallAfterSaleStatus;
import io.github.atengk.solid.ext.mall.enums.MallOrderStatus;
import io.github.atengk.solid.ext.mall.mapper.ExtMallAfterSaleMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallOrderMapper;
import lombok.RequiredArgsConstructor;

/**
 * 商城域会员即时自助注销前置阻断守卫。
 * <p>
 * 仅依赖共享 {@link MemberAccountDeletionGuard} SPI 与商城自身 Mapper，对 {@code ext-member-storage} 保持零编译耦合；
 * 当目标租户下该会员仍存在未完结订单（待支付/待发货/已发货）或进行中售后（已申请/已同意/退款中）时阻断注销。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-28
 */
@RequiredArgsConstructor
public class MallMemberAccountDeletionGuard implements MemberAccountDeletionGuard {

    /**
     * 存在未完结商城订单时的用户可读阻断文案
     */
    public static final String ACTIVE_ORDER_BLOCK_REASON = "存在未完结的商城订单，请待订单完成或关闭后再注销账号";

    /**
     * 存在进行中商城售后时的用户可读阻断文案
     */
    public static final String ACTIVE_AFTER_SALE_BLOCK_REASON = "存在进行中的商城售后单据，请待售后处理完成后再注销账号";

    private final ExtMallOrderMapper orderMapper;
    private final ExtMallAfterSaleMapper afterSaleMapper;

    /**
     * 校验指定租户下会员是否存在在途未完结订单或进行中售后单据。
     *
     * @param tenantId 目标租户主键ID
     * @param memberId 目标会员主键ID
     * @return 命中在途交易返回阻断结果及明确中文原因，否则返回放行结果
     */
    @Override
    public MemberDeletionBlockResult checkCanDelete(Long tenantId, Long memberId) {
        if (tenantId == null || memberId == null) {
            return MemberDeletionBlockResult.allowed();
        }
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            // 1. 优先检测未完结主订单（PENDING_PAY / PENDING_SHIP / SHIPPED），命中立即短路返回
            Long activeOrderCount = orderMapper.selectCount(Wrappers.<ExtMallOrder>lambdaQuery()
                    .eq(ExtMallOrder::getTenantId, tenantId)
                    .eq(ExtMallOrder::getMemberId, memberId)
                    .in(ExtMallOrder::getStatus, MallOrderStatus.ACTIVE_STATUSES));
            if (activeOrderCount != null && activeOrderCount > 0L) {
                return MemberDeletionBlockResult.blocked(ACTIVE_ORDER_BLOCK_REASON);
            }

            // 2. 再检测进行中售后单据（APPLIED / APPROVED / REFUNDING），避免退款/退货在途中丢失身份关联
            Long activeAfterSaleCount = afterSaleMapper.selectCount(Wrappers.<ExtMallAfterSale>lambdaQuery()
                    .eq(ExtMallAfterSale::getTenantId, tenantId)
                    .eq(ExtMallAfterSale::getMemberId, memberId)
                    .in(ExtMallAfterSale::getStatus, MallAfterSaleStatus.ACTIVE_STATUSES));
            if (activeAfterSaleCount != null && activeAfterSaleCount > 0L) {
                return MemberDeletionBlockResult.blocked(ACTIVE_AFTER_SALE_BLOCK_REASON);
            }

            return MemberDeletionBlockResult.allowed();
        });
    }
}
