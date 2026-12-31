package io.github.atengk.solid.ext.portal.controller;

import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.satoken.annotation.Anonymous;
import io.github.atengk.solid.ext.portal.service.PortalPublicContentService;
import io.github.atengk.solid.ext.portal.support.PortalJsonHelper;
import io.github.atengk.solid.ext.portal.support.PortalRequestContext;
import io.github.atengk.solid.ext.portal.vo.PortalDocTreeNodeVO;
import io.github.atengk.solid.ext.portal.vo.PortalEntryCardVO;
import io.github.atengk.solid.ext.portal.vo.PortalEntryDetailVO;
import io.github.atengk.solid.ext.portal.vo.PortalHomeVO;
import io.github.atengk.solid.ext.portal.vo.PortalSearchHitVO;
import io.github.atengk.solid.ext.portal.vo.PortalSitemapDataVO;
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

import java.util.List;

/**
 * 门户 7 个公开内容只读端点控制器（路由前缀：{@code /portal}，100% 显式 {@code @Anonymous} 匿名只读，强 {@code ETag}/{@code 304} 与精准 {@code Vary}）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@RestController
@RequestMapping("/portal")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.portal", name = "enabled", havingValue = "true")
public class PortalPublicContentController {

    private static final String PUBLIC_CACHE_CONTROL = "public, max-age=60, stale-while-revalidate=300";
    private static final String PRIVATE_NO_STORE = "private, no-store";
    private static final String PORTAL_VARY_HEADER = "Host, X-Portal-Host, X-Portal-Site-Code, X-Locale";

    private final PortalHostExtractor hostExtractor;
    private final PortalPublicContentService publicContentService;

    /**
     * 获取公开首页聚合区块编排（单次内嵌精选产品/案例/新闻卡片；有效 {@code HOME} 预览令牌绕过维护态且含草稿区块）。
     */
    @Anonymous
    @GetMapping("/home")
    public ResponseEntity<Result<PortalHomeVO>> getHome(
            HttpServletRequest request,
            @RequestParam(value = "locale", required = false) String locale,
            @RequestParam(value = "siteCode", required = false) String siteCode,
            @RequestParam(value = "previewToken", required = false) String previewToken,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch
    ) {
        PortalRequestContext context = hostExtractor.extract(request, locale, siteCode, previewToken);
        return toCachedResponse(publicContentService.getHome(context), ifNoneMatch);
    }

    /**
     * 获取品牌自定义单页详情（等价于 {@code entryType=PAGE}）。
     */
    @Anonymous
    @GetMapping("/pages/{slug}")
    public ResponseEntity<Result<PortalEntryDetailVO>> getPageBySlug(
            HttpServletRequest request,
            @PathVariable String slug,
            @RequestParam(value = "locale", required = false) String locale,
            @RequestParam(value = "siteCode", required = false) String siteCode,
            @RequestParam(value = "previewToken", required = false) String previewToken,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch
    ) {
        PortalRequestContext context = hostExtractor.extract(request, locale, siteCode, previewToken);
        return toCachedResponse(publicContentService.getPageBySlug(context, slug), ifNoneMatch);
    }

    /**
     * 分页查询公开已发布内容卡片列表（支持逗号组合类型如 {@code NEWS,NOTICE}，次语种缺译严格过滤）。
     */
    @Anonymous
    @GetMapping("/entries")
    public ResponseEntity<Result<PageResult<PortalEntryCardVO>>> pageEntries(
            HttpServletRequest request,
            @RequestParam(value = "entryType", required = false) String entryType,
            @RequestParam(value = "categoryId", required = false) Long categoryId,
            @RequestParam(value = "categoryCode", required = false) String categoryCode,
            @RequestParam(value = "featured", required = false) Boolean featured,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "locale", required = false) String locale,
            @RequestParam(value = "siteCode", required = false) String siteCode,
            @RequestParam(value = "current", defaultValue = "1") long current,
            @RequestParam(value = "size", defaultValue = "12") long size,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch
    ) {
        PortalRequestContext context = hostExtractor.extract(request, locale, siteCode, null);
        return toCachedResponse(
                publicContentService.pageEntries(context, entryType, categoryId, categoryCode, featured, keyword, current, size),
                ifNoneMatch
        );
    }

    /**
     * 获取公开内容条目详情（单次内嵌关联产品/案例/下载及上下篇；正常态触发异步阅读数加一，预览态强制禁缓存且不计阅读数）。
     */
    @Anonymous
    @GetMapping("/entries/{entryType}/{slug}")
    public ResponseEntity<Result<PortalEntryDetailVO>> getEntryDetail(
            HttpServletRequest request,
            @PathVariable String entryType,
            @PathVariable String slug,
            @RequestParam(value = "locale", required = false) String locale,
            @RequestParam(value = "siteCode", required = false) String siteCode,
            @RequestParam(value = "previewToken", required = false) String previewToken,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch
    ) {
        PortalRequestContext context = hostExtractor.extract(request, locale, siteCode, previewToken);
        return toCachedResponse(publicContentService.getEntryDetail(context, entryType, slug), ifNoneMatch);
    }

    /**
     * 获取公开多级帮助文档目录树（仅含已发布且存在目标语种译文的文档节点）。
     */
    @Anonymous
    @GetMapping("/docs/tree")
    public ResponseEntity<Result<List<PortalDocTreeNodeVO>>> getDocTree(
            HttpServletRequest request,
            @RequestParam(value = "locale", required = false) String locale,
            @RequestParam(value = "siteCode", required = false) String siteCode,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch
    ) {
        PortalRequestContext context = hostExtractor.extract(request, locale, siteCode, null);
        return toCachedResponse(publicContentService.getPublicDocTree(context), ifNoneMatch);
    }

    /**
     * 公开 5 类全站聚合检索（跨产品/案例/新闻/公告/文档，强制输出 {@code Cache-Control: private, no-store}）。
     */
    @Anonymous
    @GetMapping("/search")
    public ResponseEntity<Result<PageResult<PortalSearchHitVO>>> search(
            HttpServletRequest request,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "entryType", required = false) String entryType,
            @RequestParam(value = "locale", required = false) String locale,
            @RequestParam(value = "siteCode", required = false) String siteCode,
            @RequestParam(value = "current", defaultValue = "1") long current,
            @RequestParam(value = "size", defaultValue = "12") long size
    ) {
        PortalRequestContext context = hostExtractor.extract(request, locale, siteCode, null);
        PageResult<PortalSearchHitVO> result = publicContentService.search(context, keyword, entryType, current, size);
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.VARY, PORTAL_VARY_HEADER);
        headers.setCacheControl(PRIVATE_NO_STORE);
        return ResponseEntity.ok().headers(headers).body(Result.success(result));
    }

    /**
     * 获取公开 Sitemap 元数据（零反射入站 Host，仅基于站点权威主域名输出已发布条目与可用语种）。
     */
    @Anonymous
    @GetMapping("/sitemap-data")
    public ResponseEntity<Result<PortalSitemapDataVO>> getSitemapData(
            HttpServletRequest request,
            @RequestParam(value = "siteCode", required = false) String siteCode,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch
    ) {
        PortalRequestContext context = hostExtractor.extract(request, null, siteCode, null);
        return toCachedResponse(publicContentService.getSitemapData(context), ifNoneMatch);
    }

    private <T> ResponseEntity<Result<T>> toCachedResponse(
            PortalPublicContentService.PublicCachedResult<T> result,
            String ifNoneMatch
    ) {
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
