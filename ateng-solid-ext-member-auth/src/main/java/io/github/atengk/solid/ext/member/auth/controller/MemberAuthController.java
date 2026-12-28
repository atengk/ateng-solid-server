package io.github.atengk.solid.ext.member.auth.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.satoken.annotation.Anonymous;
import io.github.atengk.boot.web.util.IpUtil;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.member.api.command.AppleLoginCommand;
import io.github.atengk.solid.ext.member.api.command.CheckAppVersionCommand;
import io.github.atengk.solid.ext.member.api.command.MockMemberLoginCommand;
import io.github.atengk.solid.ext.member.api.command.ResolveMemberBootConfigCommand;
import io.github.atengk.solid.ext.member.api.command.WechatAppLoginCommand;
import io.github.atengk.solid.ext.member.api.command.WechatMpLoginCommand;
import io.github.atengk.solid.ext.member.api.dto.MemberAppVersionCheckDTO;
import io.github.atengk.solid.ext.member.api.dto.MemberBootConfigDTO;
import io.github.atengk.solid.ext.member.api.dto.MemberLoginResultDTO;
import io.github.atengk.solid.ext.member.api.properties.SolidExtMemberProperties;
import io.github.atengk.solid.ext.member.api.result.ExtMemberResultCode;
import io.github.atengk.solid.ext.member.api.service.RemoteMemberAuthService;
import io.github.atengk.solid.ext.member.auth.request.AppleLoginRequest;
import io.github.atengk.solid.ext.member.auth.request.MockLoginRequest;
import io.github.atengk.solid.ext.member.auth.request.SmsLoginRequest;
import io.github.atengk.solid.ext.member.auth.request.SmsSendRequest;
import io.github.atengk.solid.ext.member.auth.request.WxAppLoginRequest;
import io.github.atengk.solid.ext.member.auth.request.WxMpLoginRequest;
import io.github.atengk.solid.ext.member.auth.service.MemberSessionService;
import io.github.atengk.solid.ext.member.auth.service.MemberSmsAuthService;
import io.github.atengk.solid.ext.member.auth.support.MemberDeviceTypeResolver;
import io.github.atengk.solid.ext.member.auth.vo.MemberLoginVO;
import io.github.atengk.solid.ext.member.auth.vo.MemberSmsSendVO;
import io.github.atengk.solid.system.api.dto.TenantSummaryDTO;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * C 端会员认证入口控制器（路由前缀：{@code /app/auth}），无库无密钥，仅在扩展总开关开启时挂载。
 * <p>
 * 遵循 {@code ArchitectureGuardTest} 规则 35，严禁在类上标注 {@code @Anonymous}，
 * 每个端点必须显式声明 {@code @Anonymous} 或 {@code @SaCheckLogin}。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-24
 */
@RestController
@RequestMapping("/app/auth")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.member", name = "enabled", havingValue = "true")
public class MemberAuthController {

    private final SolidExtMemberProperties properties;
    private final Environment environment;
    private final RemoteMemberAuthService remoteMemberAuthService;
    private final ObjectProvider<RemoteTenantService> remoteTenantServiceProvider;
    private final MemberSmsAuthService memberSmsAuthService;
    private final MemberSessionService memberSessionService;

    /**
     * 获取 C 端启动引导公开配置（零密钥，按路由真值表裁决最终有效租户与多端登录能力位）。
     *
     * @param clientAppId   请求头 {@code X-Client-App-Id}
     * @param clientChannel 请求头 {@code X-Client-Channel}
     * @param headerAppId   请求头 {@code X-Mp-App-Id}
     * @param queryAppId    可选 query 参数 {@code appId}
     * @param tenantHeader  请求头 {@code X-Tenant-Id}
     * @return 引导公开配置
     */
    @Anonymous
    @GetMapping("/boot-config")
    public Result<MemberBootConfigDTO> getBootConfig(
            @RequestHeader(value = SolidConstants.CLIENT_APP_ID_HEADER_NAME, required = false) String clientAppId,
            @RequestHeader(value = SolidConstants.CLIENT_CHANNEL_HEADER_NAME, required = false) String clientChannel,
            @RequestHeader(value = SolidConstants.MP_APP_ID_HEADER_NAME, required = false) String headerAppId,
            @RequestParam(value = "appId", required = false) String queryAppId,
            @RequestHeader(value = SolidConstants.TENANT_HEADER_NAME, required = false) String tenantHeader
    ) {
        String effectiveAppId = firstNonBlank(headerAppId, queryAppId);
        MemberBootConfigDTO dto = remoteMemberAuthService.resolveBootConfig(
                ResolveMemberBootConfigCommand.builder()
                        .clientAppId(trimToNull(clientAppId))
                        .clientChannel(trimToNull(clientChannel))
                        .mpAppId(effectiveAppId)
                        .requestedTenantId(trimToNull(tenantHeader))
                        .build()
        );
        return Result.success(dto);
    }

