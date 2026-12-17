package io.github.atengk.solid.ext.i18n.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.i18n.request.I18nCacheRefreshRequest;
import io.github.atengk.solid.ext.i18n.service.I18nCacheRefreshService;
import io.github.atengk.solid.ext.i18n.vo.I18nCacheRefreshVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 动态多语言缓存手动预热刷新与广播控制器（路由前缀：{@code /admin/ext/i18n/cache}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RestController
@RequestMapping("/admin/ext/i18n/cache")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.i18n", name = "enabled", havingValue = "true")
public class I18nCacheController {

    private final I18nCacheRefreshService cacheRefreshService;

    /**
     * 手动重载预热多语言 L2 缓存并广播集群失效（兼容查询参数与可选请求体指定单语种，为空时全量刷新）。
     *
     * @param localeCode 可选查询参数语种标签
     * @param body       可选请求体
     * @return 刷新统计摘要
     */
    @SaCheckPermission("ext:i18n:cache-refresh")
    @OperateLog(module = "多语言管理", type = OperateTypeEnum.CLEAN, description = "手动刷新多语言缓存并广播集群失效")
    @PostMapping("/refresh")
    public Result<I18nCacheRefreshVO> refresh(
            @RequestParam(value = "localeCode", required = false) String localeCode,
            @Valid @RequestBody(required = false) I18nCacheRefreshRequest body
    ) {
        String effectiveLocale = StringUtils.hasText(localeCode)
                ? localeCode
                : body != null ? body.getLocaleCode() : null;
        return Result.success(cacheRefreshService.refresh(effectiveLocale));
    }
}
