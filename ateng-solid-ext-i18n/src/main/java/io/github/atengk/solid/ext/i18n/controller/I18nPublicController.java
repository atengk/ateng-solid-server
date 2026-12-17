package io.github.atengk.solid.ext.i18n.controller;

import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.satoken.annotation.Anonymous;
import io.github.atengk.boot.web.ratelimit.annotation.LimitType;
import io.github.atengk.boot.web.ratelimit.annotation.RateLimiter;
import io.github.atengk.solid.ext.i18n.service.I18nPublicService;
import io.github.atengk.solid.ext.i18n.support.I18nLocaleSupport;
import io.github.atengk.solid.ext.i18n.vo.I18nBundleVO;
import io.github.atengk.solid.ext.i18n.vo.I18nPublicLanguagesVO;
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

import java.util.List;

/**
 * 公开多语言资源控制器（路由前缀：{@code /public/ext/i18n}），提供启用语种协商与强 {@code ETag} {@code UI} 语言包端点。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RestController
@RequestMapping("/public/ext/i18n")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.i18n", name = "enabled", havingValue = "true")
public class I18nPublicController {

    private static final String HEADER_X_LOCALE = "X-Locale";
    private static final String HEADER_X_I18N_LOCALE = "X-I18n-Locale";
    private static final String CACHE_CONTROL_VALUE = "private, no-cache";
    private static final String VARY_VALUE = "Accept-Language, X-Locale, satoken-admin, X-Tenant-Id";

    private final I18nPublicService publicService;
    private final I18nWebOperatorResolver operatorResolver;

    /**
     * 获取当前启用态语种清单及按回退链协商命中的语种。
     *
     * @param lang           可选显式查询参数语种
     * @param xLocale        可选 {@code X-Locale} 请求头
     * @param acceptLanguage 可选 {@code Accept-Language} 请求头
     * @return 启用语种清单及协商结果
     */
    @Anonymous
    @RateLimiter(limitType = LimitType.IP, key = "'ext:i18n:public:languages'", count = 120, time = 60)
    @GetMapping("/languages")
    public ResponseEntity<Result<I18nPublicLanguagesVO>> listLanguages(
            @RequestParam(value = "lang", required = false) String lang,
            @RequestHeader(value = HEADER_X_LOCALE, required = false) String xLocale,
            @RequestHeader(value = HttpHeaders.ACCEPT_LANGUAGE, required = false) String acceptLanguage
    ) {
        List<String> candidates = I18nLocaleSupport.extractCandidateTags(lang, xLocale, acceptLanguage);
        I18nPublicLanguagesVO data = publicService.getPublicLanguages(candidates);
        return ResponseEntity.ok()
                .header(HEADER_X_I18N_LOCALE, data.getResolvedLocale())
                .header(HttpHeaders.CACHE_CONTROL, CACHE_CONTROL_VALUE)
                .header(HttpHeaders.VARY, VARY_VALUE)
                .body(Result.success(data));
    }

    /**
     * 拉取公开 {@code UI} 分类启用词条合并包（支持强 {@code ETag}/{@code 304}、匿名锁定平台基线及登录态租户覆写合并）。
     *
     * @param lang           可选显式查询参数语种
     * @param xLocale        可选 {@code X-Locale} 请求头
     * @param acceptLanguage 可选 {@code Accept-Language} 请求头
     * @param ifNoneMatch    可选 {@code If-None-Match} 请求头
     * @return 命中 {@code ETag} 返回 HTTP {@code 304} 空体，否则返回 {@code 200} 语言包
     */
    @Anonymous
    @RateLimiter(limitType = LimitType.IP, key = "'ext:i18n:public:bundle'", count = 120, time = 60)
    @GetMapping("/bundle")
    public ResponseEntity<Result<I18nBundleVO>> getBundle(
            @RequestParam(value = "lang", required = false) String lang,
            @RequestHeader(value = HEADER_X_LOCALE, required = false) String xLocale,
            @RequestHeader(value = HttpHeaders.ACCEPT_LANGUAGE, required = false) String acceptLanguage,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch
    ) {
        List<String> candidates = I18nLocaleSupport.extractCandidateTags(lang, xLocale, acceptLanguage);
        Long tenantId = operatorResolver.resolveOptionalPublicTenantId();
        I18nBundleVO bundle = publicService.getPublicBundle(candidates, tenantId);

        HttpHeaders headers = new HttpHeaders();
        headers.setETag(bundle.getEtag());
        headers.setCacheControl(CACHE_CONTROL_VALUE);
        headers.set(HttpHeaders.VARY, VARY_VALUE);
        headers.set(HEADER_X_I18N_LOCALE, bundle.getLocale());

        if (I18nLocaleSupport.matchesIfNoneMatch(ifNoneMatch, bundle.getEtag())) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED).headers(headers).build();
        }
        return ResponseEntity.ok().headers(headers).body(Result.success(bundle));
    }
}