    /**
     * 查询可用门店租户最小公开摘要列表（受 {@code allow-public-tenant-list} 开关门控，默认关闭防客户枚举）。
     *
     * @param keyword 可选关键字（按租户名称或编码大小写不敏感包含过滤）
     * @return 可用租户最小摘要列表
     */
    @Anonymous
    @GetMapping("/tenants")
    public Result<List<TenantSummaryDTO>> listPublicTenants(
            @RequestParam(value = "keyword", required = false) String keyword
    ) {
        if (!properties.isAllowPublicTenantList()) {
            throw new BusinessException(ExtMemberResultCode.PUBLIC_TENANT_LIST_DISABLED);
        }
        RemoteTenantService tenantService = remoteTenantServiceProvider != null
                ? remoteTenantServiceProvider.getIfAvailable()
                : null;
        if (tenantService == null) {
            return Result.success(Collections.emptyList());
        }
        List<TenantSummaryDTO> tenants = tenantService.listAvailableTenants();
        if (tenants == null || tenants.isEmpty()) {
            return Result.success(Collections.emptyList());
        }
        String normalizedKeyword = trimToNull(keyword);
        if (normalizedKeyword == null) {
            return Result.success(tenants);
        }
        String lowerKeyword = normalizedKeyword.toLowerCase(Locale.ROOT);
        List<TenantSummaryDTO> filtered = tenants.stream()
                .filter(t -> matchesKeyword(t, lowerKeyword))
                .toList();
        return Result.success(filtered);
    }

    /**
     * 微信小程序静默登录或携带手机号快速验证凭证登录。
     *
     * @param request      登录请求载荷
     * @param headerAppId  请求头 {@code X-Mp-App-Id}
     * @param tenantHeader 请求头 {@code X-Tenant-Id}
     * @param httpRequest  当前 HTTP 请求
     * @return C 端登录响应视图
     */
    @Anonymous
    @PostMapping("/wx-mp/login")
    public Result<MemberLoginVO> loginByWechatMp(
            @Valid @RequestBody WxMpLoginRequest request,
            @RequestHeader(value = SolidConstants.MP_APP_ID_HEADER_NAME, required = false) String headerAppId,
            @RequestHeader(value = SolidConstants.TENANT_HEADER_NAME, required = false) String tenantHeader,
            HttpServletRequest httpRequest
    ) {
        String effectiveAppId = firstNonBlank(headerAppId, request.getAppId());
        String clientIp = IpUtil.getClientIp(httpRequest);
        MemberLoginResultDTO result = remoteMemberAuthService.loginByWechatMp(
                WechatMpLoginCommand.builder()
                        .mpAppId(effectiveAppId)
                        .requestedTenantId(trimToNull(tenantHeader))
                        .jsCode(request.getJsCode())
                        .phoneCode(request.getPhoneCode())
                        .clientIp(clientIp)
                        .build()
        );
        return Result.success(memberSessionService.issueAppSession(result, clientIp));
    }

