package io.github.atengk.solid.ext.workspace.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.workspace.request.WorkspaceSyncPullRequest;
import io.github.atengk.solid.ext.workspace.request.WorkspaceSyncPushRequest;
import io.github.atengk.solid.ext.workspace.service.WorkspaceSyncService;
import io.github.atengk.solid.ext.workspace.vo.WorkspaceSyncPullVO;
import io.github.atengk.solid.ext.workspace.vo.WorkspaceSyncPushVO;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 个人效率工作空间 Local-First 双向增量同步控制器（{@code /admin/ext/workspace/sync/**}）：
 * 仅需内部员工管理端登录态（{@code @SaCheckLogin}，零后台管理权限门槛），强锁定真实归属租户 {@code ownerTenantId}。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/ext/workspace/sync")
@SaCheckLogin(type = SolidConstants.ADMIN_LOGIN_TYPE)
@ConditionalOnProperty(prefix = "ateng.solid.ext.workspace", name = "enabled", havingValue = "true")
public class WorkspaceSyncController {

    private final WorkspaceSyncService workspaceSyncService;

    /**
     * 按个人单调同步游标增量拉取便签、待办与文本片段的活跃变更及删除墓碑。
     *
     * @param request 增量拉取请求（可为空，默认 {@code cursor=0, limit=100}）
     * @return 归并排序后的增量变更与游标水位
     */
    @PostMapping("/pull")
    public Result<WorkspaceSyncPullVO> pull(@RequestBody(required = false) WorkspaceSyncPullRequest request) {
        return Result.success(workspaceSyncService.pull(request));
    }

    /**
     * 批量推送本地离线变更并在用户级行锁事务内逐条独立仲裁。
     *
     * @param request 批量推送请求
     * @return 最新个人同步游标及条目级仲裁结果
     */
    @PostMapping("/push")
    public Result<WorkspaceSyncPushVO> push(@RequestBody(required = false) WorkspaceSyncPushRequest request) {
        return Result.success(workspaceSyncService.push(request));
    }
}
