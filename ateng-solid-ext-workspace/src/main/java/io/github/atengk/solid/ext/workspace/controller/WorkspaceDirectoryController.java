package io.github.atengk.solid.ext.workspace.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.workspace.request.WorkspaceColleaguePageQuery;
import io.github.atengk.solid.ext.workspace.service.WorkspaceDirectoryService;
import io.github.atengk.solid.system.api.dto.ColleagueCardDTO;
import io.github.atengk.solid.system.api.dto.RecipientDeptOptionDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 全员只读脱敏同事通讯录控制器（路由前缀：{@code /admin/ext/workspace/directory}）：
 * 仅需管理端员工登录态（{@code @SaCheckLogin}，零用户管理权限门槛），强锁定真实归属租户 {@code ownerTenantId}。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/ext/workspace/directory")
@SaCheckLogin(type = SolidConstants.ADMIN_LOGIN_TYPE)
@ConditionalOnProperty(prefix = "ateng.solid.ext.workspace", name = "enabled", havingValue = "true")
public class WorkspaceDirectoryController {

    private final WorkspaceDirectoryService workspaceDirectoryService;

    /**
     * 查询当前登录员工归属租户下的启用部门树轻量选项。
     *
     * @return 部门树选项列表
     */
    @GetMapping("/depts")
    public Result<List<RecipientDeptOptionDTO>> listDepts() {
        return Result.success(workspaceDirectoryService.listActiveDepts());
    }

    /**
     * 分页查询归属租户在职未删脱敏同事卡片（支持部门子树、姓名/账号模糊及完整手机号/邮箱精确匹配）。
     *
     * @param query 分页与筛选参数
     * @return 脱敏同事卡片分页结果
     */
    @GetMapping("/colleagues/page")
    public Result<PageResult<ColleagueCardDTO>> pageColleagues(WorkspaceColleaguePageQuery query) {
        return Result.success(workspaceDirectoryService.pageColleagues(query));
    }

    /**
     * 查询归属租户单个在职未删同事的脱敏卡片详情（不存在、已离职或非本租户返回 {@code 130007}）。
     *
     * @param userId 同事用户主键
     * @return 脱敏同事卡片
     */
    @GetMapping("/colleagues/{userId:\\d+}")
    public Result<ColleagueCardDTO> colleagueDetail(@PathVariable Long userId) {
        return Result.success(workspaceDirectoryService.getColleagueDetail(userId));
    }
}
