package io.github.atengk.solid.ext.notice.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.notice.request.NoticePageQueryRequest;
import io.github.atengk.solid.ext.notice.request.NoticePublishRequest;
import io.github.atengk.solid.ext.notice.request.NoticeReceiptQueryRequest;
import io.github.atengk.solid.ext.notice.request.NoticeSaveRequest;
import io.github.atengk.solid.ext.notice.service.ExtNoticeManageService;
import io.github.atengk.solid.ext.notice.vo.ExtNoticeVO;
import io.github.atengk.solid.ext.notice.vo.NoticeReceiptVO;
import io.github.atengk.solid.system.api.dto.RecipientDeptOptionDTO;
import io.github.atengk.solid.system.api.dto.RecipientRoleOptionDTO;
import io.github.atengk.solid.system.api.dto.RecipientUserDTO;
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
 * 通知公告与站内信管理端控制器（路由前缀：{@code /admin/ext/notice}），
 * 仅在 {@code ateng.solid.ext.notice.enabled=true} 时装配。
 *
 * @author Ateng
 * @since 2026-12-05
 */
@RestController
@RequestMapping("/admin/ext/notice")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.notice", name = "enabled", havingValue = "true")
public class ExtNoticeController {

    private final ExtNoticeManageService extNoticeManageService;

    /**
     * 分页查询当前工作租户下的通知公告记录。
     *
     * @param query 分页与筛选参数
     * @return 通知分页视图
     */
    @SaCheckPermission("ext:notice:list")
    @GetMapping("/page")
    public Result<PageResult<ExtNoticeVO>> page(@Valid NoticePageQueryRequest query) {
        return Result.success(extNoticeManageService.pageNotices(query));
    }

    /**
     * 查询单条通知管理端详情（包含定向目标名称回显与实时已读统计）。
     *
     * @param id 通知主键
     * @return 通知详情视图
     */
    @SaCheckPermission("ext:notice:list")
    @GetMapping("/{id:\\d+}")
    public Result<ExtNoticeVO> detail(@PathVariable Long id) {
        return Result.success(extNoticeManageService.getNoticeDetail(id));
    }

    /**
     * 新增通知记录（支持草稿、立即发布或提交定时发布）。
     *
     * @param request 通知保存请求体
     * @return 新建通知主键
     */
    @SaCheckPermission("ext:notice:create")
    @OperateLog(module = "通知公告", type = OperateTypeEnum.INSERT, description = "新增通知")
    @PostMapping
    public Result<Long> create(@Valid @RequestBody NoticeSaveRequest request) {
        return Result.success(extNoticeManageService.createNotice(request));
    }

    /**
     * 修改草稿或待发布定时通知记录。
     *
     * @param id      通知主键
     * @param request 通知保存请求体
     * @return 空成功响应
     */
    @SaCheckPermission("ext:notice:update")
    @OperateLog(module = "通知公告", type = OperateTypeEnum.UPDATE, description = "修改通知")
    @PutMapping("/{id:\\d+}")
    public Result<Void> update(@PathVariable Long id, @Valid @RequestBody NoticeSaveRequest request) {
        extNoticeManageService.updateNotice(id, request);
        return Result.success();
    }

    /**
     * 将草稿立即发布或提交定时发布。
     *
     * @param id      通知主键
     * @param request 可选定时发布参数（为空立即发布）
     * @return 空成功响应
     */
    @SaCheckPermission("ext:notice:publish")
    @OperateLog(module = "通知公告", type = OperateTypeEnum.UPDATE, description = "发布通知")
    @PutMapping("/{id:\\d+}/publish")
    public Result<Void> publish(
            @PathVariable Long id,
            @RequestBody(required = false) NoticePublishRequest request
    ) {
        extNoticeManageService.publishNotice(id, request);
        return Result.success();
    }

    /**
     * 将待发布定时通知退回草稿。
     *
     * @param id 通知主键
     * @return 空成功响应
     */
    @SaCheckPermission("ext:notice:publish")
    @OperateLog(module = "通知公告", type = OperateTypeEnum.UPDATE, description = "取消定时发布")
    @PutMapping("/{id:\\d+}/cancel-schedule")
    public Result<Void> cancelSchedule(@PathVariable Long id) {
        extNoticeManageService.cancelSchedule(id);
        return Result.success();
    }

    /**
     * 不可逆撤回已发布通知。
     *
     * @param id 通知主键
     * @return 空成功响应
     */
    @SaCheckPermission("ext:notice:revoke")
    @OperateLog(module = "通知公告", type = OperateTypeEnum.UPDATE, description = "撤回通知")
    @PutMapping("/{id:\\d+}/revoke")
    public Result<Void> revoke(@PathVariable Long id) {
        extNoticeManageService.revokeNotice(id);
        return Result.success();
    }

    /**
     * 批量逻辑删除通知（仅限草稿与已撤回状态）。
     *
     * @param ids 逗号分隔通知主键串
     * @return 空成功响应
     */
    @SaCheckPermission("ext:notice:delete")
    @OperateLog(module = "通知公告", type = OperateTypeEnum.DELETE, description = "删除通知")
    @DeleteMapping("/{ids:[0-9,]+}")
    public Result<Void> delete(@PathVariable String ids) {
        extNoticeManageService.deleteNotices(ids);
        return Result.success();
    }

    /**
     * 分页查询指定通知的阅读回执明细。
     *
     * @param id    通知主键
     * @param query 分页与已读筛选参数
     * @return 阅读回执分页列表
     */
    @SaCheckPermission("ext:notice:list")
    @GetMapping("/{id:\\d+}/receipts/page")
    public Result<PageResult<NoticeReceiptVO>> receiptsPage(
            @PathVariable Long id,
            @Valid NoticeReceiptQueryRequest query
    ) {
        return Result.success(extNoticeManageService.pageNoticeReceipts(id, query));
    }

    /**
     * 只读目标选择器：获取当前工作租户在用部门树。
     *
     * @return 部门树选项列表
     */
    @SaCheckPermission(value = {"ext:notice:create", "ext:notice:update"}, mode = SaMode.OR)
    @GetMapping("/targets/depts")
    public Result<List<RecipientDeptOptionDTO>> targetDepts() {
        return Result.success(extNoticeManageService.listTargetDepts());
    }

    /**
     * 只读目标选择器：获取当前工作租户在用角色列表。
     *
     * @return 角色选项列表
     */
    @SaCheckPermission(value = {"ext:notice:create", "ext:notice:update"}, mode = SaMode.OR)
    @GetMapping("/targets/roles")
    public Result<List<RecipientRoleOptionDTO>> targetRoles() {
        return Result.success(extNoticeManageService.listTargetRoles());
    }

    /**
     * 只读目标选择器：按关键字搜索当前工作租户正常在职用户非敏感展示摘要。
     *
     * @param keyword 账号或昵称模糊关键字（可空）
     * @param limit   返回上限（默认 50，最大 100）
     * @return 用户展示摘要列表
     */
    @SaCheckPermission(value = {"ext:notice:create", "ext:notice:update"}, mode = SaMode.OR)
    @GetMapping("/targets/users")
    public Result<List<RecipientUserDTO>> targetUsers(
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "limit", required = false) Integer limit
    ) {
        return Result.success(extNoticeManageService.listTargetUsers(keyword, limit));
    }
}
