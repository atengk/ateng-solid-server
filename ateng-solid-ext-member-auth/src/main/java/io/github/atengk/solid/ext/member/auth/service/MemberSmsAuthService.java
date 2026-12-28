package io.github.atengk.solid.ext.member.auth.service;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.ext.member.api.command.ResolveMemberBootConfigCommand;
import io.github.atengk.solid.ext.member.api.command.SmsMemberLoginCommand;
import io.github.atengk.solid.ext.member.api.dto.MemberBootConfigDTO;
import io.github.atengk.solid.ext.member.api.dto.MemberLoginResultDTO;
import io.github.atengk.solid.ext.member.api.enums.MemberSmsScene;
import io.github.atengk.solid.ext.member.api.enums.MemberSmsVerifyStatus;
import io.github.atengk.solid.ext.member.api.properties.SolidExtMemberProperties;
import io.github.atengk.solid.ext.member.api.result.ExtMemberResultCode;
import io.github.atengk.solid.ext.member.api.service.RemoteMemberAuthService;
import io.github.atengk.solid.ext.member.api.store.MemberSmsOtpStore;
import io.github.atengk.solid.ext.member.auth.request.SmsLoginRequest;
import io.github.atengk.solid.ext.member.auth.request.SmsSendRequest;
import io.github.atengk.solid.ext.member.auth.sender.MemberSmsSender;
import io.github.atengk.solid.ext.member.auth.support.MemberDeviceTypeResolver;
import io.github.atengk.solid.ext.member.auth.vo.MemberLoginVO;
import io.github.atengk.solid.ext.member.auth.vo.MemberSmsSendVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.util.StringUtils;

import java.security.SecureRandom;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * C 端会员短信验证码发码防刷与登录编排服务（无库、零密钥）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Slf4j
@RequiredArgsConstructor
public class MemberSmsAuthService {

    private static final Pattern PHONE_PATTERN = Pattern.compile("^1[3-9]\\d{9}$");
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final SolidExtMemberProperties properties;
    private final Environment environment;
    private final MemberSmsOtpStore otpStore;
    private final ObjectProvider<MemberSmsSender> smsSenderProvider;
    private final RemoteMemberAuthService remoteMemberAuthService;
    private final MemberSessionService memberSessionService;

    /**
     * 发送 C 端一次性短信验证码，覆盖通道开关、手机号校验、租户/套餐门禁、停用拦截、频控与失败回滚。
     *
     * @param request           发码请求
     * @param mpAppId           可选小程序 AppID
     * @param requestedTenantId 可选租户头
     * @param clientIp          客户端来源 IP
     * @return 冷却与有效期提示
     */
    public MemberSmsSendVO sendCode(
            SmsSendRequest request,
            String mpAppId,
            String requestedTenantId,
            String clientIp
    ) {
        return sendCode(request, null, null, mpAppId, requestedTenantId, clientIp);
    }

