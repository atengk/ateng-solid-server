package io.github.atengk.solid.ext.sso.server.storage.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.sso.server.storage.service.SsoJwkKeyService;
import io.github.atengk.solid.ext.sso.server.storage.vo.SsoJwkKeyItemVO;
import io.github.atengk.solid.ext.sso.server.storage.vo.SsoJwkOverviewVO;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理台平台托管 RSA-2048 签名密钥与 Discovery 端点摘要控制器（路由前缀：{@code /admin/ext/sso-server/keys}）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Validated
@RestController
@RequestMapping("/admin/ext/sso-server/keys")
@RequiredArgsConstructor
@SaCheckLogin
@ConditionalOnProperty(prefix = "ateng.solid.ext.sso-server", name = "enabled", havingValue = "true")
public class SsoJwkKeyController {

    private final SsoJwkKeyService ssoJwkKeyService;

    /**
     * 获取 OIDC Discovery 端点摘要、签名密钥状态清单与公开 JWKS 视图（零私钥）。
     *
     * @return 密钥与端点只读总览
     */
    @SaCheckPermission("ext:sso-server:list")
    @GetMapping("/overview")
    public Result<SsoJwkOverviewVO> overview() {
        return Result.success(ssoJwkKeyService.getKeysOverview());
    }

    /**
     * 平台管理员手动轮换主签名密钥（旧主密钥转入宽限验签态）。
     *
     * @return 新激活密钥元信息（零私钥）
     */
    @OperateLog(module = "统一身份源", type = OperateTypeEnum.UPDATE, description = "平台管理员轮换 OIDC 主签名密钥")
    @SaCheckPermission("ext:sso-server:rotate-key")
    @PostMapping("/rotate")
    public Result<SsoJwkKeyItemVO> rotate() {
        return Result.success(ssoJwkKeyService.rotateKey());
    }

    /**
     * 平台管理员提前退役宽限态旧签名密钥。
     *
     * @param id 密钥记录主键
     * @return 更新后的密钥元信息（零私钥）
     */
    @OperateLog(module = "统一身份源", type = OperateTypeEnum.UPDATE, description = "平台管理员提前退役 OIDC 旧签名密钥")
    @SaCheckPermission("ext:sso-server:rotate-key")
    @PostMapping("/{id}/expire")
    public Result<SsoJwkKeyItemVO> expire(@PathVariable("id") Long id) {
        return Result.success(ssoJwkKeyService.expireRetiredKey(id));
    }
}
