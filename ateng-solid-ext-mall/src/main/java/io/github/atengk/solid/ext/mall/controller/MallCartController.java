package io.github.atengk.solid.ext.mall.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.mall.request.MallCartAddRequest;
import io.github.atengk.solid.ext.mall.request.MallCartDeleteRequest;
import io.github.atengk.solid.ext.mall.request.MallCartUpdateRequest;
import io.github.atengk.solid.ext.mall.service.MallCartService;
import io.github.atengk.solid.ext.mall.vo.MallCartVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * C 端会员购物车受保护控制器（路由前缀：{@code /app/mall/cart}，零 {@code @Anonymous}、零 {@code @OperateLog}）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@RestController
@RequestMapping("/app/mall/cart")
@SaCheckLogin(type = SolidConstants.APP_LOGIN_TYPE)
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.mall", name = "enabled", havingValue = "true")
public class MallCartController {

    private final MallCartService cartService;

    /**
     * 获取当前会员购物车明细与有效勾选汇总。
     *
     * @return 购物车聚合视图
     */
    @GetMapping
    public Result<MallCartVO> getCart() {
        return Result.success(cartService.getCart(currentTenantId(), currentMemberId()));
    }

    /**
     * 向购物车添加或累加指定 SKU。
     *
     * @param request 加购请求
     * @return 更新后购物车视图
     */
    @PostMapping("/items")
    public Result<MallCartVO> addItem(@Valid @RequestBody MallCartAddRequest request) {
        return Result.success(cartService.addItem(currentTenantId(), currentMemberId(), request));
    }

    /**
     * 修改单条购物车数量/勾选状态，或批量全选/取消全选。
     *
     * @param request 更新请求
     * @return 更新后购物车视图
     */
    @PutMapping("/items")
    public Result<MallCartVO> updateItems(@Valid @RequestBody MallCartUpdateRequest request) {
        return Result.success(cartService.updateItems(currentTenantId(), currentMemberId(), request));
    }

    /**
     * 物理删除指定 SKU 购物车记录。
     *
     * @param request 删除请求
     * @return 更新后购物车视图
     */
    @DeleteMapping("/items")
    public Result<MallCartVO> deleteItems(@Valid @RequestBody MallCartDeleteRequest request) {
        return Result.success(cartService.deleteItems(currentTenantId(), currentMemberId(), request));
    }

    private static long currentMemberId() {
        return LoginHelper.getUserIdAsLong(SolidConstants.APP_LOGIN_TYPE);
    }

    private static long currentTenantId() {
        String tenantId = LoginHelper.getTenantId(SolidConstants.APP_LOGIN_TYPE);
        return StringUtils.hasText(tenantId) ? Long.parseLong(tenantId.trim()) : SolidConstants.PLATFORM_TENANT_ID;
    }
}
