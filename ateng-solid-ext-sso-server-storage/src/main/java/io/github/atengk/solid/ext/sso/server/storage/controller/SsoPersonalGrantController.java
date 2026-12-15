package io.github.atengk.solid.ext.sso.server.storage.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.sso.server.storage.service.SsoGrantService;
import io.github.atengk.solid.ext.sso.server.storage.vo.SsoPersonalGrantVO;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 个人中心本人已授权外部应用查询与自助撤权控制器（路由前缀：{@code /admin/ext/sso-server/personal/grants}）。
 * <p>
 * 仅要求登录态并强绑定当前登录用户的真实归属租户（{@code ownerTenantId}），不挂载管理台 {@code 6100x} 权限码。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Validated
@RestController
@RequestMapping("/admin/ext/sso-server/personal/grants")
@RequiredArgsConstructor
@SaCheckLogin
@ConditionalOnProperty(prefix = "ateng.solid.ext.sso-server", name = "enabled", havingValue = "true")
public class SsoPersonalGrantController {

    private final SsoGrantService ssoGrantService;

    /**
     * 查询当前登录用户本人的已授权外部应用列表。
     *
     * @return 已授权应用视图集合
     */
    @GetMapping
    public Result<List<SsoPersonalGrantVO>> listMine() {
        return Result.success(ssoGrantService.listMyGrants());
    }

    /**
     * 自助撤销当前登录用户本人指定应用的授权记录并级联吊销活跃令牌家族。
     *
     * @param id 授权记录主键
     * @return 空成功响应
     */
    @OperateLog(module = "统一身份源", type = OperateTypeEnum.DELETE, description = "个人中心自助撤销 OIDC 应用授权")
    @DeleteMapping("/{id}")
    public Result<Void> revokeMine(@PathVariable("id") Long id) {
        ssoGrantService.revokeMyGrant(id);
        return Result.success();
    }
}
