package io.github.atengk.solid.ext.message.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.common.spi.message.MessageSendResult;
import io.github.atengk.solid.ext.message.request.MessageManualSendRequest;
import io.github.atengk.solid.ext.message.service.ExtMessageSendService;
import io.github.atengk.solid.system.api.dto.RecipientUserDTO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 消息中心管理台手动发信与零 PII 内部收件人选择器控制器（路由前缀：{@code /admin/ext/message}）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@RestController
@RequestMapping("/admin/ext/message")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.message", name = "enabled", havingValue = "true")
public class MessageSendController {

    private final ExtMessageSendService extMessageSendService;

    /**
     * 按可选关键字搜索当前租户启用态内部用户的非敏感展示选项（零手机号/邮箱暴露，单次最多返回 50 条）。
     *
     * @param keyword 账号或昵称模糊关键字
     * @param limit   最大返回条数上限（自动钳制至 {@code 1 ~ 50}）
     * @return 非敏感用户选项列表
     */
    @SaCheckPermission("ext:message:send")
    @GetMapping("/recipient-users")
    public Result<List<RecipientUserDTO>> recipientUsers(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer limit
    ) {
        return Result.success(extMessageSendService.listRecipientUsers(keyword, limit));
    }

    /**
     * 执行管理台手动发信或试发测试（返回单批脱敏投递明细结果）。
     *
     * @param request 手动发信请求参数
     * @return 批次发送结果视图
     */
    @SaCheckPermission("ext:message:send")
    @OperateLog(module = "消息中心", type = OperateTypeEnum.OTHER, description = "管理台手动发信或试发")
    @PostMapping("/send")
    public Result<MessageSendResult> send(@Valid @RequestBody MessageManualSendRequest request) {
        return Result.success(extMessageSendService.manualSend(request));
    }
}
