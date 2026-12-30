package io.github.atengk.solid.ext.file.controller;

import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.satoken.annotation.Anonymous;
import io.github.atengk.boot.web.ratelimit.annotation.LimitType;
import io.github.atengk.boot.web.ratelimit.annotation.RateLimiter;
import io.github.atengk.boot.web.util.IpUtil;
import io.github.atengk.solid.ext.file.request.FileShareAccessRequest;
import io.github.atengk.solid.ext.file.service.ExtFileShareService;
import io.github.atengk.solid.ext.file.vo.FileShareAccessVO;
import io.github.atengk.solid.ext.file.vo.FileSharePublicMetaVO;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 受控文件外链匿名两步提取公开控制器（路由前缀：{@code /public/ext/file/share}）。
 * <p>
 * 强制标注 {@code @Anonymous} 并结合 {@code @RateLimiter(LimitType.IP)} 防刷；
 * 零信赖外部 {@code X-Tenant-Id} 请求头，严禁暴露 {@code objectKey}、{@code tenantId} 与任何上传人隐私。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Anonymous
@RestController
@RequestMapping("/public/ext/file/share")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.file", name = "enabled", havingValue = "true")
public class ExtFileSharePublicController {

    private final ExtFileShareService extFileShareService;

    /**
     * 匿名获取受控外链脱敏元信息（用于提取页渲染文件名、体积与提取码输入框）。
     *
     * @param shareCode 12 位公开分享短码
     * @return 脱敏元信息视图
     */
    @Anonymous
    @RateLimiter(limitType = LimitType.IP, key = "'ext:file:share:meta'", count = 60, time = 60)
    @GetMapping("/{shareCode}")
    public Result<FileSharePublicMetaVO> meta(@PathVariable String shareCode) {
        return Result.success(extFileShareService.getPublicShareMeta(shareCode));
    }

    /**
     * 匿名校验提取码（含防爆破锁定与原子限次扣减）并签发 3 分钟强制附件下载预签名链接。
     *
     * @param shareCode   12 位公开分享短码
     * @param request     可选提取码请求体
     * @param httpRequest 原始 HTTP 请求（提取来源 IP）
     * @return 短效强制下载链接响应
     */
    @Anonymous
    @RateLimiter(limitType = LimitType.IP, key = "'ext:file:share:access'", count = 30, time = 60)
    @PostMapping("/{shareCode}/access")
    public Result<FileShareAccessVO> access(
            @PathVariable String shareCode,
            @Valid @RequestBody(required = false) FileShareAccessRequest request,
            HttpServletRequest httpRequest
    ) {
        String clientIp = IpUtil.getClientIp(httpRequest);
        return Result.success(extFileShareService.accessPublicShare(shareCode, request, clientIp));
    }
}
