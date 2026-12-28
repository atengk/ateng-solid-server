package io.github.atengk.solid.ext.member.auth;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.boot.sms.properties.SmsProperties;
import io.github.atengk.boot.sms.properties.SmsSandboxProperties;
import io.github.atengk.boot.sms.template.SmsTemplate;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.member.api.command.SmsMemberLoginCommand;
import io.github.atengk.solid.ext.member.api.dto.MemberBootConfigDTO;
import io.github.atengk.solid.ext.member.api.dto.MemberLoginResultDTO;
import io.github.atengk.solid.ext.member.api.enums.MemberSmsScene;
import io.github.atengk.solid.ext.member.api.enums.MemberSmsVerifyStatus;
import io.github.atengk.solid.ext.member.api.properties.SolidExtMemberProperties;
import io.github.atengk.solid.ext.member.api.result.ExtMemberResultCode;
import io.github.atengk.solid.ext.member.api.service.RemoteMemberAuthService;
import io.github.atengk.solid.ext.member.api.store.MemberSmsOtpStore;
import io.github.atengk.solid.ext.member.auth.guard.ExtMemberAuthProdFailFastGuard;
import io.github.atengk.solid.ext.member.auth.request.AppleLoginRequest;
import io.github.atengk.solid.ext.member.auth.request.SmsLoginRequest;
import io.github.atengk.solid.ext.member.auth.request.SmsSendRequest;
import io.github.atengk.solid.ext.member.auth.request.WxAppLoginRequest;
import io.github.atengk.solid.ext.member.auth.sender.MemberSmsSender;
import io.github.atengk.solid.ext.member.auth.service.MemberSessionService;
import io.github.atengk.solid.ext.member.auth.service.MemberSmsAuthService;
import io.github.atengk.solid.ext.member.auth.store.InMemoryMemberSmsOtpStore;
import io.github.atengk.solid.ext.member.auth.store.RedisMemberSmsOtpStore;
import io.github.atengk.solid.ext.member.auth.support.MemberDeviceTypeResolver;
import io.github.atengk.solid.ext.member.auth.vo.MemberLoginVO;
import io.github.atengk.solid.ext.member.auth.vo.MemberSmsSendVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.env.MockEnvironment;

import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link MemberSmsAuthService} 发码登录编排与 {@link ExtMemberAuthProdFailFastGuard} 生产熔断守卫单元测试。
 *
 * @author Ateng
 * @since 2026-12-24
 */
class MemberAuthServiceAndGuardTest {

