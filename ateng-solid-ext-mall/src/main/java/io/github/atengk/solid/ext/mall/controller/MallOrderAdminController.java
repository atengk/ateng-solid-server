package io.github.atengk.solid.ext.mall.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.mall.request.MallOrderAdminPageQuery;
import io.github.atengk.solid.ext.mall.request.MallOrderRemarkRequest;
import io.github.atengk.solid.ext.mall.request.MallOrderShipRequest;
import io.github.atengk.solid.ext.mall.service.MallOrderAdminService;
import io.github.atengk.solid.ext.mall.vo.MallOrderAdminDetailVO;
import io.github.atengk.solid.ext.mall.vo.MallOrderAdminPageItemVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台商城订单履约管理控制器（路由前缀：{@code /admin/ext/mall/orders}）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@RestController
@RequestMapping("/admin/ext/mall/orders")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.mall", name = "enabled", havingValue = "true")
public class MallOrderAdminController {

    private final MallOrderAdminService orderAdminService;

    /**
     * 分页查询商城订单（支持精确收货手机号筛选，出参手机号动态脱敏）。
     *
     * @param query 分页与筛选参数
     * @return 标准分页结果
     */
    @SaCheckPermission("ext:mall:order:list")
    @GetMapping("/page")
    public Result<PageResult<MallOrderAdminPageItemVO>> page(@Valid MallOrderAdminPageQuery query) {
        return Result.success(orderAdminService.pageOrders(query));
    }

    /**
     * 查询商城订单详情（遵循 ADR-0007 返回明文收货手机号与不可变明细）。
     *
     * @param id 订单主键
     * @return 订单详情视图
     */
    @SaCheckPermission("ext:mall:order:query")
    @GetMapping("/{id:\\d+}")
    public Result<MallOrderAdminDetailVO> detail(@PathVariable Long id) {
        return Result.success(orderAdminService.getOrderDetail(id));
    }

    /**
     * 后台订单发货（仅 {@code PENDING_SHIP} 且无进行中售后允许）。
     *
     * @param id      订单主键
     * @param request 物流公司与单号
     * @return 更新后详情视图
     */
    @SaCheckPermission("ext:mall:order:ship")
    @OperateLog(module = "商城管理", type = OperateTypeEnum.UPDATE, description = "商城订单发货")
    @PostMapping("/{id:\\d+}/ship")
    public Result<MallOrderAdminDetailVO> ship(
            @PathVariable Long id,
            @Valid @RequestBody MallOrderShipRequest request
    ) {
        return Result.success(orderAdminService.shipOrder(id, request));
    }

    /**
     * 修正已发货订单的物流信息（确认收货前允许）。
     *
     * @param id      订单主键
     * @param request 新物流信息
     * @return 更新后详情视图
     */
    @SaCheckPermission("ext:mall:order:ship")
    @OperateLog(module = "商城管理", type = OperateTypeEnum.UPDATE, description = "修正商城订单物流")
    @PutMapping("/{id:\\d+}/logistics")
    public Result<MallOrderAdminDetailVO> updateLogistics(
            @PathVariable Long id,
            @Valid @RequestBody MallOrderShipRequest request
    ) {
        return Result.success(orderAdminService.updateLogistics(id, request));
    }

    /**
     * 更新订单商家备注。
     *
     * @param id      订单主键
     * @param request 备注参数
     * @return 更新后详情视图
     */
    @SaCheckPermission("ext:mall:order:remark")
    @OperateLog(module = "商城管理", type = OperateTypeEnum.UPDATE, description = "更新商城订单商家备注")
    @PutMapping("/{id:\\d+}/remark")
    public Result<MallOrderAdminDetailVO> updateRemark(
            @PathVariable Long id,
            @Valid @RequestBody MallOrderRemarkRequest request
    ) {
        return Result.success(orderAdminService.updateRemark(id, request));
    }
}
