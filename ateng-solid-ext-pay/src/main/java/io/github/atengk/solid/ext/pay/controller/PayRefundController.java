package io.github.atengk.solid.ext.pay.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.pay.request.PayRefundCreateRequest;
import io.github.atengk.solid.ext.pay.request.PayRefundPageQuery;
import io.github.atengk.solid.ext.pay.service.PayTradeAdminService;
import io.github.atengk.solid.ext.pay.vo.PayRefundItemVO;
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
 * 支付退款单台账与原路退款管理控制器（路由前缀：{@code /admin/ext/pay/refunds}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RestController
@RequestMapping("/admin/ext/pay/refunds")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.pay", name = "enabled", havingValue = "true")
public class PayRefundController {

    private final PayTradeAdminService tradeAdminService;

    /**
     * 分页查询当前租户退款单列表。
     *
     * @param query 分页与筛选参数
     * @return 标准分页视图
     */
    @SaCheckPermission("ext:pay:refund:query")
    @GetMapping("/page")
    public Result<PageResult<PayRefundItemVO>> page(@Valid PayRefundPageQuery query) {
        return Result.success(tradeAdminService.pageRefunds(query));
    }

    /**
     * 查询指定退款单详情。
     *
     * @param id 退款单主键
     * @return 退款单详情视图
     */
    @SaCheckPermission("ext:pay:refund:query")
    @GetMapping("/{id:\\d+}")
    public Result<PayRefundItemVO> detail(@PathVariable Long id) {
        return Result.success(tradeAdminService.getRefundDetail(id));
    }

    /**
     * 发起原路退款（单订单互斥锁三段式防超退）。
     *
     * @param request 退款申请参数
     * @return 创建并同步后的退款单详情
     */
    @SaCheckPermission("ext:pay:refund:create")
    @OperateLog(module = "支付中心", type = OperateTypeEnum.INSERT, description = "发起原路退款")
    @PostMapping
    public Result<PayRefundItemVO> create(@Valid @RequestBody PayRefundCreateRequest request) {
        return Result.success(tradeAdminService.createRefund(request));
    }

    /**
     * 向支付渠道主动查询并同步 {@code PENDING} 退款单终态。
     *
     * @param id 退款单主键
     * @return 同步后的退款单详情
     */
    @SaCheckPermission("ext:pay:refund:query")
    @PostMapping("/{id:\\d+}/sync")
    public Result<PayRefundItemVO> sync(@PathVariable Long id) {
        return Result.success(tradeAdminService.syncRefund(id));
    }
}
