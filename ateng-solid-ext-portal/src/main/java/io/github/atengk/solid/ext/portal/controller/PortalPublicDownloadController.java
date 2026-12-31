package io.github.atengk.solid.ext.portal.controller;

import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.satoken.annotation.Anonymous;
import io.github.atengk.solid.ext.portal.service.PortalPublicContentService;
import io.github.atengk.solid.ext.portal.service.PortalPublicDownloadService;
import io.github.atengk.solid.ext.portal.support.PortalJsonHelper;
import io.github.atengk.solid.ext.portal.support.PortalRequestContext;
import io.github.atengk.solid.ext.portal.vo.PortalDownloadUrlVO;
import io.github.atengk.solid.ext.portal.vo.PortalDownloadVO;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 门户公开资料下载列表与下载链接签发控制器（路由前缀：{@code /portal/downloads}，100% 显式 {@code @Anonymous} 公开只读）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@RestController
@RequestMapping("/portal/downloads")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.portal", name = "enabled", havingValue = "true")
public class PortalPublicDownloadController {

    private static final String PUBLIC_CACHE_CONTROL = "public, max-age=60, stale-while-revalidate=300";
    private static final String PRIVATE_NO_STORE = "private, no-store";
    private static final String PORTAL_VARY_HEADER = "Host, X-Portal-Host, X-Portal-Site-Code, X-Locale";

    private final PortalHostExtractor hostExtractor;
    private final PortalPublicDownloadService publicDownloadService;

    /**
     * 分页查询已上线公开资料列表（强 {@code ETag}/{@code 304}）。
     */
    @Anonymous
    @GetMapping
    public ResponseEntity<Result<PageResult<PortalDownloadVO>>> pageDownloads(
            HttpServletRequest request,
            @RequestParam(value = "categoryId", required = false) Long categoryId,
            @RequestParam(value = "categoryCode", required = false) String categoryCode,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "locale", required = false) String locale,
            @RequestParam(value = "siteCode", required = false) String siteCode,
            @RequestParam(value = "current", defaultValue = "1") long current,
            @RequestParam(value = "size", defaultValue = "12") long size,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch
    ) {
        PortalRequestContext context = hostExtractor.extract(request, locale, siteCode, null);
        PortalPublicContentService.PublicCachedResult<PageResult<PortalDownloadVO>> result =
                publicDownloadService.pagePublicDownloads(context, categoryId, categoryCode, keyword, current, size);

        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.VARY, PORTAL_VARY_HEADER);
        headers.setETag(result.etag());
        headers.setCacheControl(PUBLIC_CACHE_CONTROL);
        if (PortalJsonHelper.matchesIfNoneMatch(ifNoneMatch, result.etag())) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED).headers(headers).build();
        }
        return ResponseEntity.ok().headers(headers).body(Result.success(result.payload()));
    }

    /**
     * 获取单条已上线公开资料的下载链接 JSON（优先公开基址直链，否则签发 30 分钟附件预签名；叠加 60 秒单 IP 去重计数，强制禁缓存）。
     */
    @Anonymous
    @GetMapping("/{id}/url")
    public ResponseEntity<Result<PortalDownloadUrlVO>> getDownloadUrl(
            HttpServletRequest request,
            @PathVariable Long id,
            @RequestParam(value = "siteCode", required = false) String siteCode
    ) {
        PortalRequestContext context = hostExtractor.extract(request, null, siteCode, null);
        PortalDownloadUrlVO payload = publicDownloadService.resolveDownloadUrl(context, id);
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.VARY, PORTAL_VARY_HEADER);
        headers.setCacheControl(PRIVATE_NO_STORE);
        return ResponseEntity.ok().headers(headers).body(Result.success(payload));
    }
}
