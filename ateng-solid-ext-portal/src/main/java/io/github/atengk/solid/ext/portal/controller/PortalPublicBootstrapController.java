package io.github.atengk.solid.ext.portal.controller;

import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.satoken.annotation.Anonymous;
import io.github.atengk.solid.ext.portal.service.PortalPublicBootstrapService;
import io.github.atengk.solid.ext.portal.support.PortalJsonHelper;
import io.github.atengk.solid.ext.portal.support.PortalRequestContext;
import io.github.atengk.solid.ext.portal.vo.PortalBootstrapVO;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 门户公开只读引导控制器（路由前缀：{@code /portal}，100% 纯公开匿名访问，强 {@code ETag}/{@code 304} 协商）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@RestController
@RequestMapping("/portal")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.portal", name = "enabled", havingValue = "true")
public class PortalPublicBootstrapController {

    private static final String PUBLIC_CACHE_CONTROL = "public, max-age=60, stale-while-revalidate=300";
    private static final String PRIVATE_NO_STORE = "private, no-store";
    private static final String PORTAL_VARY_HEADER = "Host, X-Portal-Host, X-Portal-Site-Code, X-Locale";

    private final PortalHostExtractor hostExtractor;
    private final PortalPublicBootstrapService bootstrapService;

    /**
     * 获取当前访问站点（按可信域名或受控兜底编码解析）的全局引导品牌、备案与导航树配置。
     *
     * @param request      当前 HTTP 请求（仅在边界提取主机头与客户端 IP）
     * @param locale       可选显式查询语种编码
     * @param siteCode     可选兜底站点编码
     * @param previewToken 可选草稿预览令牌
     * @param ifNoneMatch  可选条件协商请求头
     * @return 命中 {@code ETag} 返回 HTTP {@code 304}，否则返回 {@code 200} 站点引导载荷
     */
    @Anonymous
    @GetMapping("/bootstrap")
    public ResponseEntity<Result<PortalBootstrapVO>> bootstrap(
            HttpServletRequest request,
            @RequestParam(value = "locale", required = false) String locale,
            @RequestParam(value = "siteCode", required = false) String siteCode,
            @RequestParam(value = "previewToken", required = false) String previewToken,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch
    ) {
        PortalRequestContext context = hostExtractor.extract(request, locale, siteCode, previewToken);
        PortalPublicBootstrapService.BootstrapResult result = bootstrapService.getBootstrap(context);

        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.VARY, PORTAL_VARY_HEADER);
        if (result.previewMode()) {
            headers.setCacheControl(PRIVATE_NO_STORE);
            return ResponseEntity.ok().headers(headers).body(Result.success(result.payload()));
        }

        headers.setETag(result.etag());
        headers.setCacheControl(PUBLIC_CACHE_CONTROL);
        if (PortalJsonHelper.matchesIfNoneMatch(ifNoneMatch, result.etag())) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED).headers(headers).build();
        }
        return ResponseEntity.ok().headers(headers).body(Result.success(result.payload()));
    }
}
