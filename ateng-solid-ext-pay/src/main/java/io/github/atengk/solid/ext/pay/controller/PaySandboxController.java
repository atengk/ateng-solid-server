package io.github.atengk.solid.ext.pay.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.pay.request.PaySandboxMockNotifyRequest;
import io.github.atengk.solid.ext.pay.request.PaySandboxOrderCreateRequest;
import io.github.atengk.solid.ext.pay.service.PaySandboxService;
import io.github.atengk.solid.ext.pay.vo.PaySandboxMockNotifyVO;
import io.github.atengk.solid.ext.pay.vo.PaySandboxOrderVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 支付中心沙箱收银测试与 {@code MOCK} 闭环演练控制器（路由前缀：{@code /admin/ext/pay/sandbox}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RestController
@RequestMapping("/admin/ext/pay/sandbox")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.pay", name = "enabled", havingValue = "true")
public class PaySandboxController {

    private final PaySandboxService sandboxService;

    /**
     * 发起沙箱测试收单（真实微信/支付宝通道强制单笔上限 {@code 1.00} 元）。
     *
     * @param request 沙箱试单参数
     * @return 试单凭据视图
     */
    @SaCheckPermission("ext:pay:sandbox:test")
    @OperateLog(module = "支付中心", type = OperateTypeEnum.INSERT, description = "沙箱收银测试下单")
    @PostMapping("/create-order")
    public Result<PaySandboxOrderVO> createOrder(@Valid @RequestBody PaySandboxOrderCreateRequest request) {
        return Result.success(sandboxService.createSandboxOrder(request));
    }

    /**
     * 仅针对 {@code MOCK} 商户订单代签触发模拟支付/关单/退款异步回调。
     *
     * @param request 模拟触发参数
     * @return 回调应答与订单最新状态
     */
    @SaCheckPermission("ext:pay:sandbox:test")
    @OperateLog(module = "支付中心", type = OperateTypeEnum.UPDATE, description = "沙箱触发MOCK模拟回调")
    @PostMapping("/mock-notify")
    public Result<PaySandboxMockNotifyVO> triggerMockNotify(
            @Valid @RequestBody PaySandboxMockNotifyRequest request
    ) {
        return Result.success(sandboxService.triggerMockNotify(request));
    }
}
