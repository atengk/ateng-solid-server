package io.github.atengk.solid.ext.sso.server.storage.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.sso.server.storage.request.SsoGrantPageQuery;
import io.github.atengk.solid.ext.sso.server.storage.service.SsoGrantService;
import io.github.atengk.solid.ext.sso.server.storage.vo.SsoGrantVO;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理台用户授权同意台账与强制撤权控制器（路由前缀：{@code /admin/ext/sso-server/grants}）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Validated
@RestController
@RequestMapping("/admin/ext/sso-server/grants")
@RequiredArgsConstructor
@SaCheckLogin
@ConditionalOnProperty(prefix = "ateng.solid.ext.sso-server", name = "enabled", havingValue = "true")
public class SsoGrantController {

    private final SsoGrantService ssoGrantService;

    /**
     * 分页查询当前生效租户下的用户授权同意记录。
     *
     * @param query 分页与筛选参数
     * @return 标准分页结果
     */
    @SaCheckPermission("ext:sso-server:list")
    @GetMapping("/page")
    public Result<PageResult<SsoGrantVO>> page(SsoGrantPageQuery query) {
        return Result.success(ssoGrantService.pageGrants(query));
    }

    /**
     * 强制撤销当前生效租户下指定用户授权记录并级联吊销活跃令牌家族。
     *
     * @param id 授权记录主键
     * @return 空成功响应
     */
    @OperateLog(module = "统一身份源", type = OperateTypeEnum.DELETE, description = "管理台强制撤销用户 OIDC 授权记录")
    @SaCheckPermission("ext:sso-server:revoke-grant")
    @DeleteMapping("/{id}")
    public Result<Void> revoke(@PathVariable("id") Long id) {
        ssoGrantService.revokeGrantById(id);
        return Result.success();
    }
}
