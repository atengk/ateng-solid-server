package io.github.atengk.solid;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.core.util.PasswordUtil;
import io.github.atengk.boot.mail.model.MailSendResult;
import io.github.atengk.boot.mail.template.MailTemplate;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.boot.satoken.defense.LoginFailureLockService;
import io.github.atengk.boot.sms.model.SmsRequest;
import io.github.atengk.boot.sms.model.SmsResult;
import io.github.atengk.boot.sms.model.SmsSupplier;
import io.github.atengk.boot.sms.properties.SmsProperties;
import io.github.atengk.boot.sms.template.SmsTemplate;
import io.github.atengk.boot.web.captcha.properties.CaptchaProperties;
import io.github.atengk.boot.web.captcha.store.CaptchaStore;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.auth.otp.service.ExtAuthOtpService;
import io.github.atengk.solid.ext.auth.otp.store.OtpCodeStore;
import io.github.atengk.solid.system.entity.SysDept;
import io.github.atengk.solid.system.entity.SysLoginLog;
import io.github.atengk.solid.system.entity.SysRole;
import io.github.atengk.solid.system.entity.SysRoleMenu;
import io.github.atengk.solid.system.entity.SysUser;
import io.github.atengk.solid.system.entity.SysUserRole;
import io.github.atengk.solid.system.mapper.SysDeptMapper;
import io.github.atengk.solid.system.mapper.SysLoginLogMapper;
import io.github.atengk.solid.system.mapper.SysRoleMapper;
import io.github.atengk.solid.system.mapper.SysRoleMenuMapper;
import io.github.atengk.solid.system.mapper.SysUserMapper;
import io.github.atengk.solid.system.mapper.SysUserRoleMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.slf4j.MDC;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.autoconfigure.web.servlet.SpringBootMockMvcBuilderCustomizer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 双通道验证码登录扩展（{@code ext-auth-otp}）单体全状态开关隔离、9 步发码防线、
 * 防枚举、冷却与分级配额、发信回滚、通道防爆破隔离、审计核验及 {@code prod} 熔断集成测试。
 *
 * @author Ateng
 * @since 2026-12-07
 */
class ExtAuthOtpLifecycleAndApiIntegrationTest {

    private static final Pattern EMAIL_OTP_CODE_PATTERN = Pattern.compile(">(\\d{4,8})<");

