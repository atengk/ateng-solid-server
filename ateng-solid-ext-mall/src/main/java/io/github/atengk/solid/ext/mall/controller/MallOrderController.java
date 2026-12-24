package io.github.atengk.solid.ext.mall.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.boot.web.idempotent.annotation.Idempotent;
import io.github.atengk.boot.web.util.IpUtil;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.spi.pay.PayUnifiedOrderResult;
import io.github.atengk.solid.ext.mall.request.MallOrderCreateRequest;
import io.github.atengk.solid.ext.mall.request.MallOrderMockPayRequest;
import io.github.atengk.solid.ext.mall.request.MallOrderPageQuery;
import io.github.atengk.solid.ext.mall.request.MallOrderPayRequest;
import io.github.atengk.solid.ext.mall.request.MallOrderPreviewRequest;
import io.github.atengk.solid.ext.mall.service.MallOrderPayService;
import io.github.atengk.solid.ext.mall.service.MallOrderService;
import io.github.atengk.solid.ext.mall.vo.MallMockPayResultVO;
import io.github.atengk.solid.ext.mall.vo.MallOrderPreviewVO;
import io.github.atengk.solid.ext.mall.vo.MallOrderVO;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * C 端会员订单与支付受保护控制器（路由前缀：{@code /app/mall/orders}，零 {@code @Anonymous}、零 {@code @OperateLog}）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@RestController
@RequestMapping("/app/mall/orders")
@SaCheckLogin(type = SolidConstants.APP_LOGIN_TYPE)
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.mall", name = "enabled", havingValue = "true")
public class MallOrderController {

    private final MallOrderService orderService;
    private final MallOrderPayService orderPayService;

    /**
     * 结算预览（支持 {@code CART}/{@code DIRECT_BUY}，返回支付能力位）。
     *
     * @param request 预览参数
     * @return 预览结果
     */
    @PostMapping("/preview")
    public Result<MallOrderPreviewVO> preview(@Valid @RequestBody MallOrderPreviewRequest request) {
        return Result.success(orderService.previewOrder(currentTenantId(), currentMemberId(), request));
    }

    /**
     * 提交订单（叠加 {@code @Idempotent} 与可选 {@code clientOrderToken} 防重、防跳价与有序原子扣库）。
     *
     * @param request 下单参数
     * @return 创建成功的订单视图
     */
    @Idempotent
    @PostMapping
    public Result<MallOrderVO> create(@Valid @RequestBody MallOrderCreateRequest request) {
        return Result.success(orderService.createOrder(currentTenantId(), currentMemberId(), request));
    }

    /**
     * 分页查询当前会员本人订单列表。
     *
     * @param query 分页与状态筛选参数
     * @return 标准分页结果
     */
    @GetMapping("/page")
    public Result<PageResult<MallOrderVO>> page(@Valid MallOrderPageQuery query) {
        return Result.success(orderService.pageMemberOrders(currentTenantId(), currentMemberId(), query));
    }

    /**
     * 查询当前会员本人订单详情（含惰性过期检查与收银能力位）。
     *
     * @param orderNo 商城订单号
     * @return 订单详情视图
     */
    @GetMapping("/{orderNo}")
    public Result<MallOrderVO> detail(@PathVariable String orderNo) {
        return Result.success(orderService.getMemberOrderDetail(currentTenantId(), currentMemberId(), orderNo));
    }

    /**
     * 买家取消未支付订单（先查后关并原子回补库存）。
     *
     * @param orderNo 商城订单号
     * @return 更新后订单视图
     */
    @PostMapping("/{orderNo}/cancel")
    public Result<MallOrderVO> cancel(@PathVariable String orderNo) {
        return Result.success(orderService.cancelMemberOrder(currentTenantId(), currentMemberId(), orderNo));
    }

    /**
     * 买家确认收货（仅 {@code SHIPPED} 且无进行中售后允许）。
     *
     * @param orderNo 商城订单号
     * @return 更新后订单视图
     */
    @PostMapping("/{orderNo}/confirm-receive")
    public Result<MallOrderVO> confirmReceive(@PathVariable String orderNo) {
        return Result.success(orderService.confirmReceive(currentTenantId(), currentMemberId(), orderNo));
    }

    /**
     * 发起或重拉订单支付（换渠道先查关旧支付单，微信 {@code JSAPI} 自动提取 {@code openId}）。
     *
     * @param orderNo     商城订单号
     * @param request     支付参数
     * @param headerAppId 可选请求头 {@code X-Mp-App-Id}
     * @param httpRequest 当前 HTTP 请求（用于提取客户端 IP）
     * @return 统一支付调起凭据
     */
    @PostMapping("/{orderNo}/pay")
    public Result<PayUnifiedOrderResult> pay(
            @PathVariable String orderNo,
            @Valid @RequestBody MallOrderPayRequest request,
            @RequestHeader(value = SolidConstants.MP_APP_ID_HEADER_NAME, required = false) String headerAppId,
            HttpServletRequest httpRequest
    ) {
        String clientIp = IpUtil.getClientIp(httpRequest);
        return Result.success(orderPayService.initiatePay(
                currentTenantId(), currentMemberId(), orderNo, request, headerAppId, clientIp
        ));
    }

    /**
     * 非生产环境受控模拟确认支付（穿透真实 HMAC 回调与结算闭环）。
     *
     * @param orderNo     商城订单号
     * @param request     可选备注
     * @param httpRequest 当前 HTTP 请求
     * @return 模拟确认结果
     */
    @PostMapping("/{orderNo}/mock-pay")
    public Result<MallMockPayResultVO> mockPay(
            @PathVariable String orderNo,
            @Valid @RequestBody(required = false) MallOrderMockPayRequest request,
            HttpServletRequest httpRequest
    ) {
        String clientIp = IpUtil.getClientIp(httpRequest);
        return Result.success(orderPayService.confirmMockPay(
                currentTenantId(), currentMemberId(), orderNo, request, clientIp
        ));
    }

    private static long currentMemberId() {
        return LoginHelper.getUserIdAsLong(SolidConstants.APP_LOGIN_TYPE);
    }

    private static long currentTenantId() {
        String tenantId = LoginHelper.getTenantId(SolidConstants.APP_LOGIN_TYPE);
        return StringUtils.hasText(tenantId) ? Long.parseLong(tenantId.trim()) : SolidConstants.PLATFORM_TENANT_ID;
    }
}