    /**
     * 微信 App（开放平台移动应用）原生授权码登录，同租户自动经 {@code unionId} 互通微信小程序会员。
     *
     * @param request       微信 App 登录请求载荷
     * @param clientAppId   请求头 {@code X-Client-App-Id}
     * @param clientChannel 请求头 {@code X-Client-Channel}
     * @param appPlatform   请求头 {@code X-App-Platform}
     * @param tenantHeader  请求头 {@code X-Tenant-Id}
     * @param httpRequest   当前 HTTP 请求
     * @return C 端登录响应视图
     */
    @Anonymous
    @PostMapping("/wx-app/login")
    public Result<MemberLoginVO> loginByWechatApp(
            @Valid @RequestBody WxAppLoginRequest request,
            @RequestHeader(value = SolidConstants.CLIENT_APP_ID_HEADER_NAME, required = false) String clientAppId,
            @RequestHeader(value = SolidConstants.CLIENT_CHANNEL_HEADER_NAME, required = false) String clientChannel,
            @RequestHeader(value = SolidConstants.APP_PLATFORM_HEADER_NAME, required = false) String appPlatform,
            @RequestHeader(value = SolidConstants.TENANT_HEADER_NAME, required = false) String tenantHeader,
            HttpServletRequest httpRequest
    ) {
        String clientIp = IpUtil.getClientIp(httpRequest);
        String deviceType = MemberDeviceTypeResolver.resolve(
                request.getDeviceType(), appPlatform, MemberDeviceTypeResolver.DEFAULT_MOBILE_APP);
        MemberLoginResultDTO result = remoteMemberAuthService.loginByWechatApp(
                WechatAppLoginCommand.builder()
                        .clientAppId(trimToNull(clientAppId))
                        .clientChannel(trimToNull(clientChannel))
                        .requestedTenantId(trimToNull(tenantHeader))
                        .appId(trimToNull(request.getAppId()))
                        .code(request.getCode())
                        .deviceType(deviceType)
                        .clientIp(clientIp)
                        .build()
        );
        return Result.success(memberSessionService.issueAppSession(result, clientIp));
    }

    /**
     * Sign in with Apple 原生登录（RS256 JWKS 验签，配置完整 {@code .p8} 时自动换取注销用 {@code refresh_token} 加密落盘）。
     *
     * @param request       Apple 登录请求载荷
     * @param clientAppId   请求头 {@code X-Client-App-Id}
     * @param clientChannel 请求头 {@code X-Client-Channel}
     * @param appPlatform   请求头 {@code X-App-Platform}
     * @param tenantHeader  请求头 {@code X-Tenant-Id}
     * @param httpRequest   当前 HTTP 请求
     * @return C 端登录响应视图
     */
    @Anonymous
    @PostMapping("/apple/login")
    public Result<MemberLoginVO> loginByApple(
            @Valid @RequestBody AppleLoginRequest request,
            @RequestHeader(value = SolidConstants.CLIENT_APP_ID_HEADER_NAME, required = false) String clientAppId,
            @RequestHeader(value = SolidConstants.CLIENT_CHANNEL_HEADER_NAME, required = false) String clientChannel,
            @RequestHeader(value = SolidConstants.APP_PLATFORM_HEADER_NAME, required = false) String appPlatform,
            @RequestHeader(value = SolidConstants.TENANT_HEADER_NAME, required = false) String tenantHeader,
            HttpServletRequest httpRequest
    ) {
        String clientIp = IpUtil.getClientIp(httpRequest);
        String deviceType = MemberDeviceTypeResolver.resolve(
                request.getDeviceType(), appPlatform, MemberDeviceTypeResolver.DEFAULT_MOBILE_APP);
        MemberLoginResultDTO result = remoteMemberAuthService.loginByApple(
                AppleLoginCommand.builder()
                        .clientAppId(trimToNull(clientAppId))
                        .clientChannel(trimToNull(clientChannel))
                        .requestedTenantId(trimToNull(tenantHeader))
                        .appId(trimToNull(request.getAppId()))
                        .identityToken(request.getIdentityToken())
                        .authorizationCode(request.getAuthorizationCode())
                        .rawNonce(request.getRawNonce())
                        .nonce(request.getNonce())
                        .nickname(request.getNickname())
                        .deviceType(deviceType)
                        .clientIp(clientIp)
                        .build()
        );
        return Result.success(memberSessionService.issueAppSession(result, clientIp));
    }

