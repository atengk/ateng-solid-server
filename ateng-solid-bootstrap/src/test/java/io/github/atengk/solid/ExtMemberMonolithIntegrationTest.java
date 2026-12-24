package io.github.atengk.solid;

import cn.dev33.satoken.stp.StpLogic;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.boot.satoken.interceptor.AtengSaTokenInterceptor;
import io.github.atengk.boot.satoken.spi.TenantHeaderSwitchValidator;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.boot.sms.model.SmsRequest;
import io.github.atengk.boot.sms.model.SmsResult;
import io.github.atengk.boot.sms.template.SmsTemplate;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.member.api.properties.SolidExtMemberProperties;
import io.github.atengk.solid.ext.member.api.store.MemberSmsOtpStore;
import io.github.atengk.solid.ext.member.storage.entity.ExtMemberClient;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberClientMapper;
import io.github.atengk.solid.system.entity.SysLoginLog;
import io.github.atengk.solid.system.entity.SysTenant;
import io.github.atengk.solid.system.mapper.SysLoginLogMapper;
import io.github.atengk.solid.system.mapper.SysRoleMapper;
import io.github.atengk.solid.system.mapper.SysRoleMenuMapper;
import io.github.atengk.solid.system.mapper.SysTenantMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMenuMapper;
import io.github.atengk.solid.system.mapper.SysUserMapper;
import io.github.atengk.solid.system.mapper.SysUserRoleMapper;
import io.github.atengk.solid.system.support.TenantStatusCache;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.MDC;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * C 端会员底座（{@code ext-member}）单体全链路集成测试：
 * 覆盖关闭态零挂载回归、{@code B91} 匿名租户头路径、4 种登录态（含本地 Mock 微信接口）、
 * {@code dynamic-active-timeout} 与管理端独立隔离、多设备并行与单设备注销、零后台审计污染、
 * {@code /app/member/**} 个人中心与共享 OTP 核销以及租户停用实时熔断。
 *
 * @author Ateng
 * @since 2026-12-24
 */
class ExtMemberMonolithIntegrationTest {

    private static final byte[] VALID_PNG_BYTES = new byte[]{
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52
    };

    private HttpServer mockWechatServer;

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
        if (mockWechatServer != null) {
            mockWechatServer.stop(0);
            mockWechatServer = null;
        }
    }

    @Test
    @DisplayName("默认关闭态下不应挂载 /app/auth/**、/app/member/** 或注册 member 扩展描述符")
    void shouldExposeNothingWhenDisabled() throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_mem_off_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(SolidApplication.class)
                .profiles("test")
                .run(
                        "--spring.profiles.active=test",
                        "--server.port=0",
                        "--spring.flyway.enabled=true",
                        "--spring.datasource.url=" + dbUrl,
                        "--ateng.solid.init.enabled=true",
                        "--ateng.solid.init.super-admin-password=Ateng@Test2026",
                        "--ateng.solid.auth.captcha-enabled=false"
                )) {
            assertThat(ctx.getBeansOfType(MemberSmsOtpStore.class)).isEmpty();
            assertThat(ctx.getBeansOfType(SolidExtensionDescriptor.class).values())
                    .extracting(SolidExtensionDescriptor::getExtensionId)
                    .doesNotContain("member");

            MockMvc mockMvc = Spec4TestFixtures.buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String adminToken = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);

            mockMvc.perform(get("/app/auth/boot-config").header("satoken-admin", adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(401));
            mockMvc.perform(get("/admin/ext/member/users/page").header("satoken-admin", adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(404));
        }
    }

    @Test
    @DisplayName("开启态单体全链路：B91 白名单、多登录态、长会话隔离、多端登出、零审计污染、个人中心与租户停用熔断")
    void shouldPassFullMonolithEndToEndLifecycle(@TempDir Path tempDir) throws Exception {
        AtomicReference<String> wxPhoneOut = new AtomicReference<>("13800138201");
        mockWechatServer = startMockWechatServer("wx-solid-t1", wxPhoneOut);
        int wechatPort = mockWechatServer.getAddress().getPort();

        String dbUrl = "jdbc:h2:mem:ext_mem_on_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(SolidApplication.class, CapturingSmsConfig.class)
                .profiles("test")
                .run(
                        "--spring.profiles.active=test",
                        "--server.port=0",
                        "--spring.flyway.enabled=true",
                        "--spring.datasource.url=" + dbUrl,
                        "--ateng.solid.init.enabled=true",
                        "--ateng.solid.init.super-admin-password=Ateng@Test2026",
                        "--ateng.solid.auth.captcha-enabled=false",
                        "--ateng.solid.tenant.enabled=true",
                        "--ateng.boot.mybatis-plus.tenant.enabled=true",
                        "--ateng.boot.storage.enabled=true",
                        "--ateng.boot.storage.type=local",
                        "--ateng.boot.storage.local.base-path=" + tempDir.toString().replace("\\", "/"),
                        "--ateng.boot.storage.local.secret-key=solid-member-test-storage-secret-key",
                        "--ateng.solid.ext.member.enabled=true",
                        "--ateng.solid.ext.member.mock-login-enabled=true",
                        "--ateng.solid.ext.member.allow-public-tenant-list=false",
                        "--ateng.solid.ext.member.sms.enabled=true",
                        "--ateng.solid.ext.member.sms.channel=mock",
                        "--ateng.solid.ext.member.sms.template-id=SMS_TEST_01",
                        "--ateng.boot.wechat.mp.api-base-url=http://127.0.0.1:" + wechatPort,
                        "--ateng.boot.wechat.mp.allow-insecure-base-url-in-prod=false"
                )) {
            assertThat(ctx.getBeansOfType(MemberSmsOtpStore.class)).hasSize(1);
            assertThat(ctx.getBeansOfType(SolidExtensionDescriptor.class).values())
                    .extracting(SolidExtensionDescriptor::getExtensionId)
                    .contains("member");

            MockMvc mockMvc = Spec4TestFixtures.buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            CapturingSmsConfig.SmsCapture capture = ctx.getBean(CapturingSmsConfig.SmsCapture.class);

            // 初始化已获授 member 菜单（66000）的租户 2001
            Spec4TestFixtures.seedTenantWithUser(
                    new Spec4TestFixtures.TenantMappers(
                            ctx.getBean(SysTenantPackageMapper.class),
                            ctx.getBean(SysTenantPackageMenuMapper.class),
                            ctx.getBean(SysTenantMapper.class),
                            ctx.getBean(SysRoleMapper.class),
                            ctx.getBean(SysRoleMenuMapper.class),
                            ctx.getBean(SysUserMapper.class),
                            ctx.getBean(SysUserRoleMapper.class)
                    ),
                    new Spec4TestFixtures.TenantSeed(
                            20010L, "会员测试套餐",
                            2001L, "M2001", "星辰旗舰店",
                            20011L, "店长", "shop_admin",
                            20012L, "shop_owner", "店长张三", "Ateng@Test2026",
                            List.of(66000L, 66100L, 66200L)
                    )
            );

            // 登记租户 2001 专属小程序客户端
            ExtMemberClientMapper clientMapper = ctx.getBean(ExtMemberClientMapper.class);
            TenantContextHolder.runWithTenant(2001L, () -> {
                ExtMemberClient client = new ExtMemberClient();
                client.setId(5001L);
                client.setTenantId(2001L);
                client.setChannelType("WECHAT_MP");
                client.setClientName("星辰小程序");
                client.setAppId("wx-solid-t1");
                client.setPublicConfigJson("{}");
                client.setSecretConfigJson("{\"appSecret\":\"secret-test-0001\"}");
                client.setSecretMasked("secr****0001");
                client.setPlatformShared(0);
                client.setIsDefault(1);
                client.setStatus(CommonStatusEnum.NORMAL.getCode());
                clientMapper.insert(client);
            });

            // 1. B91 路径级匿名租户头校验：/app/auth/boot-config 接受匿名 X-Tenant-Id，/app/auth/tenants 默认 127022
            mockMvc.perform(get("/app/auth/boot-config")
                            .header(SolidConstants.TENANT_HEADER_NAME, "2001")
                            .header(SolidConstants.MP_APP_ID_HEADER_NAME, "wx-solid-t1"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.effectiveTenantId").value(2001))
                    .andExpect(jsonPath("$.data.clientMode").value("STANDALONE"))
                    .andExpect(jsonPath("$.data.wechatMpEnabled").value(true));

            mockMvc.perform(get("/app/auth/tenants"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(127022));

            SolidExtMemberProperties memberProps = ctx.getBean(SolidExtMemberProperties.class);
            memberProps.setAllowPublicTenantList(true);
            try {
                mockMvc.perform(get("/app/auth/tenants").param("keyword", "星辰"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(200))
                        .andExpect(jsonPath("$.data.length()").value(1))
                        .andExpect(jsonPath("$.data[0].tenantId").value(2001));
            } finally {
                memberProps.setAllowPublicTenantList(false);
            }

            // B91：路径级匿名租户头白名单校验，不可用租户在 /app/** 返 101005，/admin/** 忽略匿名租户头且直接调用校验器抛 100002
            AtengSaTokenInterceptor saInterceptor = ctx.getBean(AtengSaTokenInterceptor.class);
            assertThat(saInterceptor.isAllowAnonymousHeaderPath("/app/auth/boot-config")).isTrue();
            assertThat(saInterceptor.isAllowAnonymousHeaderPath("/admin/auth/login-config")).isFalse();
            mockMvc.perform(get("/app/auth/boot-config")
                            .header(SolidConstants.TENANT_HEADER_NAME, "9999"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(101005));
            mockMvc.perform(get("/admin/auth/login-config")
                            .header(SolidConstants.TENANT_HEADER_NAME, "2001"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            TenantHeaderSwitchValidator switchValidator = ctx.getBean(TenantHeaderSwitchValidator.class);
            assertThatThrownBy(() -> switchValidator.validate("2001", null, SolidConstants.ADMIN_LOGIN_TYPE, true))
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getCode())
                    .isEqualTo(100002);

            // 登录管理端令牌作为对比基线，记录 C 端登录前的 sys_login_log 条数
            String adminToken = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);
            SysLoginLogMapper loginLogMapper = ctx.getBean(SysLoginLogMapper.class);
            long loginLogCountBefore = TenantContextHolder.runWithoutTenant(() -> loginLogMapper.selectCount(Wrappers.<SysLoginLog>emptyWrapper()));

            // 2. 空体 Mock 登录 + 自定义短信登录（同一手机号，形成双设备并行会话）
            MvcResult mockRes = mockMvc.perform(post("/app/auth/mock/login")
                            .header(SolidConstants.TENANT_HEADER_NAME, "2001"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.tokenName").value("satoken-app"))
                    .andReturn();
            JsonNode mockData = mapper.readTree(mockRes.getResponse().getContentAsString()).path("data");
            String mockToken = mockData.path("tokenValue").asText();

            mockMvc.perform(post("/app/auth/sms/send")
                            .header(SolidConstants.TENANT_HEADER_NAME, "2001")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"phone\":\"13800000001\",\"scene\":\"LOGIN\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            String loginSmsCode = capture.lastCode.get();
            assertThat(loginSmsCode).isNotBlank();

            MvcResult smsRes = mockMvc.perform(post("/app/auth/sms/login")
                            .header(SolidConstants.TENANT_HEADER_NAME, "2001")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"phone\":\"13800000001\",\"code\":\"" + loginSmsCode + "\",\"deviceType\":\"H5\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.isNewMember").value(false))
                    .andReturn();
            String smsToken = mapper.readTree(smsRes.getResponse().getContentAsString()).path("data").path("tokenValue").asText();
            assertThat(smsToken).isNotBlank().isNotEqualTo(mockToken);

            // 3. 微信登录（调用本地 HttpServer Mock）
            MvcResult wxRes = mockMvc.perform(post("/app/auth/wx-mp/login")
                            .header(SolidConstants.TENANT_HEADER_NAME, "2001")
                            .header(SolidConstants.MP_APP_ID_HEADER_NAME, "wx-solid-t1")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"jsCode\":\"wx-js-001\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.phoneBound").value(false))
                    .andReturn();
            String wxToken = mapper.readTree(wxRes.getResponse().getContentAsString()).path("data").path("tokenValue").asText();

            // 4. dynamic-active-timeout：satoken-app 为 7d / -1，satoken-admin 为 24h / 30m
            StpLogic stpApp = LoginHelper.getStpLogic(SolidConstants.APP_LOGIN_TYPE);
            StpLogic stpAdmin = LoginHelper.getStpLogic(SolidConstants.ADMIN_LOGIN_TYPE);
            assertThat(stpApp.getTokenTimeout(wxToken)).isGreaterThan(86400L * 6);
            assertThat(stpApp.getTokenActiveTimeoutByToken(wxToken)).isEqualTo(-1L);
            assertThat(stpAdmin.getTokenTimeout(adminToken)).isLessThanOrEqualTo(86400L);
            assertThat(stpAdmin.getTokenActiveTimeoutByToken(adminToken)).isBetween(1L, 1800L);

            // 5. 多端并发与单设备登出：注销 mockToken 不影响 smsToken
            mockMvc.perform(post("/app/auth/logout").header("satoken-app", mockToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            mockMvc.perform(get("/app/member/profile").header("satoken-app", mockToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(401));
            mockMvc.perform(get("/app/member/profile").header("satoken-app", smsToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.phoneMasked").value("138****0001"))
                    .andExpect(jsonPath("$.data.phone").doesNotExist());

            // 6. 零后台审计污染：sys_login_log 新增 C 端记录数必须为 0
            long loginLogCountAfter = TenantContextHolder.runWithoutTenant(() -> loginLogMapper.selectCount(Wrappers.<SysLoginLog>emptyWrapper()));
            assertThat(loginLogCountAfter).isEqualTo(loginLogCountBefore);

            // 7. 个人中心修改资料、头像上传、短信绑号（共享 OTP Bean）及冲突拒绝 127003
            mockMvc.perform(put("/app/member/profile")
                            .header("satoken-app", wxToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"nickname\":\"微信新昵称\",\"gender\":1}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.nickname").value("微信新昵称"));

            MockMultipartFile avatarFile = new MockMultipartFile("file", "me.png", "image/png", VALID_PNG_BYTES);
            mockMvc.perform(multipart("/app/member/avatar").file(avatarFile).header("satoken-app", wxToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.avatarKey").isNotEmpty());

            // 微信会员尝试短信绑定已被 mock 会员占用的手机号 -> 127003 拒绝不合并
            mockMvc.perform(post("/app/auth/sms/send")
                            .header("satoken-app", wxToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"phone\":\"13800000001\",\"scene\":\"BIND_PHONE\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            String conflictCode = capture.lastCode.get();
            mockMvc.perform(post("/app/member/bind-phone")
                            .header("satoken-app", wxToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"phone\":\"13800000001\",\"code\":\"" + conflictCode + "\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(127003));

            // 微信会员绑定未占用手机号成功
            wxPhoneOut.set("13800138201");
            mockMvc.perform(post("/app/member/bind-wx-phone")
                            .header("satoken-app", wxToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"phoneCode\":\"pc-001\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.phoneMasked").value("138****8201"))
                    .andExpect(jsonPath("$.data.phoneBound").value(true));

            // 8. 租户停用实时熔断：停用 2001 后访问 /app/member/profile 返回 101005 且注销会话
            SysTenantMapper tenantMapper = ctx.getBean(SysTenantMapper.class);
            tenantMapper.update(
                    new SysTenant(),
                    Wrappers.<SysTenant>lambdaUpdate()
                            .eq(SysTenant::getId, 2001L)
                            .set(SysTenant::getStatus, CommonStatusEnum.DISABLED.getCode())
            );
            ctx.getBean(TenantStatusCache.class).evict(2001L);
            mockMvc.perform(get("/app/member/profile").header("satoken-app", wxToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(101005));
            mockMvc.perform(get("/app/member/profile").header("satoken-app", wxToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(401));
        }
    }

    private static HttpServer startMockWechatServer(String watermarkAppId, AtomicReference<String> phoneRef) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/cgi-bin/stable_token", exchange ->
                writeJson(exchange, "{\"access_token\":\"tok-mono\",\"expires_in\":7200}"));
        server.createContext("/sns/jscode2session", exchange ->
                writeJson(exchange, "{\"openid\":\"o-mono-1\",\"unionid\":\"u-mono-1\",\"session_key\":\"sk-ephemeral\"}"));
        server.createContext("/wxa/business/getuserphonenumber", exchange ->
                writeJson(exchange, "{\"errcode\":0,\"errmsg\":\"ok\",\"phone_info\":{\"phoneNumber\":\"" + phoneRef.get()
                        + "\",\"purePhoneNumber\":\"" + phoneRef.get()
                        + "\",\"countryCode\":\"86\",\"watermark\":{\"timestamp\":1700000000,\"appid\":\""
                        + watermarkAppId + "\"}}}"));
        server.start();
        return server;
    }

    private static void writeJson(com.sun.net.httpserver.HttpExchange exchange, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json;charset=UTF-8");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    @TestConfiguration
    static class CapturingSmsConfig {

        static final class SmsCapture {
            final AtomicReference<String> lastCode = new AtomicReference<>();
        }

        @Bean
        SmsCapture smsCapture() {
            return new SmsCapture();
        }

        @Bean
        @Primary
        SmsTemplate capturingSmsTemplate(SmsCapture capture) {
            SmsTemplate mockTemplate = mock(SmsTemplate.class);
            when(mockTemplate.send(any(SmsRequest.class))).thenAnswer(inv -> {
                SmsRequest req = inv.getArgument(0);
                if (req.getParams() != null && !req.getParams().isEmpty()) {
                    Object codeVal = req.getParams().asMap().get("code");
                    if (codeVal != null) {
                        capture.lastCode.set(String.valueOf(codeVal));
                    }
                }
                return SmsResult.mock("mock", "msg-1", "ok");
            });
            return mockTemplate;
        }
    }
}
