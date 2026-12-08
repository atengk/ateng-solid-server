package io.github.atengk.solid.ext.auth.social.storage.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.auth.social.storage.service.SocialBindingStorageService;
import io.github.atengk.solid.ext.auth.social.storage.support.SocialBindingPersonalAccessSupport;
import io.github.atengk.solid.ext.auth.social.storage.support.SocialBindingPersonalAccessSupport.PersonalActor;
import io.github.atengk.solid.ext.auth.social.storage.vo.SocialBindingVO;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 个人中心第三方社交账号绑定管理控制器（路由前缀：{@code /admin/ext/auth-social/bindings}）。
 * <p>
 * 强制要求管理端登录态，并始终锁定当前登录账号真实归属租户（{@code ownerTenantId}），
 * 绝不受平台超级管理员跨租户观察态切换头影响。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-08
 */
@RestController
@RequestMapping("/admin/ext/auth-social/bindings")
@RequiredArgsConstructor
@SaCheckLogin
@ConditionalOnProperty(prefix = "ateng.solid.ext.auth-social", name = "enabled", havingValue = "true")
public class SocialBindingController {

    private final SocialBindingPersonalAccessSupport personalAccessSupport;
    private final SocialBindingStorageService socialBindingStorageService;

    /**
     * 查询当前登录账号在真实归属租户下的全部有效社交账号绑定列表。
     *
     * @return 当前账号的社交账号绑定列表（无绑定时返回空集合）
     */
    @GetMapping
    public Result<List<SocialBindingVO>> listBindings() {
        PersonalActor actor = personalAccessSupport.requireAuthenticatedOwner();
        return Result.success(socialBindingStorageService.listMyBindings(actor.ownerTenantId(), actor.userId()));
    }

    /**
     * 在当前登录账号真实归属租户下解绑指定渠道的第三方社交账号。
     *
     * @param providerKey 社交渠道配置键
     * @return 空成功响应
     */
    @OperateLog(module = "社交账号绑定", type = OperateTypeEnum.DELETE, description = "个人中心解绑第三方社交账号")
    @DeleteMapping("/{providerKey}")
    public Result<Void> unbind(@PathVariable("providerKey") String providerKey) {
        PersonalActor actor = personalAccessSupport.requireAuthenticatedOwner();
        socialBindingStorageService.unbindMyBinding(actor.ownerTenantId(), actor.userId(), providerKey);
        return Result.success();
    }
}
