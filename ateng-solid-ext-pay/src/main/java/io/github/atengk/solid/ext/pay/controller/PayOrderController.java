package io.github.atengk.solid.ext.pay.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.pay.request.PayOrderCloseRequest;
import io.github.atengk.solid.ext.pay.request.PayOrderPageQuery;
import io.github.atengk.solid.ext.pay.service.PayTradeAdminService;
import io.github.atengk.solid.ext.pay.vo.PayOrderDetailVO;
import io.github.atengk.solid.ext.pay.vo.PayOrderPageItemVO;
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
 * 支付订单台账与查单关单管理控制器（路由前缀：{@code /admin/ext/pay/orders}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RestController
@RequestMapping("/admin/ext/pay/orders")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.pay", name = "enabled", havingValue = "true")
public class PayOrderController {

    private final PayTradeAdminService tradeAdminService;

    /**
     * 分页查询当前租户支付订单列表。
     *
     * @param query 分页与筛选参数
     * @return 标准分页视图
     */
    @SaCheckPermission("ext:pay:order:query")
    @GetMapping("/page")
    public Result<PageResult<PayOrderPageItemVO>> page(@Valid PayOrderPageQuery query) {
        return Result.success(tradeAdminService.pageOrders(query));
    }

    /**
     * 查询支付订单详情（含关联退款单列表与可退余额）。
     *
     * @param id 订单主键
     * @return 订单详情视图
     */
    @SaCheckPermission("ext:pay:order:query")
    @GetMapping("/{id:\\d+}")
    public Result<PayOrderDetailVO> detail(@PathVariable Long id) {
        return Result.success(tradeAdminService.getOrderDetail(id));
    }

    /**
     * 主动向支付渠道查单并同步最新交易状态。
     *
     * @param id 订单主键
     * @return 同步后的订单详情
     */
    @SaCheckPermission("ext:pay:order:operate")
    @OperateLog(module = "支付中心", type = OperateTypeEnum.UPDATE, description = "主动同步支付订单状态")
    @PostMapping("/{id:\\d+}/sync")
    public Result<PayOrderDetailVO> sync(@PathVariable Long id) {
        return Result.success(tradeAdminService.syncOrder(id));
    }

    /**
     * 手动关闭 {@code WAITING} 支付订单（先查确认未付再关单）。
     *
     * @param id      订单主键
     * @param request 可选关单原因
     * @return 关单后的订单详情
     */
    @SaCheckPermission("ext:pay:order:operate")
    @OperateLog(module = "支付中心", type = OperateTypeEnum.UPDATE, description = "手动关闭支付订单")
    @PostMapping("/{id:\\d+}/close")
    public Result<PayOrderDetailVO> close(
            @PathVariable Long id,
            @Valid @RequestBody(required = false) PayOrderCloseRequest request
    ) {
        return Result.success(tradeAdminService.closeOrder(id, request));
    }
}
