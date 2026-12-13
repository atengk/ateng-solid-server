package io.github.atengk.solid.ext.message.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.message.request.MessageLogPageQuery;
import io.github.atengk.solid.ext.message.service.MessageLogService;
import io.github.atengk.solid.ext.message.vo.MessageLogDetailVO;
import io.github.atengk.solid.ext.message.vo.MessageLogPageItemVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 消息中心单目标发送台账审计与不可变重发控制器（路由前缀：{@code /admin/ext/message/logs}）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@RestController
@RequestMapping("/admin/ext/message/logs")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.message", name = "enabled", havingValue = "true")
public class MessageLogController {

    private final MessageLogService messageLogService;

    /**
     * 分页查询当前租户消息发送台账列表（绝对零密文出库）。
     *
     * @param query 分页与筛选参数
     * @return 标准分页台账视图
     */
    @SaCheckPermission("ext:message:log")
    @GetMapping("/page")
    public Result<PageResult<MessageLogPageItemVO>> page(@Valid MessageLogPageQuery query) {
        return Result.success(messageLogService.pageLogs(query));
    }

    /**
     * 查询单条消息发送台账详情（含脱敏摘要与重发链状态）。
     *
     * @param id 台账主键
     * @return 台账详情视图
     */
    @SaCheckPermission("ext:message:log")
    @GetMapping("/{id:\\d+}")
    public Result<MessageLogDetailVO> detail(@PathVariable Long id) {
        return Result.success(messageLogService.getLogDetail(id));
    }

    /**
     * 对正式失败且具备可重发上下文的记录触发不可变人工重发（基于根行原子 CAS 防并发重发与 3 次上限控制）。
     *
     * @param id 待重发失败台账主键
     * @return 本次重发新生成的不可变子台账详情视图
     */
    @SaCheckPermission("ext:message:send")
    @OperateLog(module = "消息中心", type = OperateTypeEnum.OTHER, description = "失败消息不可变重发")
    @PostMapping("/{id:\\d+}/resend")
    public Result<MessageLogDetailVO> resend(@PathVariable Long id) {
        return Result.success(messageLogService.resendLog(id));
    }
}
