package io.github.atengk.solid.ext.desktop.controller;

import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.satoken.annotation.Anonymous;
import io.github.atengk.boot.web.ratelimit.annotation.LimitType;
import io.github.atengk.boot.web.ratelimit.annotation.RateLimiter;
import io.github.atengk.solid.ext.desktop.request.DesktopDeviceProofRequest;
import io.github.atengk.solid.ext.desktop.service.DesktopDeviceService;
import io.github.atengk.solid.ext.desktop.vo.DesktopWipeAckVO;
import io.github.atengk.solid.ext.desktop.vo.DesktopWipeCheckVO;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 桌面终端匿名防伪远程擦除核验与审计回执控制器（路由前缀：{@code /public/ext/desktop/devices}）。
 * <p>
 * 强制标注 {@code @Anonymous} 并叠加 IP 级限流，供令牌失效（{@code 401}）、员工离职或租户停用后的终端凭
 * {@code deviceRecordId} 与带动作前缀 HMAC-SHA256 防伪签名可靠拉取 {@code 129010} 指令并完成擦除闭环。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Anonymous
@RestController
@RequestMapping("/public/ext/desktop/devices")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.desktop", name = "enabled", havingValue = "true")
public class DesktopDevicePublicController {

    private final DesktopDeviceService desktopDeviceService;

    /**
     * 匿名防伪远程擦除状态核验：命中 {@code WIPE_PENDING} 直接返回锁定错码 {@code 129010}，验签失败统一返回 {@code 129012}。
     *
     * @param request 防伪签名核验请求体
     * @return 非待擦除状态的核验结果视图
     */
    @Anonymous
    @RateLimiter(limitType = LimitType.IP, key = "'ext:desktop:devices:wipe-check'", count = 120, time = 60)
    @PostMapping("/wipe-check")
    public Result<DesktopWipeCheckVO> wipeCheck(@RequestBody(required = false) DesktopDeviceProofRequest request) {
        return Result.success(desktopDeviceService.wipeCheck(request));
    }

    /**
     * 匿名防伪远程擦除完成审计回执：原子推进 {@code WIPE_PENDING -> WIPED} 并落盘 {@code wipedAt}（重复回执幂等）。
     *
     * @param request 防伪签名回执请求体
     * @return 确认后的 {@code WIPED} 状态与回执时间
     */
    @Anonymous
    @RateLimiter(limitType = LimitType.IP, key = "'ext:desktop:devices:wipe-ack'", count = 120, time = 60)
    @PostMapping("/wipe-ack")
    public Result<DesktopWipeAckVO> wipeAck(@RequestBody(required = false) DesktopDeviceProofRequest request) {
        return Result.success(desktopDeviceService.wipeAck(request));
    }
}
