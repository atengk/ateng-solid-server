package io.github.atengk.solid.ext.screen.controller;

import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.satoken.annotation.Anonymous;
import io.github.atengk.boot.web.util.IpUtil;
import io.github.atengk.solid.ext.screen.request.PublicScreenUnlockRequest;
import io.github.atengk.solid.ext.screen.service.ScreenPublicService;
import io.github.atengk.solid.ext.screen.vo.PublicScreenMetaVO;
import io.github.atengk.solid.ext.screen.vo.PublicScreenUnlockVO;
import io.github.atengk.solid.ext.screen.vo.ScreenSnapshotVO;
import io.github.atengk.solid.ext.screen.vo.ScreenWsTicketVO;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 公开免登录受控投屏终端控制器（路由前缀：{@code /public/ext/screen}，全量标注 {@link Anonymous}）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@RestController
@RequestMapping("/public/ext/screen")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.screen", name = "enabled", havingValue = "true")
public class ScreenPublicController {

    /**
     * 公开投屏只读访问凭证请求头名称
     */
    public static final String SHARE_ACCESS_HEADER = "X-Screen-Share-Token";

    private final ScreenPublicService screenPublicService;

    /**
     * 获取受控分享前置展示元信息（未解锁绝不返回画布配置与业务指标）。
     *
     * @param shareToken 分享路径令牌
     * @return 前置元信息视图
     */
    @Anonymous
    @GetMapping("/shares/{shareToken}/meta")
    public Result<PublicScreenMetaVO> meta(@PathVariable String shareToken) {
        return Result.success(screenPublicService.getMeta(shareToken));
    }

    /**
     * 执行公开投屏两步解锁（校验查看口令与防爆破锁定，颁发短效只读访问凭证与首连 WS 短票据）。
     *
     * @param shareToken  分享路径令牌
     * @param requestBody 可选查看口令请求体
     * @param httpRequest HTTP 请求对象（仅在接入层提取客户端真实 IP）
     * @return 解锁响应视图
     */
    @Anonymous
    @PostMapping("/shares/{shareToken}/unlock")
    public Result<PublicScreenUnlockVO> unlock(
            @PathVariable String shareToken,
            @Valid @RequestBody(required = false) PublicScreenUnlockRequest requestBody,
            HttpServletRequest httpRequest
    ) {
        String clientIp = IpUtil.getClientIp(httpRequest);
        return Result.success(screenPublicService.unlock(shareToken, requestBody, clientIp));
    }

    /**
     * 凭有效 {@code X-Screen-Share-Token} 拉取已发布大屏全卡指标快照。
     *
     * @param shareToken       分享路径令牌
     * @param shareAccessToken 只读访问凭证请求头
     * @return 整屏指标快照视图
     */
    @Anonymous
    @PostMapping("/shares/{shareToken}/metrics/snapshot")
    public Result<ScreenSnapshotVO> snapshot(
            @PathVariable String shareToken,
            @RequestHeader(value = SHARE_ACCESS_HEADER, required = false) String shareAccessToken
    ) {
        return Result.success(screenPublicService.snapshot(shareToken, shareAccessToken));
    }

    /**
     * 凭有效 {@code X-Screen-Share-Token} 换取新的 15 秒一次性 WS 握手短票据（供断线自动重连）。
     *
     * @param shareToken       分享路径令牌
     * @param shareAccessToken 只读访问凭证请求头
     * @return 新签发的短票据响应视图
     */
    @Anonymous
    @PostMapping("/shares/{shareToken}/ws-ticket")
    public Result<ScreenWsTicketVO> issueWsTicket(
            @PathVariable String shareToken,
            @RequestHeader(value = SHARE_ACCESS_HEADER, required = false) String shareAccessToken
    ) {
        return Result.success(screenPublicService.issueWsTicket(shareToken, shareAccessToken));
    }
}
