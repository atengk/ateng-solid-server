package io.github.atengk.solid.ext.ai.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.solid.ext.ai.request.AiSessionCreateRequest;
import io.github.atengk.solid.ext.ai.request.AiSessionPageQuery;
import io.github.atengk.solid.ext.ai.request.AiSessionUpdateRequest;
import io.github.atengk.solid.ext.ai.service.AiSessionService;
import io.github.atengk.solid.ext.ai.support.AiOperatorContext;
import io.github.atengk.solid.ext.ai.vo.AiMessageVO;
import io.github.atengk.solid.ext.ai.vo.AiSessionVO;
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
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 强隐私个人对话会话控制器（路由前缀：{@code /admin/ext/ai/sessions}，严格仅限本人且拒跨租户观察态）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RestController
@RequestMapping("/admin/ext/ai/sessions")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.ai", name = "enabled", havingValue = "true")
public class AiSessionController {

    private final AiSessionService sessionService;
    private final AiWebOperatorResolver operatorResolver;

    /**
     * 分页查询当前登录用户本人的个人对话会话列表（置顶与最近时间优先）。
     *
     * @param query 分页与筛选参数
     * @return 会话分页结果
     */
    @SaCheckPermission("ext:ai:chat:use")
    @GetMapping("/page")
    public Result<PageResult<AiSessionVO>> page(@Valid AiSessionPageQuery query) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(sessionService.pageSessions(query, operator));
    }

    /**
     * 查询当前登录用户本人指定会话的有效单线历史消息列表（包含思考链与引用溯源）。
     *
     * @param sessionId 会话主键
     * @return 有效消息列表
     */
    @SaCheckPermission("ext:ai:chat:use")
    @GetMapping("/{sessionId:\\d+}/messages")
    public Result<List<AiMessageVO>> messages(@PathVariable Long sessionId) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(sessionService.listMessages(sessionId, operator));
    }

    /**
     * 新建个人空白对话会话。
     *
     * @param request 新建会话请求体（可空）
     * @return 新建会话视图
     */
    @SaCheckPermission("ext:ai:chat:use")
    @PostMapping
    public Result<AiSessionVO> create(@Valid @RequestBody(required = false) AiSessionCreateRequest request) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(sessionService.createSession(request, operator));
    }

    /**
     * 更新个人会话信息（标题重命名、置顶、临时覆盖或恢复默认模型）。
     *
     * @param sessionId 会话主键
     * @param request   更新请求体
     * @return 更新后会话视图
     */
    @SaCheckPermission("ext:ai:chat:use")
    @PutMapping("/{sessionId:\\d+}")
    public Result<AiSessionVO> update(
            @PathVariable Long sessionId,
            @Valid @RequestBody AiSessionUpdateRequest request
    ) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(sessionService.updateSession(sessionId, request, operator));
    }

    /**
     * 软删本人个人对话会话。
     *
     * @param sessionId 会话主键
     * @return 空成功响应
     */
    @SaCheckPermission("ext:ai:chat:use")
    @DeleteMapping("/{sessionId:\\d+}")
    public Result<Void> delete(@PathVariable Long sessionId) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        sessionService.deleteSession(sessionId, operator);
        return Result.success();
    }
}