    @AfterEach
    void clearContexts() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
    }

    @Test
    @DisplayName("默认关闭态与仅开总开关而子通道全关时，/login-config 仅返回 password 且零扩展暴露")
    void shouldHideExtensionAndRejectSendWhenDisabledOrNoChannelEnabled() throws Exception {
        String dbOff = "jdbc:h2:mem:ext_otp_off_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(SolidApplication.class)
                .profiles("test")
                .run(
                        "--spring.profiles.active=test",
                        "--server.port=0",
                        "--spring.flyway.enabled=true",
                        "--spring.datasource.url=" + dbOff,
                        "--ateng.solid.init.enabled=true",
                        "--ateng.solid.init.super-admin-password=Ateng@Test2026",
                        "--ateng.solid.auth.captcha-enabled=false"
                )) {
            assertThat(ctx.getBeansOfType(OtpCodeStore.class)).isEmpty();
            assertThat(ctx.getBeansOfType(ExtAuthOtpService.class)).isEmpty();
            assertThat(ctx.getBeansOfType(SolidExtensionDescriptor.class).values())
                    .extracting(SolidExtensionDescriptor::getExtensionId)
                    .doesNotContain("auth-otp");
            assertThat(ctx.getEnvironment().getProperty("ateng.boot.sms.enabled", Boolean.class)).isFalse();

            MockMvc mockMvc = buildMockMvc(ctx);
            mockMvc.perform(get("/admin/auth/login-config"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.enabledGrantTypes.length()").value(1))
                    .andExpect(jsonPath("$.data.enabledGrantTypes[0]").value("password"))
                    .andExpect(jsonPath("$.data.loginExtensions").isEmpty());

            mockMvc.perform(post("/admin/ext/auth-otp/send")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"channel\":\"sms\",\"target\":\"13800138000\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(401));

            ObjectMapper disabledMapper = ctx.getBean(ObjectMapper.class);
            String superAdminToken = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, disabledMapper);
            mockMvc.perform(post("/admin/ext/auth-otp/send")
                            .header("satoken-admin", superAdminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"channel\":\"sms\",\"target\":\"13800138000\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(404));
        }

        String dbNoChannel = "jdbc:h2:mem:ext_otp_no_ch_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(SolidApplication.class)
                .profiles("test")
                .run(
                        "--spring.profiles.active=test",
                        "--server.port=0",
                        "--spring.flyway.enabled=true",
                        "--spring.datasource.url=" + dbNoChannel,
                        "--ateng.solid.init.enabled=true",
                        "--ateng.solid.init.super-admin-password=Ateng@Test2026",
                        "--ateng.solid.ext.auth-otp.enabled=true",
                        "--ateng.solid.ext.auth-otp.sms.enabled=false",
                        "--ateng.solid.ext.auth-otp.email.enabled=false"
                )) {
            assertThat(ctx.getBeansOfType(ExtAuthOtpService.class)).hasSize(1);
            assertThat(ctx.getBeansOfType(SolidExtensionDescriptor.class).values())
                    .extracting(SolidExtensionDescriptor::getExtensionId)
                    .doesNotContain("auth-otp");

            MockMvc mockMvc = buildMockMvc(ctx);
            mockMvc.perform(get("/admin/auth/login-config"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.enabledGrantTypes.length()").value(1))
                    .andExpect(jsonPath("$.data.enabledGrantTypes[0]").value("password"))
                    .andExpect(jsonPath("$.data.loginExtensions").isEmpty());

            mockMvc.perform(post("/admin/ext/auth-otp/send")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"channel\":\"sms\",\"target\":\"13800138000\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(112001));
        }
    }

    @Test
    @DisplayName("双通道开启态应当完整跑通图形码前移、冷却、配额、回滚、防枚举、免二次图形码登录、通道锁隔离与审计")
    void shouldExecuteFullSmsAndEmailOtpLifecycleIsolationAndAudit() throws Exception {
        String dbOn = "jdbc:h2:mem:ext_otp_on_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(
                SolidApplication.class, CapturingChannelStubConfig.class)
                .profiles("test")
                .run(
                        "--spring.profiles.active=test",
                        "--server.port=0",
                        "--spring.flyway.enabled=true",
                        "--spring.datasource.url=" + dbOn,
                        "--ateng.solid.init.enabled=true",
                        "--ateng.solid.init.super-admin-password=Ateng@Test2026",
                        "--ateng.solid.tenant.enabled=false",
                        "--ateng.boot.mybatis-plus.tenant.enabled=false",
                        "--ateng.solid.auth.captcha-enabled=true",
                        "--ateng.boot.satoken.login-defense.max-retry-count=6",
                        "--ateng.boot.satoken.login-defense.ip-max-retry-count=20",
                        "--ateng.solid.ext.auth-otp.enabled=true",
                        "--ateng.solid.ext.auth-otp.hide-account-not-found=true",
                        "--ateng.solid.ext.auth-otp.rate-limit.target-per-hour=2",
                        "--ateng.solid.ext.auth-otp.rate-limit.target-per-day=5",
                        "--ateng.solid.ext.auth-otp.sms.enabled=true",
                        "--ateng.solid.ext.auth-otp.sms.channel=mock",
                        "--ateng.solid.ext.auth-otp.sms.template-id=OTP_LOGIN_TPL",
                        "--ateng.solid.ext.auth-otp.email.enabled=true",
                        "--ateng.solid.ext.auth-otp.email.subject=登录验证码",
                        "--ateng.solid.ext.auth-otp.email.brand-name=Ateng Solid Test"
                )) {
            MockMvc mockMvc = buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            CapturingChannelStubConfig.ChannelProbe probe = ctx.getBean(CapturingChannelStubConfig.ChannelProbe.class);
            MutableTestClock clock = ctx.getBean(MutableTestClock.class);
            CaptchaStore captchaStore = ctx.getBean(CaptchaStore.class);
            CaptchaProperties captchaProperties = ctx.getBean(CaptchaProperties.class);
            LoginFailureLockService lockService = ctx.getBean(LoginFailureLockService.class);
            SysLoginLogMapper loginLogMapper = ctx.getBean(SysLoginLogMapper.class);

            lockService.clearLocalMemory();
            seedOtpUser(ctx, 29001L, "otp_alice", "OTP测试用户", "13800138888", "otp_alice@example.com", CommonStatusEnum.NORMAL);
            seedOtpUser(ctx, 29002L, "otp_disabled", "OTP停用用户", "13800138999", "otp_disabled@example.com", CommonStatusEnum.DISABLED);

            // 1. /login-config 暴露 auth-otp 元数据与 sms/email grantTypes
            mockMvc.perform(get("/admin/auth/login-config"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.enabledGrantTypes").isArray())
                    .andExpect(jsonPath("$.data.loginExtensions[0].id").value("auth-otp"))
                    .andExpect(jsonPath("$.data.loginExtensions[0].metadata.smsEnabled").value(true))
                    .andExpect(jsonPath("$.data.loginExtensions[0].metadata.emailEnabled").value(true))
                    .andExpect(jsonPath("$.data.loginExtensions[0].metadata.resendCooldownSeconds").value(60))
                    .andExpect(jsonPath("$.data.loginExtensions[0].metadata.codeLength").value(6));

            // 2. 图形验证码错误阻断 101001，不消耗通道发信
            mockMvc.perform(post("/admin/ext/auth-otp/send")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "channel", "sms",
                                    "target", "13800138888",
                                    "captchaKey", "missing-key",
                                    "captchaCode", "0000"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(101001));
            assertThat(probe.smsCallCount.get()).isZero();

            // 3. 防枚举开启态下，未绑定号码与停用号码零外发信，且二次请求准确返回 112005 冷却结构化秒数
            String capUnbound = issueCaptcha(captchaStore, captchaProperties, "1234");
            mockMvc.perform(post("/admin/ext/auth-otp/send")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "channel", "sms",
                                    "target", "13999999999",
                                    "captchaKey", capUnbound,
                                    "captchaCode", "1234"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.maskedTarget").value("139****9999"));
            assertThat(probe.smsCallCount.get()).isZero();

            String capUnbound2 = issueCaptcha(captchaStore, captchaProperties, "1234");
            mockMvc.perform(post("/admin/ext/auth-otp/send")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "channel", "sms",
                                    "target", "13999999999",
                                    "captchaKey", capUnbound2,
                                    "captchaCode", "1234"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(112005))
                    .andExpect(jsonPath("$.data.retryAfterSeconds").isNumber());

            // 4. 短信发码失败 -> 自动回滚刚写入的码与冷却，保留已占用的小时配额（target-per-hour=2）
            probe.failSms.set(true);
            String capFailSms = issueCaptcha(captchaStore, captchaProperties, "2345");
            mockMvc.perform(post("/admin/ext/auth-otp/send")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "channel", "sms",
                                    "target", "13800138888",
                                    "captchaKey", capFailSms,
                                    "captchaCode", "2345"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(112007));

            // 失败回滚清除了冷却，无需等待 60s 可立即重发（占用第 2/2 次小时配额）
            probe.failSms.set(false);
            String capSmsOk = issueCaptcha(captchaStore, captchaProperties, "3456");
            mockMvc.perform(post("/admin/ext/auth-otp/send")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "channel", "sms",
                                    "target", "13800138888",
                                    "captchaKey", capSmsOk,
                                    "captchaCode", "3456"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.maskedTarget").value("138****8888"));
            String smsCode = probe.lastSmsCode.get();
            assertThat(smsCode).matches("\\d{6}");

            // 冷却后因累计已消耗 2/2 小时配额，再次发码命中 112006
            clock.advanceSeconds(61);
            String capSmsQuota = issueCaptcha(captchaStore, captchaProperties, "4567");
            mockMvc.perform(post("/admin/ext/auth-otp/send")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "channel", "sms",
                                    "target", "13800138888",
                                    "captchaKey", capSmsQuota,
                                    "captchaCode", "4567"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(112006));

            // 5. 免二次图形验证码完成短信登录 -> 签发令牌、禁止重放（112003）、审计记录真实账号与通道消息
            MvcResult smsLoginRes = mockMvc.perform(post("/admin/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "grantType", "sms",
                                    "extras", Map.of("target", "13800138888", "code", smsCode)
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.tokenValue").isNotEmpty())
                    .andReturn();
            String smsToken = mapper.readTree(smsLoginRes.getResponse().getContentAsString())
                    .path("data").path("tokenValue").asText();
            assertThat(smsToken).isNotBlank();

            mockMvc.perform(post("/admin/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "grantType", "sms",
                                    "extras", Map.of("target", "13800138888", "code", smsCode)
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(112003));

            // 6. 邮箱通道：发码 -> 错 5 次触发 112004 单码冻结 -> 重发覆写新码并第 6 次错触发 101004 通道锁定（且不锁账密登录）
            String capEmail1 = issueCaptcha(captchaStore, captchaProperties, "5678");
            mockMvc.perform(post("/admin/ext/auth-otp/send")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "channel", "email",
                                    "target", "  OTP_Alice@Example.COM ",
                                    "captchaKey", capEmail1,
                                    "captchaCode", "5678"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.maskedTarget").value("o***@example.com"));
            assertThat(probe.lastEmailCode.get()).matches("\\d{6}");

            for (int i = 0; i < 4; i++) {
                mockMvc.perform(post("/admin/auth/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(Map.of(
                                        "grantType", "email",
                                        "extras", Map.of("target", "otp_alice@example.com", "code", "000000")
                                ))))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(112003));
            }
            mockMvc.perform(post("/admin/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "grantType", "email",
                                    "extras", Map.of("target", "otp_alice@example.com", "code", "000000")
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(112004));

            // 冷却后重发第 2 次邮箱码 -> 再错 1 次（累计 6 次）触发 101004 锁定，同步拦截 /send 与 /login
            clock.advanceSeconds(61);
            String capEmail2 = issueCaptcha(captchaStore, captchaProperties, "6789");
            mockMvc.perform(post("/admin/ext/auth-otp/send")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "channel", "email",
                                    "target", "otp_alice@example.com",
                                    "captchaKey", capEmail2,
                                    "captchaCode", "6789"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            mockMvc.perform(post("/admin/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "grantType", "email",
                                    "extras", Map.of("target", "otp_alice@example.com", "code", "999999")
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(101004));

            String capLockedSend = issueCaptcha(captchaStore, captchaProperties, "7890");
            mockMvc.perform(post("/admin/ext/auth-otp/send")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "channel", "email",
                                    "target", "otp_alice@example.com",
                                    "captchaKey", capLockedSend,
                                    "captchaCode", "7890"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(101004));

            // 同一个用户 otp_alice 的账号密码登录未被邮箱通道锁误伤
            String capPassword = issueCaptcha(captchaStore, captchaProperties, "1122");
            mockMvc.perform(post("/admin/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "username", "otp_alice",
                                    "password", "Ateng@Otp123",
                                    "captchaKey", capPassword,
                                    "captchaCode", "1122"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            // 7. 审计记录核验：成功写入 otp_alice + "短信验证码登录成功"，邮箱失败写入脱敏主体
            long deadline = System.currentTimeMillis() + 5000L;
            List<SysLoginLog> logs = List.of();
            while (System.currentTimeMillis() < deadline) {
                logs = loginLogMapper.selectList(Wrappers.lambdaQuery());
                boolean hasSuccess = logs.stream().anyMatch(l ->
                        "otp_alice".equals(l.getUsername()) && "短信验证码登录成功".equals(l.getMsg()));
                boolean hasMaskedFail = logs.stream().anyMatch(l ->
                        "otp:email:o***@example.com".equals(l.getUsername()) && Integer.valueOf(1).equals(l.getStatus()));
                if (hasSuccess && hasMaskedFail) {
                    break;
                }
                Thread.sleep(50);
            }
            assertThat(logs).anyMatch(l ->
                    "otp_alice".equals(l.getUsername()) && "短信验证码登录成功".equals(l.getMsg()));
            assertThat(logs).anyMatch(l ->
                    "otp:email:o***@example.com".equals(l.getUsername()) && Integer.valueOf(1).equals(l.getStatus()));
        }
    }

    @Test
    @DisplayName("关闭防枚举（hide=false）与发码后停用账号应当准确返回 112008 与 101003")
    void shouldDistinguish112008WhenAntiEnumDisabledAnd101003WhenDisabledAfterIssue() throws Exception {
        String dbStrict = "jdbc:h2:mem:ext_otp_strict_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(
                SolidApplication.class, CapturingChannelStubConfig.class)
                .profiles("test")
                .run(
                        "--spring.profiles.active=test",
                        "--server.port=0",
                        "--spring.flyway.enabled=true",
                        "--spring.datasource.url=" + dbStrict,
                        "--ateng.solid.init.enabled=true",
                        "--ateng.solid.init.super-admin-password=Ateng@Test2026",
                        "--ateng.solid.auth.captcha-enabled=false",
                        "--ateng.solid.ext.auth-otp.enabled=true",
                        "--ateng.solid.ext.auth-otp.hide-account-not-found=false",
                        "--ateng.solid.ext.auth-otp.sms.enabled=true",
                        "--ateng.solid.ext.auth-otp.sms.channel=mock",
                        "--ateng.solid.ext.auth-otp.sms.template-id=OTP_LOGIN_TPL"
                )) {
            MockMvc mockMvc = buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            CapturingChannelStubConfig.ChannelProbe probe = ctx.getBean(CapturingChannelStubConfig.ChannelProbe.class);
            SysUserMapper sysUserMapper = ctx.getBean(SysUserMapper.class);

            seedOtpUser(ctx, 29011L, "otp_bob", "OTP测试B", "13800138777", "otp_bob@example.com", CommonStatusEnum.NORMAL);
            seedOtpUser(ctx, 29012L, "otp_off", "OTP停用B", "13800138666", "otp_off@example.com", CommonStatusEnum.DISABLED);

            mockMvc.perform(post("/admin/ext/auth-otp/send")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"channel\":\"sms\",\"target\":\"13988887777\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(112008));

            mockMvc.perform(post("/admin/ext/auth-otp/send")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"channel\":\"sms\",\"target\":\"13800138666\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(101003));

            mockMvc.perform(post("/admin/ext/auth-otp/send")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"channel\":\"sms\",\"target\":\"13800138777\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            String issuedCode = probe.lastSmsCode.get();

            // 发码成功后停用该账号 -> 登录先原子删码消费再抛 101003，后续重放提示 112003
            SysUser update = new SysUser();
            update.setId(29011L);
            update.setStatus(CommonStatusEnum.DISABLED.getCode());
            sysUserMapper.updateById(update);

            mockMvc.perform(post("/admin/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "grantType", "sms",
                                    "extras", Map.of("target", "13800138777", "code", issuedCode)
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(101003));

            mockMvc.perform(post("/admin/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "grantType", "sms",
                                    "extras", Map.of("target", "13800138777", "code", issuedCode)
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(112003));
        }
    }

    @Test
    @DisplayName("prod Profile 启用 ext-auth-otp 但缺失 StringRedisTemplate 应当在启动期 Fail-Fast 阻断")
    void shouldFailFastOnProdStartupWhenStringRedisTemplateMissing() {
        String dbProdGuard = "jdbc:h2:mem:ext_otp_prod_guard_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        List<cn.dev33.satoken.listener.SaTokenListener> previousListeners =
                new java.util.ArrayList<>(cn.dev33.satoken.listener.SaTokenEventCenter.getListenerList());
        try {
            assertThatThrownBy(() -> new SpringApplicationBuilder(SolidApplication.class)
                    .profiles("prod")
                    .run(
                            "--spring.profiles.active=prod",
                            "--server.port=0",
                            "--management.server.port=0",
                            "--ateng.solid.ext.openapi.enabled=false",
                            "--spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration,org.springframework.boot.autoconfigure.data.redis.RedisRepositoriesAutoConfiguration,org.springframework.boot.autoconfigure.data.redis.RedisReactiveAutoConfiguration",
                            "--spring.datasource.driver-class-name=org.h2.Driver",
                            "--spring.datasource.url=" + dbProdGuard,
                            "--spring.datasource.username=sa",
                            "--spring.datasource.password=",
                            "--spring.flyway.enabled=true",
                            "--ateng.boot.flyway.vendor.resolve-h2-compatibility-mode=true",
                            "--ateng.boot.redis.enabled=false",
                            "--ateng.boot.storage.enabled=false",
                            "--ateng.boot.mybatis-plus.crypto.secret-key=ateng-solid-test-deterministic-key-32b",
                            "--ateng.solid.auth.session-handle-secret=ateng-solid-test-session-handle-secret-key",
                            "--ateng.solid.init.enabled=false",
                            "--ateng.solid.ext.auth-otp.enabled=true",
                            "--SOLID_REDIS_HOST=127.0.0.1",
                            "--SOLID_REDIS_PASSWORD=none",
                            "--SOLID_S3_ENDPOINT=http://127.0.0.1:9000",
                            "--SOLID_S3_BUCKET=test-bucket",
                            "--SOLID_S3_ACCESS_KEY=test-ak",
                            "--SOLID_S3_SECRET_KEY=test-sk"
                    ))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("StringRedisTemplate");
        } finally {
            // 恢复静态事件中心监听器列表，防止未完成刷新的失败上下文残留污染同 JVM 后续测试
            cn.dev33.satoken.listener.SaTokenEventCenter.setListenerList(previousListeners);
        }
    }

    private static void seedOtpUser(
            ConfigurableApplicationContext ctx,
            long userId,
            String username,
            String nickname,
            String phone,
            String email,
            CommonStatusEnum status
    ) {
        SysDeptMapper deptMapper = ctx.getBean(SysDeptMapper.class);
        SysRoleMapper roleMapper = ctx.getBean(SysRoleMapper.class);
        SysRoleMenuMapper roleMenuMapper = ctx.getBean(SysRoleMenuMapper.class);
        SysUserMapper userMapper = ctx.getBean(SysUserMapper.class);
        SysUserRoleMapper userRoleMapper = ctx.getBean(SysUserRoleMapper.class);

        long roleId = 29500L;
        if (roleMapper.selectById(roleId) == null) {
            SysRole role = new SysRole();
            role.setId(roleId);
            role.setTenantId(SolidConstants.PLATFORM_TENANT_ID);
            role.setRoleName("OTP测试角色");
            role.setRoleKey("otp_tester");
            role.setDataScope(1);
            role.setMenuCheckStrictly(1);
            role.setDeptCheckStrictly(0);
            role.setSort(10);
            role.setStatus(CommonStatusEnum.NORMAL.getCode());
            roleMapper.insert(role);

            SysRoleMenu rm = new SysRoleMenu();
            rm.setTenantId(SolidConstants.PLATFORM_TENANT_ID);
            rm.setRoleId(roleId);
            rm.setMenuId(1000L);
            roleMenuMapper.insert(rm);
        }

        SysDept rootDept = deptMapper.selectById(SolidConstants.DEFAULT_ROOT_DEPT_ID);
        SysUser user = new SysUser();
        user.setId(userId);
        user.setTenantId(SolidConstants.PLATFORM_TENANT_ID);
        user.setDeptId(rootDept != null ? rootDept.getId() : null);
        user.setUsername(username);
        user.setNickname(nickname);
        user.setPassword(PasswordUtil.hash("Ateng@Otp123"));
        user.setPhone(phone);
        user.setEmail(email);
        user.setGender("1");
        user.setStatus(status.getCode());
        userMapper.insert(user);

        SysUserRole ur = new SysUserRole();
        ur.setTenantId(SolidConstants.PLATFORM_TENANT_ID);
        ur.setUserId(userId);
        ur.setRoleId(roleId);
        userRoleMapper.insert(ur);
    }

    private static String issueCaptcha(CaptchaStore captchaStore, CaptchaProperties props, String code) {
        String key = "otp-cap-" + UUID.randomUUID();
        String prefix = props.getKeyPrefix() != null ? props.getKeyPrefix() : "captcha:";
        captchaStore.save(prefix + key, code, Duration.ofMinutes(2));
        return key;
    }

    private static MockMvc buildMockMvc(ConfigurableApplicationContext ctx) {
        WebApplicationContext wac = (WebApplicationContext) ctx;
        DefaultMockMvcBuilder builder = MockMvcBuilders.webAppContextSetup(wac);
        new SpringBootMockMvcBuilderCustomizer(wac).customize(builder);
        return builder.build();
    }

    /**
     * 可控步进测试时钟，用于免真实等待验证冷却、重发覆写与配额窗口。
     */
    static final class MutableTestClock extends Clock {

        private final AtomicLong millis = new AtomicLong(1_700_000_000_000L);

        void advanceSeconds(long seconds) {
            millis.addAndGet(seconds * 1000L);
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(millis.get());
        }
    }

    /**
     * 拦截短信与邮件外发底座的集成测试桩配置，捕获动态随机验证码并支持故障注入。
     */
    @TestConfiguration(proxyBeanMethods = false)
    static class CapturingChannelStubConfig {

        @Bean
        MutableTestClock mutableTestClock() {
            return new MutableTestClock();
        }

        @Bean
        ChannelProbe channelProbe() {
            return new ChannelProbe();
        }

        @Bean
        @Primary
        SmsTemplate capturingSmsTemplate(ChannelProbe probe) {
            SmsTemplate smsTemplate = Mockito.mock(SmsTemplate.class);
            SmsProperties smsProps = new SmsProperties();
            smsProps.setDefaultChannel("mock");
            when(smsTemplate.getProperties()).thenReturn(smsProps);
            when(smsTemplate.send(any(SmsRequest.class))).thenAnswer(invocation -> {
                probe.smsCallCount.incrementAndGet();
                SmsRequest req = invocation.getArgument(0);
                if (probe.failSms.get()) {
                    throw new RuntimeException("Simulated SMS outage");
                }
                Object codeObj = req.getParams().getMapParams().get("code");
                probe.lastSmsCode.set(codeObj != null ? codeObj.toString() : null);
                return SmsResult.mock("mock", "biz-" + probe.smsCallCount.get(), "req-" + probe.smsCallCount.get());
            });
            return smsTemplate;
        }

        @Bean
        @Primary
        MailTemplate capturingMailTemplate(ChannelProbe probe) {
            MailTemplate mailTemplate = Mockito.mock(MailTemplate.class);
            when(mailTemplate.sendHtml(anyString(), anyString(), anyString())).thenAnswer(invocation -> {
                probe.mailCallCount.incrementAndGet();
                if (probe.failMail.get()) {
                    throw new RuntimeException("Simulated SMTP outage");
                }
                String html = invocation.getArgument(2);
                probe.lastEmailCode.set(extractOtpCode(html));
                return MailSendResult.builder().success(true).build();
            });
            when(mailTemplate.sendHtml(anyString(), anyString(), anyString(), anyString())).thenAnswer(invocation -> {
                probe.mailCallCount.incrementAndGet();
                if (probe.failMail.get()) {
                    throw new RuntimeException("Simulated SMTP outage");
                }
                String html = invocation.getArgument(3);
                probe.lastEmailCode.set(extractOtpCode(html));
                return MailSendResult.builder().success(true).build();
            });
            return mailTemplate;
        }

        private static String extractOtpCode(String html) {
            Matcher matcher = EMAIL_OTP_CODE_PATTERN.matcher(html != null ? html : "");
            return matcher.find() ? matcher.group(1) : null;
        }

        static final class ChannelProbe {
            final AtomicInteger smsCallCount = new AtomicInteger();
            final AtomicInteger mailCallCount = new AtomicInteger();
            final AtomicBoolean failSms = new AtomicBoolean(false);
            final AtomicBoolean failMail = new AtomicBoolean(false);
            final AtomicReference<String> lastSmsCode = new AtomicReference<>();
            final AtomicReference<String> lastEmailCode = new AtomicReference<>();
        }
    }
}
