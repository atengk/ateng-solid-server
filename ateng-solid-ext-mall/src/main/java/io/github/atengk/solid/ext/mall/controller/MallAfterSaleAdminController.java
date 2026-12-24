package io.github.atengk.solid.ext.mall.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.mall.request.MallAfterSaleAdminPageQuery;
import io.github.atengk.solid.ext.mall.request.MallAfterSaleAuditRequest;
import io.github.atengk.solid.ext.mall.service.MallAfterSaleAdminService;
import io.github.atengk.solid.ext.mall.vo.MallAfterSaleAdminDetailVO;
import io.github.atengk.solid.ext.mall.vo.MallAfterSaleAdminPageItemVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台商城整单售后退款管理控制器（路由前缀：{@code /admin/ext/mall/after-sales}）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@RestController
@RequestMapping("/admin/ext/mall/after-sales")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.mall", name = "enabled", havingValue = "true")
public class MallAfterSaleAdminController {

    private final MallAfterSaleAdminService afterSaleAdminService;

    /**
     * 分页查询后台售后退款台账。
     *
     * @param query 分页与筛选参数
     * @return 标准分页结果
     */
    @SaCheckPermission("ext:mall:after-sale:list")
    @GetMapping("/page")
    public Result<PageResult<MallAfterSaleAdminPageItemVO>> page(@Valid MallAfterSaleAdminPageQuery query) {
        return Result.success(afterSaleAdminService.pageAfterSales(query));
    }

    /**
     * 查询售后详情（含 2 小时预签名私有凭证与订单明文快照）。
     *
     * @param id 售后单主键
     * @return 售后详情视图
     */
    @SaCheckPermission("ext:mall:after-sale:query")
    @GetMapping("/{id:\\d+}")
    public Result<MallAfterSaleAdminDetailVO> detail(@PathVariable Long id) {
        return Result.success(afterSaleAdminService.getAfterSaleDetail(id));
    }

    /**
     * 审核售后申请（{@code REFUND_ONLY} 同意直退，{@code RETURN_REFUND} 同意待收货，驳回复位主单 {@code NONE}）。
     *
     * @param id      售后单主键
     * @param request 审核参数
     * @return 最新售后详情视图
     */
    @SaCheckPermission("ext:mall:after-sale:audit")
    @OperateLog(module = "商城管理", type = OperateTypeEnum.UPDATE, description = "审核商城售后申请")
    @PostMapping("/{id:\\d+}/audit")
    public Result<MallAfterSaleAdminDetailVO> audit(
            @PathVariable Long id,
            @Valid @RequestBody MallAfterSaleAuditRequest request
    ) {
        return Result.success(afterSaleAdminService.auditAfterSale(id, request));
    }

    /**
     * 确认退货并触发原路退款（退款完成后不自动回补库存）。
     *
     * @param id 售后单主键
     * @return 最新售后详情视图
     */
    @SaCheckPermission("ext:mall:after-sale:confirm-receive")
    @OperateLog(module = "商城管理", type = OperateTypeEnum.UPDATE, description = "确认收到退货并触发退款")
    @PostMapping("/{id:\\d+}/confirm-receive")
    public Result<MallAfterSaleAdminDetailVO> confirmReceive(@PathVariable Long id) {
        return Result.success(afterSaleAdminService.confirmReceiveAndRefund(id));
    }

    /**
     * 手动主动同步 {@code REFUNDING} 退款状态。
     *
     * @param id 售后单主键
     * @return 最新售后详情视图
     */
    @SaCheckPermission("ext:mall:after-sale:sync-refund")
    @OperateLog(module = "商城管理", type = OperateTypeEnum.OTHER, description = "手动同步商城退款状态")
    @PostMapping("/{id:\\d+}/sync-refund")
    public Result<MallAfterSaleAdminDetailVO> syncRefund(@PathVariable Long id) {
        return Result.success(afterSaleAdminService.syncRefundStatus(id));
    }
}
