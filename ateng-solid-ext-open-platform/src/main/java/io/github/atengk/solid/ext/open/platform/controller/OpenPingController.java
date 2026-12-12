package io.github.atengk.solid.ext.open.platform.controller;

import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.satoken.annotation.Anonymous;
import io.github.atengk.solid.common.spi.open.OpenAppContextHolder;
import io.github.atengk.solid.common.spi.open.OpenAppPrincipal;
import io.github.atengk.solid.common.spi.open.OpenPlatformScope;
import io.github.atengk.solid.ext.open.platform.support.BuiltinOpenPlatformScopeDescriptor;
import io.github.atengk.solid.ext.open.platform.vo.OpenPingVO;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 对外开放平台连通性探针控制器（{@code /open/v1/ping}），供对接方自检 HMAC 验签、租户锁定与限流规则。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@RestController
@RequestMapping("/open")
@ConditionalOnProperty(prefix = "ateng.solid.ext.open-platform", name = "enabled", havingValue = "true")
public class OpenPingController {

    private static final DateTimeFormatter SERVER_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /**
     * 开放平台入站连通性自检探针端点（声明 {@link Anonymous} 跳过后台会话校验，并强制要求 {@code open:ping:read}）。
     *
     * @return 当前已验权应用摘要、工作租户与服务端时间
     */
    @Anonymous
    @OpenPlatformScope(BuiltinOpenPlatformScopeDescriptor.SCOPE_PING_READ)
    @GetMapping("/v1/ping")
    public Result<OpenPingVO> ping() {
        OpenAppPrincipal principal = OpenAppContextHolder.get();
        List<String> scopes = principal != null && principal.scopes() != null
                ? new ArrayList<>(principal.scopes())
                : Collections.emptyList();
        return Result.success(OpenPingVO.builder()
                .appKey(principal != null ? principal.appKey() : null)
                .appName(principal != null ? principal.appName() : null)
                .tenantId(principal != null ? principal.tenantId() : null)
                .scopes(scopes)
                .serverTime(LocalDateTime.now().format(SERVER_TIME_FORMATTER))
                .build());
    }
}
