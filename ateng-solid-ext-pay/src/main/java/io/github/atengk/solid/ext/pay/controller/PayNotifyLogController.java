package io.github.atengk.solid.ext.pay.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.pay.request.PayNotifyLogPageQuery;
import io.github.atengk.solid.ext.pay.service.PayNotifyService;
import io.github.atengk.solid.ext.pay.vo.PayNotifyLogDetailVO;
import io.github.atengk.solid.ext.pay.vo.PayNotifyLogPageItemVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 支付异步回调通知日志只读查询与受控重放控制器（路由前缀：{@code /admin/ext/pay/notify-logs}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RestController
@RequestMapping("/admin/ext/pay/notify-logs")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.pay", name = "enabled", havingValue = "true")
public class PayNotifyLogController {

    private final PayNotifyService payNotifyService;

    /**
     * 分页查询当前租户异步回调通知日志。
     *
     * @param query 分页与筛选参数
     * @return 标准分页视图
     */
    @SaCheckPermission("ext:pay:notify:query")
    @GetMapping("/page")
    public Result<PageResult<PayNotifyLogPageItemVO>> page(@Valid PayNotifyLogPageQuery query) {
        return Result.success(payNotifyService.pageNotifyLogs(query));
    }

    /**
     * 查询异步回调通知日志详情（含白名单请求头与截断报文快照）。
     *
     * @param id 日志主键
     * @return 通知日志详情视图
     */
    @SaCheckPermission("ext:pay:notify:query")
    @GetMapping("/{id:\\d+}")
    public Result<PayNotifyLogDetailVO> detail(@PathVariable Long id) {
        return Result.success(payNotifyService.getNotifyLogDetail(id));
    }

    /**
     * 人工受控重放已验签但处理失败（{@code VERIFIED + FAILED}）的回调记录。
     *
     * @param id 日志主键
     * @return 重放后的日志详情视图
     */
    @SaCheckPermission("ext:pay:notify:replay")
    @OperateLog(module = "支付中心", type = OperateTypeEnum.UPDATE, description = "人工重放失败回调通知")
    @PostMapping("/{id:\\d+}/replay")
    public Result<PayNotifyLogDetailVO> replay(@PathVariable Long id) {
        return Result.success(payNotifyService.replayNotifyLog(id));
    }
}