    /**
     * 发送 C 端一次性短信验证码（支持 {@code LOGIN}、{@code BIND_PHONE} 与须登录态的 {@code DELETE_ACCOUNT} 场景隔离）。
     *
     * @param request      发码请求载荷
     * @param clientAppId  请求头 {@code X-Client-App-Id}
     * @param clientChannel 请求头 {@code X-Client-Channel}
     * @param headerAppId  请求头 {@code X-Mp-App-Id}
     * @param tenantHeader 请求头 {@code X-Tenant-Id}
     * @param httpRequest  当前 HTTP 请求
     * @return 冷却与有效期提示
     */
    @Anonymous
    @PostMapping("/sms/send")
    public Result<MemberSmsSendVO> sendSmsCode(
            @Valid @RequestBody SmsSendRequest request,
            @RequestHeader(value = SolidConstants.CLIENT_APP_ID_HEADER_NAME, required = false) String clientAppId,
            @RequestHeader(value = SolidConstants.CLIENT_CHANNEL_HEADER_NAME, required = false) String clientChannel,
            @RequestHeader(value = SolidConstants.MP_APP_ID_HEADER_NAME, required = false) String headerAppId,
            @RequestHeader(value = SolidConstants.TENANT_HEADER_NAME, required = false) String tenantHeader,
            HttpServletRequest httpRequest
    ) {
        String clientIp = IpUtil.getClientIp(httpRequest);
        return Result.success(memberSmsAuthService.sendCode(
                request,
                trimToNull(clientAppId),
                trimToNull(clientChannel),
                trimToNull(headerAppId),
                trimToNull(tenantHeader),
                clientIp
        ));
    }

    /**
     * C 端短信验证码登录或自动建档。
     *
     * @param request      短信登录请求载荷
     * @param headerAppId  请求头 {@code X-Mp-App-Id}
     * @param tenantHeader 请求头 {@code X-Tenant-Id}
     * @param httpRequest  当前 HTTP 请求
     * @return C 端登录响应视图
     */
    @Anonymous
    @PostMapping("/sms/login")
    public Result<MemberLoginVO> loginBySms(
            @Valid @RequestBody SmsLoginRequest request,
            @RequestHeader(value = SolidConstants.CLIENT_APP_ID_HEADER_NAME, required = false) String clientAppId,
            @RequestHeader(value = SolidConstants.CLIENT_CHANNEL_HEADER_NAME, required = false) String clientChannel,
            @RequestHeader(value = SolidConstants.MP_APP_ID_HEADER_NAME, required = false) String headerAppId,
            @RequestHeader(value = SolidConstants.APP_PLATFORM_HEADER_NAME, required = false) String appPlatform,
            @RequestHeader(value = SolidConstants.TENANT_HEADER_NAME, required = false) String tenantHeader,
            HttpServletRequest httpRequest
    ) {
        String clientIp = IpUtil.getClientIp(httpRequest);
        return Result.success(memberSmsAuthService.loginBySms(
                request,
                trimToNull(clientAppId),
                trimToNull(clientChannel),
                trimToNull(headerAppId),
                trimToNull(tenantHeader),
                trimToNull(appPlatform),
                clientIp
        ));
    }

    /**
     * 非生产环境 C 端演示模拟登录（支持空体请求，生产环境强制熔断）。
     *
     * @param request       可选模拟参数
     * @param clientAppId   请求头 {@code X-Client-App-Id}
     * @param clientChannel 请求头 {@code X-Client-Channel}
     * @param headerAppId   请求头 {@code X-Mp-App-Id}
     * @param appPlatform   请求头 {@code X-App-Platform}
     * @param tenantHeader  请求头 {@code X-Tenant-Id}
     * @param httpRequest   当前 HTTP 请求
     * @return C 端登录响应视图
     */
    @Anonymous
    @PostMapping("/mock/login")
    public Result<MemberLoginVO> loginByMock(
            @RequestBody(required = false) MockLoginRequest request,
            @RequestHeader(value = SolidConstants.CLIENT_APP_ID_HEADER_NAME, required = false) String clientAppId,
            @RequestHeader(value = SolidConstants.CLIENT_CHANNEL_HEADER_NAME, required = false) String clientChannel,
            @RequestHeader(value = SolidConstants.MP_APP_ID_HEADER_NAME, required = false) String headerAppId,
            @RequestHeader(value = SolidConstants.APP_PLATFORM_HEADER_NAME, required = false) String appPlatform,
            @RequestHeader(value = SolidConstants.TENANT_HEADER_NAME, required = false) String tenantHeader,
            HttpServletRequest httpRequest
    ) {
        if (!properties.isMockLoginEnabled() || MemberSmsAuthService.isProdProfileActive(environment)) {
            throw new BusinessException(ExtMemberResultCode.MOCK_LOGIN_DISABLED);
        }
        String clientIp = IpUtil.getClientIp(httpRequest);
        String deviceType = MemberDeviceTypeResolver.resolve(
                request != null ? request.getDeviceType() : null,
                appPlatform,
                MemberDeviceTypeResolver.DEFAULT_MOCK
        );
        MockMemberLoginCommand command = MockMemberLoginCommand.builder()
                .requestedTenantId(trimToNull(tenantHeader))
                .clientAppId(trimToNull(clientAppId))
                .clientChannel(trimToNull(clientChannel))
                .mpAppId(firstNonBlank(headerAppId, request != null ? request.getAppId() : null))
                .phone(request != null ? request.getPhone() : null)
                .nickname(request != null ? request.getNickname() : null)
                .openId(request != null ? request.getOpenId() : null)
                .deviceType(deviceType)
                .clientIp(clientIp)
                .build();
        MemberLoginResultDTO result = remoteMemberAuthService.loginByMock(command);
        return Result.success(memberSessionService.issueAppSession(result, clientIp));
    }

