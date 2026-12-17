package io.github.atengk.solid.ext.pay.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.pay.request.PayMerchantCreateRequest;
import io.github.atengk.solid.ext.pay.request.PayMerchantPageQuery;
import io.github.atengk.solid.ext.pay.request.PayMerchantStatusUpdateRequest;
import io.github.atengk.solid.ext.pay.request.PayMerchantUpdateRequest;
import io.github.atengk.solid.ext.pay.service.PayMerchantService;
import io.github.atengk.solid.ext.pay.vo.PayMerchantDetailVO;
import io.github.atengk.solid.ext.pay.vo.PayMerchantOptionVO;
import io.github.atengk.solid.ext.pay.vo.PayMerchantPageItemVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 支付中心多租户商户通道配置管理控制器（路由前缀：{@code /admin/ext/pay/merchants}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RestController
@RequestMapping("/admin/ext/pay/merchants")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.pay", name = "enabled", havingValue = "true")
public class PayMerchantController {

    private final PayMerchantService payMerchantService;

    /**
     * 分页查询当前租户支付商户列表（仅返脱敏配置状态与掩码摘要）。
     *
     * @param query 分页与筛选参数
     * @return 标准分页视图
     */
    @SaCheckPermission("ext:pay:merchant:query")
    @GetMapping("/page")
    public Result<PageResult<PayMerchantPageItemVO>> page(@Valid PayMerchantPageQuery query) {
        return Result.success(payMerchantService.pageMerchants(query));
    }

    /**
     * 查询当前租户启用态商户下拉选项。
     *
     * @param channelType 可选支付渠道类型过滤
     * @return 启用商户精简列表
     */
    @SaCheckPermission("ext:pay:merchant:query")
    @GetMapping("/options")
    public Result<List<PayMerchantOptionVO>> options(@RequestParam(required = false) String channelType) {
        return Result.success(payMerchantService.listMerchantOptions(channelType));
    }

    /**
     * 查询指定支付商户详情（含公开配置、脱敏状态与只读完整回调 URL）。
     *
     * @param id 商户主键
     * @return 商户详情视图
     */
    @SaCheckPermission("ext:pay:merchant:query")
    @GetMapping("/{id:\\d+}")
    public Result<PayMerchantDetailVO> detail(@PathVariable Long id) {
        return Result.success(payMerchantService.getMerchantDetail(id));
    }

    /**
     * 新增支付商户配置。
     *
     * @param request 新增参数
     * @return 创建后的商户详情视图
     */
    @SaCheckPermission("ext:pay:merchant:manage")
    @OperateLog(module = "支付中心", type = OperateTypeEnum.INSERT, description = "新增支付商户")
    @PostMapping
    public Result<PayMerchantDetailVO> create(@Valid @RequestBody PayMerchantCreateRequest request) {
        return Result.success(payMerchantService.createMerchant(request));
    }

    /**
     * 编辑支付商户配置（编码与渠道不可变，凭据留空保持原值，切换模式自动清除旧密文）。
     *
     * @param id      商户主键
     * @param request 编辑参数
     * @return 更新后的商户详情视图
     */
    @SaCheckPermission("ext:pay:merchant:manage")
    @OperateLog(module = "支付中心", type = OperateTypeEnum.UPDATE, description = "编辑支付商户")
    @PutMapping("/{id:\\d+}")
    public Result<PayMerchantDetailVO> update(
            @PathVariable Long id,
            @Valid @RequestBody PayMerchantUpdateRequest request
    ) {
        return Result.success(payMerchantService.updateMerchant(id, request));
    }

    /**
     * 切换支付商户启停状态并广播集群缓存热驱逐。
     *
     * @param id      商户主键
     * @param request 状态参数
     * @return 更新后的商户详情视图
     */
    @SaCheckPermission("ext:pay:merchant:manage")
    @OperateLog(module = "支付中心", type = OperateTypeEnum.UPDATE, description = "切换支付商户状态")
    @PutMapping("/{id:\\d+}/status")
    public Result<PayMerchantDetailVO> updateStatus(
            @PathVariable Long id,
            @Valid @RequestBody PayMerchantStatusUpdateRequest request
    ) {
        return Result.success(payMerchantService.updateMerchantStatus(id, request));
    }

    /**
     * 独立轮换 24 位防伪回调令牌并即时驱逐旧令牌路由缓存。
     *
     * @param id 商户主键
     * @return 更新后的商户详情视图
     */
    @SaCheckPermission("ext:pay:merchant:manage")
    @OperateLog(module = "支付中心", type = OperateTypeEnum.UPDATE, description = "轮换支付商户回调令牌")
    @PostMapping("/{id:\\d+}/rotate-notify-token")
    public Result<PayMerchantDetailVO> rotateNotifyToken(@PathVariable Long id) {
        return Result.success(payMerchantService.rotateNotifyToken(id));
    }

    /**
     * 软删无历史交易或退款单的支付商户（支持逗号分隔批量 ID）。
     *
     * @param ids 逗号分隔的商户主键
     * @return 空成功响应
     */
    @SaCheckPermission("ext:pay:merchant:manage")
    @OperateLog(module = "支付中心", type = OperateTypeEnum.DELETE, description = "删除支付商户")
    @DeleteMapping("/{ids}")
    public Result<Void> delete(@PathVariable String ids) {
        payMerchantService.deleteMerchants(ids);
        return Result.success();
    }
}
