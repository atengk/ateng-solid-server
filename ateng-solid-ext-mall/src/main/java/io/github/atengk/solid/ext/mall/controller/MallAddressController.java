package io.github.atengk.solid.ext.mall.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.mall.request.MallAddressSaveRequest;
import io.github.atengk.solid.ext.mall.service.MallAddressService;
import io.github.atengk.solid.ext.mall.vo.MallAddressVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * C 端会员收货地址受保护控制器（路由前缀：{@code /app/mall/addresses}，零 {@code @Anonymous}、零 {@code @OperateLog}）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@RestController
@RequestMapping("/app/mall/addresses")
@SaCheckLogin(type = SolidConstants.APP_LOGIN_TYPE)
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.mall", name = "enabled", havingValue = "true")
public class MallAddressController {

    private final MallAddressService addressService;

    /**
     * 获取当前会员收货地址列表（本人编辑返回明文手机号）。
     *
     * @return 地址列表
     */
    @GetMapping
    public Result<List<MallAddressVO>> list() {
        return Result.success(addressService.listAddresses(currentTenantId(), currentMemberId()));
    }

    /**
     * 新增收货地址（上限 20 条，首条自动默认）。
     *
     * @param request 新增参数
     * @return 新增地址视图
     */
    @PostMapping
    public Result<MallAddressVO> create(@Valid @RequestBody MallAddressSaveRequest request) {
        return Result.success(addressService.createAddress(currentTenantId(), currentMemberId(), request));
    }

    /**
     * 编辑本人收货地址。
     *
     * @param id      地址主键
     * @param request 编辑参数
     * @return 更新地址视图
     */
    @PutMapping("/{id:\\d+}")
    public Result<MallAddressVO> update(
            @PathVariable Long id,
            @Valid @RequestBody MallAddressSaveRequest request
    ) {
        return Result.success(addressService.updateAddress(currentTenantId(), currentMemberId(), id, request));
    }

    /**
     * 设为默认收货地址（同事务互斥清除旧默认）。
     *
     * @param id 地址主键
     * @return 更新地址视图
     */
    @PutMapping("/{id:\\d+}/default")
    public Result<MallAddressVO> setDefault(@PathVariable Long id) {
        return Result.success(addressService.setDefault(currentTenantId(), currentMemberId(), id));
    }

    /**
     * 删除本人收货地址（删默认地址不报错）。
     *
     * @param id 地址主键
     * @return 空成功响应
     */
    @DeleteMapping("/{id:\\d+}")
    public Result<Void> delete(@PathVariable Long id) {
        addressService.deleteAddress(currentTenantId(), currentMemberId(), id);
        return Result.success();
    }

    private static long currentMemberId() {
        return LoginHelper.getUserIdAsLong(SolidConstants.APP_LOGIN_TYPE);
    }

    private static long currentTenantId() {
        String tenantId = LoginHelper.getTenantId(SolidConstants.APP_LOGIN_TYPE);
        return StringUtils.hasText(tenantId) ? Long.parseLong(tenantId.trim()) : SolidConstants.PLATFORM_TENANT_ID;
    }
}