    /**
     * 发送 C 端一次性短信验证码（支持多端通用客户端头与历史小程序头）。
     *
     * @param request           发码请求
     * @param clientAppId       可选通用客户端标识头 {@code X-Client-App-Id}
     * @param clientChannel     可选通用客户端渠道头 {@code X-Client-Channel}
     * @param mpAppId           可选小程序 AppID
     * @param requestedTenantId 可选租户头
     * @param clientIp          客户端来源 IP
     * @return 冷却与有效期提示
     */
    public MemberSmsSendVO sendCode(
            SmsSendRequest request,
            String clientAppId,
            String clientChannel,
            String mpAppId,
            String requestedTenantId,
            String clientIp
    ) {
        SolidExtMemberProperties.Sms sms = properties.getSms();
        if (!sms.isEnabled()) {
            throw new BusinessException(ExtMemberResultCode.SMS_CHANNEL_DISABLED);
        }
        MemberSmsScene scene = parseScene(request != null ? request.getScene() : null);

        long tenantId;
        String phone;
        if (scene == MemberSmsScene.DELETE_ACCOUNT) {
            // 注销发码强制要求已登录 satoken-app 且仅向库中本人已绑定手机号发送，防匿名滥用或越权骚扰
            if (!LoginHelper.isLogin(SolidConstants.APP_LOGIN_TYPE)) {
                throw new BusinessException(CommonResultCode.UNAUTHORIZED, "请先登录会员账号后再获取注销验证码");
            }
            Long currentMemberId = LoginHelper.getUserIdAsLong(SolidConstants.APP_LOGIN_TYPE);
            if (currentMemberId == null) {
                throw new BusinessException(CommonResultCode.UNAUTHORIZED, "未识别当前登录会员身份");
            }
            tenantId = parseRequiredSessionTenantId();
            String boundPhone = trimToNull(remoteMemberAuthService.getMemberBoundPhone(tenantId, currentMemberId));
            if (boundPhone == null) {
                throw new BusinessException(ExtMemberResultCode.PHONE_INVALID, "当前会员未绑定手机号");
            }
            String requestedPhone = request != null ? trimToNull(request.getPhone()) : null;
            if (requestedPhone != null) {
                String normalizedRequested = requireValidPhone(requestedPhone);
                if (!boundPhone.equals(normalizedRequested)) {
                    throw new BusinessException(ExtMemberResultCode.PHONE_INVALID, "手机号与当前会员已绑定手机号不匹配");
                }
            }
            phone = boundPhone;
        } else {
            phone = requireValidPhone(request != null ? request.getPhone() : null);
            String effectiveRequestedTenant = requestedTenantId;
            if (!StringUtils.hasText(effectiveRequestedTenant)
                    && scene == MemberSmsScene.BIND_PHONE
                    && LoginHelper.isLogin(SolidConstants.APP_LOGIN_TYPE)) {
                effectiveRequestedTenant = LoginHelper.getTenantId(SolidConstants.APP_LOGIN_TYPE);
            }

            MemberBootConfigDTO bootConfig = remoteMemberAuthService.resolveBootConfig(
                    ResolveMemberBootConfigCommand.builder()
                            .clientAppId(trimToNull(clientAppId))
                            .clientChannel(trimToNull(clientChannel))
                            .mpAppId(trimToNull(mpAppId))
                            .requestedTenantId(trimToNull(effectiveRequestedTenant))
                            .build()
            );
            tenantId = bootConfig.getEffectiveTenantId();

            if (scene == MemberSmsScene.LOGIN && remoteMemberAuthService.isPhoneDisabled(tenantId, phone)) {
                throw new BusinessException(ExtMemberResultCode.MEMBER_DISABLED);
            }
        }

        otpStore.checkSendAllowed(tenantId, scene, phone, clientIp, properties);
        String code = generateNumericCode(sms.getCodeLength());
        otpStore.issueCode(tenantId, scene, phone, clientIp, code, properties);

        boolean prodActive = isProdProfileActive(environment);
        if (!prodActive && sms.isDevLogOnly()) {
            log.info("【非生产开发日志模拟发信】C 端短信验证码已生成: tenantId={}, scene={}, phone={}, code={}",
                    tenantId, scene, maskPhone(phone), code);
            return new MemberSmsSendVO(sms.getResendCooldownSeconds(), sms.getExpireSeconds());
        }

        MemberSmsSender sender = smsSenderProvider != null ? smsSenderProvider.getIfAvailable() : null;
        if (sender == null) {
            otpStore.rollbackIssuedCode(tenantId, scene, phone, code);
            throw new BusinessException(ExtMemberResultCode.SMS_SEND_FAILED);
        }
        try {
            sender.send(phone, code, sms);
        } catch (RuntimeException ex) {
            otpStore.rollbackIssuedCode(tenantId, scene, phone, code);
            log.warn("C 端短信验证码发送失败并已回滚验证码与冷却: tenantId={}, scene={}, phone={}",
                    tenantId, scene, maskPhone(phone), ex);
            throw new BusinessException(ExtMemberResultCode.SMS_SEND_FAILED);
        }
        return new MemberSmsSendVO(sms.getResendCooldownSeconds(), sms.getExpireSeconds());
    }

    /**
     * 原子核销登录短信验证码并委托存储切片登录或自动建档，随后签发 {@code satoken-app} 会话。
     *
     * @param request           短信登录请求
     * @param mpAppId           可选小程序 AppID
     * @param requestedTenantId 可选租户头
     * @param clientIp          客户端来源 IP
     * @return C 端登录响应视图
     */
    public MemberLoginVO loginBySms(
            SmsLoginRequest request,
            String mpAppId,
            String requestedTenantId,
            String clientIp
    ) {
        return loginBySms(request, null, null, mpAppId, requestedTenantId, clientIp);
    }

    /**
     * 原子核销登录短信验证码并委托存储切片登录或自动建档（支持多端通用客户端头与历史小程序头）。
     *
     * @param request           短信登录请求
     * @param clientAppId       可选通用客户端标识头 {@code X-Client-App-Id}
     * @param clientChannel     可选通用客户端渠道头 {@code X-Client-Channel}
     * @param mpAppId           可选小程序 AppID
     * @param requestedTenantId 可选租户头
     * @param clientIp          客户端来源 IP
     * @return C 端登录响应视图
     */
    public MemberLoginVO loginBySms(
            SmsLoginRequest request,
            String clientAppId,
            String clientChannel,
            String mpAppId,
            String requestedTenantId,
            String clientIp
    ) {
        return loginBySms(request, clientAppId, clientChannel, mpAppId, requestedTenantId, null, clientIp);
    }

