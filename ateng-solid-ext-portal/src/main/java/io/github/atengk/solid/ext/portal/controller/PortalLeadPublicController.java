package io.github.atengk.solid.ext.portal.controller;

import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.satoken.annotation.Anonymous;
import io.github.atengk.boot.web.idempotent.annotation.Idempotent;
import io.github.atengk.boot.web.ratelimit.annotation.LimitType;
import io.github.atengk.boot.web.ratelimit.annotation.RateLimiter;
import io.github.atengk.boot.web.ratelimit.annotation.RateLimiters;
import io.github.atengk.solid.ext.portal.request.PortalLeadSubmitRequest;
import io.github.atengk.solid.ext.portal.service.PortalPublicLeadService;
import io.github.atengk.solid.ext.portal.support.PortalRequestContext;
import io.github.atengk.solid.ext.portal.vo.PortalCaptchaVO;
import io.github.atengk.solid.ext.portal.vo.PortalLeadSubmitVO;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 门户公开匿名商机留资与场景隔离图形验证码控制器（路由前缀：{@code /portal}，全方法显式 {@code @Anonymous}，强制禁止缓存）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@RestController
@RequestMapping("/portal")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.portal", name = "enabled", havingValue = "true")
public class PortalLeadPublicController {

    private static final String PRIVATE_NO_STORE = "private, no-store";
    private static final String PORTAL_VARY_HEADER = "Host, X-Portal-Host, X-Portal-Site-Code, X-Locale";

    private final PortalHostExtractor hostExtractor;
    private final PortalPublicLeadService publicLeadService;

    /**
     * 获取按当前站点租户物理隔离（{@code scene = "pl_" + siteTenantId}）的一次性留资图形验证码。
     *
     * @param request  当前 HTTP 请求
     * @param siteCode 可选兜底站点编码
     * @return 验证码键、SVG Base64 图片与过期秒数
     */
    @Anonymous
    @RateLimiter(limitType = LimitType.IP, key = "'portal:captcha'", count = 30, time = 60)
    @GetMapping("/captcha")
    public ResponseEntity<Result<PortalCaptchaVO>> generateCaptcha(
            HttpServletRequest request,
            @RequestParam(value = "siteCode", required = false) String siteCode
    ) {
        PortalRequestContext context = hostExtractor.extract(request, null, siteCode, null);
        PortalCaptchaVO payload = publicLeadService.generateCaptcha(context);
        return noStoreOk(payload);
    }

    /**
     * 提交匿名商务留资（叠加短窗 3次/60s + 长窗 20次/3600s IP 多维限流、{@code @Idempotent} 10秒防抖、蜜罐静默假成功、场景验证码与同联系方式频控）。
     *
     * @param request  当前 HTTP 请求
     * @param siteCode 可选兜底站点编码
     * @param body     留资提交载荷
     * @return 线索雪花流水号回执
     */
    @Anonymous
    @RateLimiters({
            @RateLimiter(limitType = LimitType.IP, key = "'portal:lead:short'", count = 3, time = 60),
            @RateLimiter(limitType = LimitType.IP, key = "'portal:lead:long'", count = 20, time = 3600)
    })
    @Idempotent(prefix = "portal:lead:", timeout = 10)
    @PostMapping("/leads")
    public ResponseEntity<Result<PortalLeadSubmitVO>> submitLead(
            HttpServletRequest request,
            @RequestParam(value = "siteCode", required = false) String siteCode,
            @Valid @RequestBody PortalLeadSubmitRequest body
    ) {
        PortalRequestContext context = hostExtractor.extract(request, body.getSourceLocale(), siteCode, null);
        PortalLeadSubmitVO payload = publicLeadService.submitLead(context, body);
        return noStoreOk(payload);
    }

    private static <T> ResponseEntity<Result<T>> noStoreOk(T payload) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.VARY, PORTAL_VARY_HEADER);
        headers.setCacheControl(PRIVATE_NO_STORE);
        return ResponseEntity.ok().headers(headers).body(Result.success(payload));
    }
}
