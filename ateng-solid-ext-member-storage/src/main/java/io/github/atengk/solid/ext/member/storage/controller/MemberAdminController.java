package io.github.atengk.solid.ext.member.storage.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.member.storage.request.MemberStatusUpdateRequest;
import io.github.atengk.solid.ext.member.storage.request.MemberUserPageQuery;
import io.github.atengk.solid.ext.member.storage.request.MemberUserUpdateRequest;
import io.github.atengk.solid.ext.member.storage.service.MemberAdminService;
import io.github.atengk.solid.ext.member.storage.vo.MemberAdminDetailVO;
import io.github.atengk.solid.ext.member.storage.vo.MemberAdminPageItemVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台 C 端会员管理控制器（路由前缀：{@code /admin/ext/member/users}，禁止手工新建或删除会员）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@RestController
@RequestMapping("/admin/ext/member/users")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.member", name = "enabled", havingValue = "true")
public class MemberAdminController {

    private final MemberAdminService memberAdminService;

    /**
     * 分页查询当前租户会员列表（手机号仅支持精确匹配，出参动态脱敏）。
     *
     * @param query 分页与筛选参数
     * @return 标准分页结果
     */
    @SaCheckPermission("ext:member:user:list")
    @GetMapping("/page")
    public Result<PageResult<MemberAdminPageItemVO>> page(@Valid MemberUserPageQuery query) {
        return Result.success(memberAdminService.pageMembers(query));
    }

    /**
     * 查询会员详情（含 ADR-0007 明文手机号与渠道身份绑定列表）。
     *
     * @param id 会员主键
     * @return 详情视图
     */
    @SaCheckPermission("ext:member:user:query")
    @GetMapping("/{id:\\d+}")
    public Result<MemberAdminDetailVO> detail(@PathVariable Long id) {
        return Result.success(memberAdminService.getMemberDetail(id));
    }

    /**
     * 编辑会员昵称与备注。
     *
     * @param id      会员主键
     * @param request 编辑参数
     * @return 更新后详情视图
     */
    @SaCheckPermission("ext:member:user:update")
    @OperateLog(module = "会员中心", type = OperateTypeEnum.UPDATE, description = "编辑会员资料")
    @PutMapping("/{id:\\d+}")
    public Result<MemberAdminDetailVO> update(
            @PathVariable Long id,
            @Valid @RequestBody MemberUserUpdateRequest request
    ) {
        return Result.success(memberAdminService.updateMember(id, request));
    }

    /**
     * 切换会员启停状态（停用时即时强退该会员全部端在线会话）。
     *
     * @param id      会员主键
     * @param request 状态参数
     * @return 更新后详情视图
     */
    @SaCheckPermission("ext:member:user:update")
    @OperateLog(module = "会员中心", type = OperateTypeEnum.UPDATE, description = "切换会员启停状态")
    @PutMapping("/{id:\\d+}/status")
    public Result<MemberAdminDetailVO> updateStatus(
            @PathVariable Long id,
            @Valid @RequestBody MemberStatusUpdateRequest request
    ) {
        return Result.success(memberAdminService.updateMemberStatus(id, request));
    }

    /**
     * 主动强退会员全部 C 端设备会话离线。
     *
     * @param id 会员主键
     * @return 空成功响应
     */
    @SaCheckPermission("ext:member:user:kickout")
    @OperateLog(module = "会员中心", type = OperateTypeEnum.OTHER, description = "强退会员离线")
    @PostMapping("/{id:\\d+}/kickout")
    public Result<Void> kickout(@PathVariable Long id) {
        memberAdminService.kickoutMember(id);
        return Result.success();
    }
}