    /**
     * 原子核销登录短信验证码并委托存储切片登录或自动建档（支持多端通用客户端头与平台头推导设备类型）。
     *
     * @param request           短信登录请求
     * @param clientAppId       可选通用客户端标识头 {@code X-Client-App-Id}
     * @param clientChannel     可选通用客户端渠道头 {@code X-Client-Channel}
     * @param mpAppId           可选小程序 AppID
     * @param requestedTenantId 可选租户头
     * @param appPlatform       可选平台头 {@code X-App-Platform}
     * @param clientIp          客户端来源 IP
     * @return C 端登录响应视图
     */
    public MemberLoginVO loginBySms(
            SmsLoginRequest request,
            String clientAppId,
            String clientChannel,
            String mpAppId,
            String requestedTenantId,
            String appPlatform,
            String clientIp
    ) {
        if (!properties.getSms().isEnabled()) {
            throw new BusinessException(ExtMemberResultCode.SMS_CHANNEL_DISABLED);
        }
        String phone = requireValidPhone(request != null ? request.getPhone() : null);
        String code = request != null ? trimToNull(request.getCode()) : null;
        if (code == null) {
            throw new BusinessException(ExtMemberResultCode.SMS_CODE_INVALID);
        }

        MemberBootConfigDTO bootConfig = remoteMemberAuthService.resolveBootConfig(
                ResolveMemberBootConfigCommand.builder()
                        .clientAppId(trimToNull(clientAppId))
                        .clientChannel(trimToNull(clientChannel))
                        .mpAppId(trimToNull(mpAppId))
                        .requestedTenantId(trimToNull(requestedTenantId))
                        .build()
        );
        long tenantId = bootConfig.getEffectiveTenantId();

        MemberSmsVerifyStatus verifyStatus = otpStore.verifyAndConsume(tenantId, MemberSmsScene.LOGIN, phone, code);
        if (verifyStatus != MemberSmsVerifyStatus.CONSUMED) {
            throw new BusinessException(ExtMemberResultCode.SMS_CODE_INVALID);
        }

        String resolvedDeviceType = MemberDeviceTypeResolver.resolve(
                request.getDeviceType(), appPlatform, MemberDeviceTypeResolver.DEFAULT_H5);
        MemberLoginResultDTO loginResult = remoteMemberAuthService.loginOrRegisterBySms(
                SmsMemberLoginCommand.builder()
                        .requestedTenantId(String.valueOf(tenantId))
                        .clientAppId(trimToNull(clientAppId))
                        .clientChannel(trimToNull(clientChannel))
                        .phone(phone)
                        .deviceType(resolvedDeviceType)
                        .clientIp(trimToNull(clientIp))
                        .build()
        );
        return memberSessionService.issueAppSession(loginResult, clientIp);
    }

    /**
     * 判断当前活跃 Spring Profile 是否命中生产环境标识。
     *
     * @param env 运行环境
     * @return 生产环境返回 {@code true}
     */
    public static boolean isProdProfileActive(Environment env) {
        if (env == null) {
            return false;
        }
        for (String profile : env.getActiveProfiles()) {
            if (!StringUtils.hasText(profile)) {
                continue;
            }
            String lower = profile.trim().toLowerCase(Locale.ROOT);
            if ("prod".equals(lower)
                    || "production".equals(lower)
                    || lower.startsWith("prod-")
                    || lower.startsWith("prod_")) {
                return true;
            }
        }
        return false;
    }

    private static long parseRequiredSessionTenantId() {
        String sessionTenant = trimToNull(LoginHelper.getTenantId(SolidConstants.APP_LOGIN_TYPE));
        if (sessionTenant == null) {
            return SolidConstants.PLATFORM_TENANT_ID;
        }
        try {
            long parsed = Long.parseLong(sessionTenant);
            if (parsed < 0L) {
                throw new BusinessException(CommonResultCode.UNAUTHORIZED, "当前登录会话缺少有效归属租户");
            }
            return parsed;
        } catch (NumberFormatException ex) {
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "当前登录会话缺少有效归属租户");
        }
    }

    private static String requireValidPhone(String rawPhone) {
        if (!StringUtils.hasText(rawPhone)) {
            throw new BusinessException(ExtMemberResultCode.PHONE_INVALID);
        }
        String normalized = rawPhone.trim();
        if (!PHONE_PATTERN.matcher(normalized).matches()) {
            throw new BusinessException(ExtMemberResultCode.PHONE_INVALID);
        }
        return normalized;
    }

    private static MemberSmsScene parseScene(String rawScene) {
        try {
            return MemberSmsScene.fromCode(rawScene);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, ex.getMessage());
        }
    }

    private static String generateNumericCode(int length) {
        StringBuilder builder = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            builder.append(SECURE_RANDOM.nextInt(10));
        }
        return builder.toString();
    }

    private static String maskPhone(String phone) {
        if (phone == null || phone.length() < 7) {
            return "****";
        }
        return phone.substring(0, 3) + "****" + phone.substring(phone.length() - 4);
    }

    private static String trimToNull(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