    @Test
    @DisplayName("短信通道关闭、非法手机号与停用会员 LOGIN 发码应前置精准拦截")
    void smsAuthServiceShouldEnforcePreconditions() {
        SolidExtMemberProperties props = new SolidExtMemberProperties();
        props.setEnabled(true);
        props.getSms().setEnabled(false);

        MockEnvironment env = new MockEnvironment().withProperty("test", "true");
        InMemoryMemberSmsOtpStore store = new InMemoryMemberSmsOtpStore(100);
        RemoteMemberAuthService remoteAuth = mock(RemoteMemberAuthService.class);
        MemberSessionService sessionService = mock(MemberSessionService.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<MemberSmsSender> senderProvider = mock(ObjectProvider.class);

        MemberSmsAuthService service = new MemberSmsAuthService(props, env, store, senderProvider, remoteAuth, sessionService);
        SmsSendRequest sendReq = new SmsSendRequest();
        sendReq.setPhone("13800138000");

        assertThatThrownBy(() -> service.sendCode(sendReq, null, "0", "127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtMemberResultCode.SMS_CHANNEL_DISABLED.getCode());

        props.getSms().setEnabled(true);
        sendReq.setPhone("not-a-phone");
        assertThatThrownBy(() -> service.sendCode(sendReq, null, "0", "127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtMemberResultCode.PHONE_INVALID.getCode());

        sendReq.setPhone("13800138000");
        when(remoteAuth.resolveBootConfig(any())).thenReturn(MemberBootConfigDTO.builder().effectiveTenantId(0L).build());
        when(remoteAuth.isPhoneDisabled(0L, "13800138000")).thenReturn(true);
        assertThatThrownBy(() -> service.sendCode(sendReq, null, "0", "127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtMemberResultCode.MEMBER_DISABLED.getCode());
    }

    @Test
    @DisplayName("非生产 devLogOnly 放行，发信异常回滚本码与冷却并抛 127020，核销失败抛 127018")
    void smsAuthServiceShouldHandleDevLogRollbackAndLogin() {
        SolidExtMemberProperties props = new SolidExtMemberProperties();
        props.setEnabled(true);
        props.getSms().setEnabled(true);
        props.getSms().setDevLogOnly(true);
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("dev");

        InMemoryMemberSmsOtpStore store = new InMemoryMemberSmsOtpStore(100);
        RemoteMemberAuthService remoteAuth = mock(RemoteMemberAuthService.class);
        when(remoteAuth.resolveBootConfig(any())).thenReturn(MemberBootConfigDTO.builder().effectiveTenantId(5L).build());
        when(remoteAuth.isPhoneDisabled(eq(5L), any())).thenReturn(false);

        AtomicReference<String> capturedCode = new AtomicReference<>();
        MemberSessionService sessionService = mock(MemberSessionService.class);
        when(sessionService.issueAppSession(any(), any())).thenReturn(MemberLoginVO.builder().tokenName("satoken-app").tokenValue("tk-1").build());

        @SuppressWarnings("unchecked")
        ObjectProvider<MemberSmsSender> senderProvider = mock(ObjectProvider.class);
        when(senderProvider.getIfAvailable()).thenReturn((phone, code, smsProps) -> {
            capturedCode.set(code);
            throw new IllegalStateException("sms gateway timeout");
        });

        MemberSmsAuthService service = new MemberSmsAuthService(props, env, store, senderProvider, remoteAuth, sessionService);
        SmsSendRequest req = new SmsSendRequest();
        req.setPhone("13800138010");
        MemberSmsSendVO vo = service.sendCode(req, null, "5", "127.0.0.1");
        assertThat(vo.cooldownSeconds()).isEqualTo(60);

        // 关闭 devLogOnly 后发信异常必须触发回滚并抛 127020
        props.getSms().setDevLogOnly(false);
        SmsSendRequest failReq = new SmsSendRequest();
        failReq.setPhone("13800138011");
        assertThatThrownBy(() -> service.sendCode(failReq, null, "5", "127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtMemberResultCode.SMS_SEND_FAILED.getCode());
        assertThat(store.verifyAndConsume(5L, MemberSmsScene.LOGIN, "13800138011", capturedCode.get()))
                .isEqualTo(MemberSmsVerifyStatus.EXPIRED_OR_MISSING);

        // 错误验证码登录抛 127018；正确核销后签发会话
        store.issueCode(5L, MemberSmsScene.LOGIN, "13800138012", "127.0.0.1", "246810", props);
        SmsLoginRequest badLogin = new SmsLoginRequest();
        badLogin.setPhone("13800138012");
        badLogin.setCode("000000");
        assertThatThrownBy(() -> service.loginBySms(badLogin, null, "5", "127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtMemberResultCode.SMS_CODE_INVALID.getCode());

        when(remoteAuth.loginOrRegisterBySms(any())).thenReturn(MemberLoginResultDTO.builder().tenantId(5L).memberId(99L).build());
        badLogin.setCode("246810");
        assertThat(service.loginBySms(badLogin, null, "5", "127.0.0.1").getTokenValue()).isEqualTo("tk-1");
    }

    @Test
    @DisplayName("prod 守卫应阻断模拟登录、缺失 Redis/内存实现与全部不合规短信配置，合法配置与非 prod 放行")
    void prodFailFastGuardShouldCoverAllChecks() {
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        MockEnvironment devEnv = new MockEnvironment();
        devEnv.setActiveProfiles("dev");

        // 非 prod 直接放行
        SolidExtMemberProperties devProps = new SolidExtMemberProperties();
        devProps.setEnabled(true);
        devProps.setMockLoginEnabled(true);
        assertThatCode(() -> new ExtMemberAuthProdFailFastGuard(
                devProps, devEnv, new StaticListableBeanFactory(), emptyProvider()
        ).afterSingletonsInstantiated()).doesNotThrowAnyException();

        // 1. 模拟登录双锁死
        SolidExtMemberProperties p1 = baseProdProps();
        p1.setMockLoginEnabled(true);
        assertThatThrownBy(() -> runGuard(p1, prodEnv, validRedisFactory(), redisOtpStore()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("模拟登录");

        SolidExtMemberProperties p2 = baseProdProps();
        p2.setAllowMockInProd(true);
        assertThatThrownBy(() -> runGuard(p2, prodEnv, validRedisFactory(), redisOtpStore()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("模拟登录");

        // 2. 缺少 StringRedisTemplate 或误用 InMemoryMemberSmsOtpStore
        assertThatThrownBy(() -> runGuard(baseProdProps(), prodEnv, new StaticListableBeanFactory(), redisOtpStore()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("StringRedisTemplate");

        assertThatThrownBy(() -> runGuard(baseProdProps(), prodEnv, validRedisFactory(), new InMemoryMemberSmsOtpStore(100)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("InMemoryMemberSmsOtpStore");

        // 3. 短信开启下的全部违规配置
        SolidExtMemberProperties smsProps = baseProdProps();
        smsProps.getSms().setEnabled(true);
        smsProps.getSms().setChannel("aliyun");
        smsProps.getSms().setTemplateId("SMS_123456");

        assertThatThrownBy(() -> runGuard(smsProps, prodEnv, validRedisFactory(), redisOtpStore()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SmsTemplate");

        smsProps.getSms().setDevLogOnly(true);
        assertThatThrownBy(() -> runGuard(smsProps, prodEnv, validSmsFactory(validSmsProperties()), redisOtpStore()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("dev-log-only");

        smsProps.getSms().setDevLogOnly(false);
        smsProps.getSms().setTemplateId("");
        assertThatThrownBy(() -> runGuard(smsProps, prodEnv, validSmsFactory(validSmsProperties()), redisOtpStore()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("template-id");

        smsProps.getSms().setTemplateId("SMS_123456");
        smsProps.getSms().setChannel("mock");
        assertThatThrownBy(() -> runGuard(smsProps, prodEnv, validSmsFactory(validSmsProperties()), redisOtpStore()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("mock");

        smsProps.getSms().setChannel("aliyun");
        SmsProperties mockAllowed = validSmsProperties();
        mockAllowed.setAllowMockInProd(true);
        assertThatThrownBy(() -> runGuard(smsProps, prodEnv, validSmsFactory(mockAllowed), redisOtpStore()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("allow-mock-in-prod");

        SmsProperties sandboxEnabled = validSmsProperties();
        SmsSandboxProperties sb1 = new SmsSandboxProperties();
        sb1.setEnabled(true);
        sandboxEnabled.setSandbox(sb1);
        assertThatThrownBy(() -> runGuard(smsProps, prodEnv, validSmsFactory(sandboxEnabled), redisOtpStore()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("sandbox");

        SmsProperties sandboxLogOnly = validSmsProperties();
        SmsSandboxProperties sb2 = new SmsSandboxProperties();
        sb2.setLogOnly(true);
        sandboxLogOnly.setSandbox(sb2);
        assertThatThrownBy(() -> runGuard(smsProps, prodEnv, validSmsFactory(sandboxLogOnly), redisOtpStore()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("sandbox");

        // 全合规配置放行
        assertThatCode(() -> runGuard(smsProps, prodEnv, validSmsFactory(validSmsProperties()), redisOtpStore()))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("统一设备类型推导、新登录请求体敏感字段脱敏与短信登录平台头透传")
    void shouldResolveDeviceTypesExcludeSecretsAndForwardSmsPlatform() {
        assertThat(MemberDeviceTypeResolver.resolve(" custom-pad ", "IOS", MemberDeviceTypeResolver.DEFAULT_MOBILE_APP))
                .isEqualTo("CUSTOM-PAD");
        assertThat(MemberDeviceTypeResolver.resolve(null, "android", MemberDeviceTypeResolver.DEFAULT_MOBILE_APP))
                .isEqualTo("APP-ANDROID");
        assertThat(MemberDeviceTypeResolver.resolve(" ", "IOS", MemberDeviceTypeResolver.DEFAULT_H5))
                .isEqualTo("APP-IOS");
        assertThat(MemberDeviceTypeResolver.resolve(null, "HARMONY", MemberDeviceTypeResolver.DEFAULT_MOBILE_APP))
                .isEqualTo("MOBILE-APP");
        assertThat(MemberDeviceTypeResolver.resolve(null, null, MemberDeviceTypeResolver.DEFAULT_MOCK))
                .isEqualTo("MOCK");
        assertThat(MemberSessionService.TERMINAL_EXTRA_LOGIN_AT_EPOCH_SEC).isEqualTo("loginAtEpochSec");

        WxAppLoginRequest wxAppReq = new WxAppLoginRequest();
        wxAppReq.setCode("secret-code-123");
        assertThat(wxAppReq.toString()).doesNotContain("secret-code-123");

        AppleLoginRequest appleReq = new AppleLoginRequest();
        appleReq.setIdentityToken("secret-id-token");
        appleReq.setAuthorizationCode("secret-auth-code");
        appleReq.setRawNonce("secret-raw-nonce");
        appleReq.setNonce("secret-nonce");
        assertThat(appleReq.toString())
                .doesNotContain("secret-id-token")
                .doesNotContain("secret-auth-code")
                .doesNotContain("secret-raw-nonce")
                .doesNotContain("secret-nonce");

        SolidExtMemberProperties props = new SolidExtMemberProperties();
        props.setEnabled(true);
        props.getSms().setEnabled(true);
        InMemoryMemberSmsOtpStore store = new InMemoryMemberSmsOtpStore(100);
        store.issueCode(7L, MemberSmsScene.LOGIN, "13800138099", "127.0.0.1", "654321", props);
        RemoteMemberAuthService remoteAuth = mock(RemoteMemberAuthService.class);
        when(remoteAuth.resolveBootConfig(any())).thenReturn(MemberBootConfigDTO.builder().effectiveTenantId(7L).build());
        when(remoteAuth.loginOrRegisterBySms(any())).thenReturn(MemberLoginResultDTO.builder().tenantId(7L).memberId(88L).build());
        MemberSessionService sessionService = mock(MemberSessionService.class);
        when(sessionService.issueAppSession(any(), any())).thenReturn(MemberLoginVO.builder().tokenValue("tk-sms").build());

        MemberSmsAuthService smsAuthService = new MemberSmsAuthService(
                props, new MockEnvironment(), store, mock(ObjectProvider.class), remoteAuth, sessionService);
        SmsLoginRequest loginReq = new SmsLoginRequest();
        loginReq.setPhone("13800138099");
        loginReq.setCode("654321");

        smsAuthService.loginBySms(loginReq, "app-1", "MOBILE_APP", null, "7", "IOS", "10.0.0.1");
        ArgumentCaptor<SmsMemberLoginCommand> cmdCaptor = ArgumentCaptor.forClass(SmsMemberLoginCommand.class);
        org.mockito.Mockito.verify(remoteAuth).loginOrRegisterBySms(cmdCaptor.capture());
        assertThat(cmdCaptor.getValue().getClientAppId()).isEqualTo("app-1");
        assertThat(cmdCaptor.getValue().getClientChannel()).isEqualTo("MOBILE_APP");
        assertThat(cmdCaptor.getValue().getDeviceType()).isEqualTo("APP-IOS");
    }

    @Test
    @DisplayName("DELETE_ACCOUNT 发码必须拦截匿名(401)、未绑手机(127004)与越权手机号(127004)，留空自动向本人发码")
    void shouldGuardDeleteAccountSmsSendScene() {
        SolidExtMemberProperties props = new SolidExtMemberProperties();
        props.setEnabled(true);
        props.getSms().setEnabled(true);
        props.getSms().setDevLogOnly(true);
        MockEnvironment devEnv = new MockEnvironment();
        devEnv.setActiveProfiles("dev");

        InMemoryMemberSmsOtpStore store = new InMemoryMemberSmsOtpStore(100);
        RemoteMemberAuthService remoteAuth = mock(RemoteMemberAuthService.class);
        MemberSessionService sessionService = mock(MemberSessionService.class);
        AtomicReference<String> sentPhone = new AtomicReference<>();
        AtomicReference<String> sentCode = new AtomicReference<>();
        @SuppressWarnings("unchecked")
        ObjectProvider<MemberSmsSender> senderProvider = mock(ObjectProvider.class);
        when(senderProvider.getIfAvailable()).thenReturn((phone, code, smsProps) -> {
            sentPhone.set(phone);
            sentCode.set(code);
        });
        props.getSms().setDevLogOnly(false);

        MemberSmsAuthService service = new MemberSmsAuthService(
                props, devEnv, store, senderProvider, remoteAuth, sessionService
        );
        SmsSendRequest req = new SmsSendRequest();
        req.setScene("DELETE_ACCOUNT");

        try (MockedStatic<LoginHelper> helper = Mockito.mockStatic(LoginHelper.class)) {
            // 1. 匿名未登录 -> 401
            helper.when(() -> LoginHelper.isLogin(SolidConstants.APP_LOGIN_TYPE)).thenReturn(false);
            assertThatThrownBy(() -> service.sendCode(req, null, "999", "127.0.0.1"))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code")
                    .isEqualTo(CommonResultCode.UNAUTHORIZED.getCode());

            // 2. 已登录但未绑手机 -> 127004
            helper.when(() -> LoginHelper.isLogin(SolidConstants.APP_LOGIN_TYPE)).thenReturn(true);
            helper.when(() -> LoginHelper.getUserIdAsLong(SolidConstants.APP_LOGIN_TYPE)).thenReturn(50L);
            helper.when(() -> LoginHelper.getTenantId(SolidConstants.APP_LOGIN_TYPE)).thenReturn("9");
            when(remoteAuth.getMemberBoundPhone(9L, 50L)).thenReturn(null);
            assertThatThrownBy(() -> service.sendCode(req, null, "999", "127.0.0.1"))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code")
                    .isEqualTo(ExtMemberResultCode.PHONE_INVALID.getCode());

            // 3. 传入他人手机号 -> 127004
            when(remoteAuth.getMemberBoundPhone(9L, 50L)).thenReturn("13800138050");
            req.setPhone("13900139999");
            assertThatThrownBy(() -> service.sendCode(req, null, "999", "127.0.0.1"))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code")
                    .isEqualTo(ExtMemberResultCode.PHONE_INVALID.getCode());

            // 4. 留空 phone 自动采信会话租户 9（忽略伪造头 999）与本人已绑手机发码
            req.setPhone(null);
            MemberSmsSendVO vo = service.sendCode(req, null, "999", "127.0.0.1");
            assertThat(vo.cooldownSeconds()).isEqualTo(60);
            assertThat(sentPhone.get()).isEqualTo("13800138050");
            assertThat(store.verifyAndConsume(9L, MemberSmsScene.DELETE_ACCOUNT, "13800138050", sentCode.get()))
                    .isEqualTo(MemberSmsVerifyStatus.CONSUMED);
        }
    }

    private static void runGuard(
            SolidExtMemberProperties props,
            MockEnvironment env,
            StaticListableBeanFactory bf,
            MemberSmsOtpStore store
    ) {
        @SuppressWarnings("unchecked")
        ObjectProvider<MemberSmsOtpStore> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(store);
        new ExtMemberAuthProdFailFastGuard(props, env, bf, provider).afterSingletonsInstantiated();
    }

    private static SolidExtMemberProperties baseProdProps() {
        SolidExtMemberProperties props = new SolidExtMemberProperties();
        props.setEnabled(true);
        return props;
    }

    private static StaticListableBeanFactory validRedisFactory() {
        StaticListableBeanFactory bf = new StaticListableBeanFactory();
        bf.addBean("stringRedisTemplate", mock(StringRedisTemplate.class));
        return bf;
    }

    private static StaticListableBeanFactory validSmsFactory(SmsProperties smsProperties) {
        StaticListableBeanFactory bf = validRedisFactory();
        bf.addBean("smsTemplate", mock(SmsTemplate.class));
        bf.addBean("smsProperties", smsProperties);
        return bf;
    }

    private static SmsProperties validSmsProperties() {
        SmsProperties props = new SmsProperties();
        props.setDefaultChannel("aliyun");
        props.setAllowMockInProd(false);
        SmsSandboxProperties sandbox = new SmsSandboxProperties();
        sandbox.setEnabled(false);
        sandbox.setLogOnly(false);
        props.setSandbox(sandbox);
        return props;
    }

    private static MemberSmsOtpStore redisOtpStore() {
        return new RedisMemberSmsOtpStore(mock(StringRedisTemplate.class));
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<MemberSmsOtpStore> emptyProvider() {
        return mock(ObjectProvider.class);
    }
}
