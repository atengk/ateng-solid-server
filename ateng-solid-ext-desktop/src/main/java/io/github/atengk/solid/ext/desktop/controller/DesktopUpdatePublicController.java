package io.github.atengk.solid.ext.desktop.controller;

import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.satoken.annotation.Anonymous;
import io.github.atengk.boot.web.ratelimit.annotation.LimitType;
import io.github.atengk.boot.web.ratelimit.annotation.RateLimiter;
import io.github.atengk.solid.ext.desktop.service.DesktopReleaseService;
import io.github.atengk.solid.ext.desktop.vo.DesktopUpdatePolicyVO;
import io.github.atengk.solid.ext.desktop.vo.TauriUpdaterManifestVO;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 跨平台桌面端公开更新清单与三态更新策略控制器（路由前缀：{@code /public/ext/desktop/updates}）。
 * <p>
 * 强制标注 {@code @Anonymous} 并结合 {@code @RateLimiter(LimitType.IP)} 防刷；
 * 主更新端点严格返回 Tauri v2 Updater 原生协议（无更新返回 HTTP {@code 204}，有更新返回裸 JSON，不包裹 {@code Result<T>}）。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Anonymous
@RestController
@RequestMapping("/public/ext/desktop/updates")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.desktop", name = "enabled", havingValue = "true")
public class DesktopUpdatePublicController {

    private final DesktopReleaseService releaseService;

    /**
     * Tauri v2 {@code tauri-plugin-updater} 动态更新检查端点：无新版本返回 HTTP {@code 204}，有新版本返回原生裸 JSON。
     *
     * @param channel        发布通道（stable / beta）
     * @param target         目标系统（windows / darwin / linux）
     * @param arch           目标架构（x86_64 / aarch64）
     * @param currentVersion 客户端当前 SemVer 2.0 版本号
     * @return HTTP {@code 204 No Content} 或 HTTP {@code 200} 原生 Tauri JSON
     */
    @Anonymous
    @RateLimiter(limitType = LimitType.IP, key = "'ext:desktop:updates:manifest'", count = 120, time = 60)
    @GetMapping(
            value = "/{channel}/{target}/{arch}/{currentVersion}",
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<TauriUpdaterManifestVO> checkTauriUpdate(
            @PathVariable String channel,
            @PathVariable String target,
            @PathVariable String arch,
            @PathVariable String currentVersion
    ) {
        TauriUpdaterManifestVO manifest = releaseService.checkTauriUpdate(channel, target, arch, currentVersion);
        if (manifest == null) {
            return ResponseEntity.noContent().build();
        }
        return ResponseEntity.ok(manifest);
    }

    /**
     * 公开三态更新策略查询端点（供桌面端冷启动与登录前执行强制最低版本门禁）。
     *
     * @param channel        发布通道（stable / beta）
     * @param target         目标系统（windows / darwin / linux）
     * @param arch           目标架构（x86_64 / aarch64）
     * @param currentVersion 客户端当前 SemVer 2.0 版本号
     * @return 包装在标准 {@code Result<T>} 中的三态更新策略
     */
    @Anonymous
    @RateLimiter(limitType = LimitType.IP, key = "'ext:desktop:updates:policy'", count = 120, time = 60)
    @GetMapping("/{channel}/{target}/{arch}/{currentVersion}/policy")
    public Result<DesktopUpdatePolicyVO> checkUpdatePolicy(
            @PathVariable String channel,
            @PathVariable String target,
            @PathVariable String arch,
            @PathVariable String currentVersion
    ) {
        return Result.success(releaseService.checkUpdatePolicy(channel, target, arch, currentVersion));
    }
}