    /**
     * C 端原生 App 三态版本检查（独立品牌态查归属租户，聚合态或无客户端头固定查平台租户 {@code 0}）。
     *
     * @param platform      运行平台（{@code ANDROID} / {@code IOS}）
     * @param versionCode   当前客户端正整数构建号
     * @param clientAppId   请求头 {@code X-Client-App-Id}
     * @param clientChannel 请求头 {@code X-Client-Channel}
     * @param headerAppId   请求头 {@code X-Mp-App-Id}
     * @param tenantHeader  请求头 {@code X-Tenant-Id}
     * @return 三态更新引导视图
     */
    @Anonymous
    @GetMapping("/app-version/check")
    public Result<MemberAppVersionCheckDTO> checkAppVersion(
            @RequestParam(value = "platform", required = false) String platform,
            @RequestParam(value = "versionCode", required = false) Integer versionCode,
            @RequestHeader(value = SolidConstants.CLIENT_APP_ID_HEADER_NAME, required = false) String clientAppId,
            @RequestHeader(value = SolidConstants.CLIENT_CHANNEL_HEADER_NAME, required = false) String clientChannel,
            @RequestHeader(value = SolidConstants.MP_APP_ID_HEADER_NAME, required = false) String headerAppId,
            @RequestHeader(value = SolidConstants.TENANT_HEADER_NAME, required = false) String tenantHeader
    ) {
        MemberAppVersionCheckDTO dto = remoteMemberAuthService.checkAppVersion(
                CheckAppVersionCommand.builder()
                        .clientAppId(trimToNull(clientAppId))
                        .clientChannel(trimToNull(clientChannel))
                        .mpAppId(trimToNull(headerAppId))
                        .requestedTenantId(trimToNull(tenantHeader))
                        .platform(trimToNull(platform))
                        .versionCode(versionCode)
                        .build()
        );
        return Result.success(dto);
    }

    /**
     * 注销当前设备持有的 {@code satoken-app} 会话令牌。
     *
     * @return 空成功响应
     */
    @SaCheckLogin(type = SolidConstants.APP_LOGIN_TYPE)
    @PostMapping("/logout")
    public Result<Void> logout() {
        memberSessionService.logoutCurrentDevice();
        return Result.success();
    }

    private static boolean matchesKeyword(TenantSummaryDTO tenant, String lowerKeyword) {
        if (tenant == null) {
            return false;
        }
        boolean matchName = StringUtils.hasText(tenant.tenantName())
                && tenant.tenantName().toLowerCase(Locale.ROOT).contains(lowerKeyword);
        boolean matchCode = StringUtils.hasText(tenant.tenantCode())
                && tenant.tenantCode().toLowerCase(Locale.ROOT).contains(lowerKeyword);
        return matchName || matchCode;
    }

    private static String firstNonBlank(String primary, String fallback) {
        String p = trimToNull(primary);
        return p != null ? p : trimToNull(fallback);
    }

    private static String trimToNull(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
