package io.github.atengk.solid.ext.open.platform.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.open.platform.request.OpenWebhookLogPageQuery;
import io.github.atengk.solid.ext.open.platform.service.OpenWebhookDeliveryService;
import io.github.atengk.solid.ext.open.platform.vo.OpenWebhookLogVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 开放平台出站 Webhook 投递台账查询与死信重放控制器（路由前缀：{@code /admin/ext/open-platform/webhook-logs}）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@RestController
@RequestMapping("/admin/ext/open-platform/webhook-logs")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.open-platform", name = "enabled", havingValue = "true")
public class OpenWebhookLogController {

    private final OpenWebhookDeliveryService openWebhookDeliveryService;

    /**
     * 分页查询当前租户下的出站 Webhook 投递日志。
     *
     * @param query 分页与筛选参数
     * @return 投递台账分页结果
     */
    @SaCheckPermission("ext:open-platform:log")
    @GetMapping("/page")
    public Result<PageResult<OpenWebhookLogVO>> page(@Valid OpenWebhookLogPageQuery query) {
        return Result.success(openWebhookDeliveryService.pageWebhookLogs(query));
    }

    /**
     * 查询单条出站 Webhook 投递日志完整详情。
     *
     * @param id 投递台账主键
     * @return 投递台账详情视图
     */
    @SaCheckPermission("ext:open-platform:log")
    @GetMapping("/{id}")
    public Result<OpenWebhookLogVO> detail(@PathVariable Long id) {
        return Result.success(openWebhookDeliveryService.getWebhookLogDetail(id));
    }

    /**
     * 对非 {@code SUCCESS}、非 {@code RETRYING} 的正式投递台账执行不可变重放（保留原日志并追加 {@code replay_from_log_id} 新记录）。
     *
     * @param id 原历史投递台账主键
     * @return 本次重放新产生的台账详情视图
     */
    @SaCheckPermission("ext:open-platform:log")
    @OperateLog(module = "开放平台", type = OperateTypeEnum.OTHER, description = "重放 Webhook 投递日志")
    @PostMapping("/{id}/replay")
    public Result<OpenWebhookLogVO> replay(@PathVariable Long id) {
        return Result.success(openWebhookDeliveryService.replayLog(id));
    }
}
