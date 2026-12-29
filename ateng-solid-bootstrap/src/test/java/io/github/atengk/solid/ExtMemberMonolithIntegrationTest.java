package io.github.atengk.solid;

import cn.dev33.satoken.session.SaTerminalInfo;
import cn.dev33.satoken.stp.StpLogic;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.util.DigestUtil;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.boot.satoken.interceptor.AtengSaTokenInterceptor;
import io.github.atengk.boot.satoken.spi.TenantHeaderSwitchValidator;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.boot.sms.model.SmsRequest;
import io.github.atengk.boot.sms.model.SmsResult;
import io.github.atengk.boot.sms.template.SmsTemplate;
import io.github.atengk.boot.social.template.SocialAuthTemplate;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.mall.entity.ExtMallAfterSale;
import io.github.atengk.solid.ext.mall.entity.ExtMallOrder;
import io.github.atengk.solid.ext.mall.mapper.ExtMallAfterSaleMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallOrderMapper;
import io.github.atengk.solid.ext.member.api.properties.SolidExtMemberProperties;
import io.github.atengk.solid.ext.member.api.store.MemberSmsOtpStore;
import io.github.atengk.solid.ext.member.storage.entity.ExtMemberAppVersion;
import io.github.atengk.solid.ext.member.storage.entity.ExtMemberClient;
import io.github.atengk.solid.ext.member.storage.entity.ExtMemberIdentity;
import io.github.atengk.solid.ext.member.storage.entity.ExtMemberUser;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberAppVersionMapper;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberClientMapper;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberIdentityMapper;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberUserMapper;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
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

    @Test
    @DisplayName("微信 App 与 Sign in with Apple 原生登录：能力位探测、unionId 归并、RS256 JWKS 验签、revoke_token 加密与统一设备会话")
    void shouldPassWechatAppAppleNativeLoginAndUnifiedSessionLifecycle() throws Exception {
        KeyPairGenerator rsaGen = KeyPairGenerator.getInstance("RSA");
        rsaGen.initialize(2048);
        KeyPair appleRsaKeyPair = rsaGen.generateKeyPair();

        KeyPairGenerator ecGen = KeyPairGenerator.getInstance("EC");
        ecGen.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair appleP8KeyPair = ecGen.generateKeyPair();
        String applePrivateKeyPem = toPkcs8Pem(appleP8KeyPair.getPrivate());

        AtomicInteger appleTokenSeq = new AtomicInteger(0);
        AtomicReference<String> mockIssuerRef = new AtomicReference<>();
        String appleKid = "apple-test-kid-1";
        String jwksJson = buildRsaJwksJson((RSAPublicKey) appleRsaKeyPair.getPublic(), appleKid);

        mockWechatServer = startMockNativeSocialServer(jwksJson, appleTokenSeq);
        int socialPort = mockWechatServer.getAddress().getPort();
        String baseUrl = "http://127.0.0.1:" + socialPort;
        mockIssuerRef.set(baseUrl);

        String dbUrl = "jdbc:h2:mem:ext_mem_native_" + System.nanoTime()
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
                        "--ateng.solid.auth.captcha-enabled=false",
                        "--ateng.solid.tenant.enabled=true",
                        "--ateng.boot.mybatis-plus.tenant.enabled=true",
                        "--ateng.solid.ext.member.enabled=true",
                        "--ateng.solid.ext.member.mock-login-enabled=true",
                        "--ateng.solid.ext.member.wechat-open-base-url=" + baseUrl,
                        "--ateng.solid.ext.member.apple.issuer-uri=" + baseUrl,
                        "--ateng.solid.ext.member.apple.jwks-uri=" + baseUrl + "/auth/keys",
                        "--ateng.solid.ext.member.apple.token-uri=" + baseUrl + "/auth/token",
                        "--ateng.solid.ext.member.apple.revocation-uri=" + baseUrl + "/auth/revoke",
                        "--ateng.solid.ext.member.apple.allow-insecure-http=true"
                )) {
            assertThat(ctx.getBean(SocialAuthTemplate.class)).isNotNull();
            MockMvc mockMvc = Spec4TestFixtures.buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);

            Spec4TestFixtures.TenantMappers tenantMappers = new Spec4TestFixtures.TenantMappers(
                    ctx.getBean(SysTenantPackageMapper.class),
                    ctx.getBean(SysTenantPackageMenuMapper.class),
                    ctx.getBean(SysTenantMapper.class),
                    ctx.getBean(SysRoleMapper.class),
                    ctx.getBean(SysRoleMenuMapper.class),
                    ctx.getBean(SysUserMapper.class),
                    ctx.getBean(SysUserRoleMapper.class)
            );
            Spec4TestFixtures.seedTenantWithUser(
                    tenantMappers,
                    new Spec4TestFixtures.TenantSeed(
                            20010L, "原生测试套餐A",
                            2001L, "M2001", "独立品牌店",
                            20011L, "店长A", "shop_admin_a",
                            20012L, "owner_a", "张三", "Ateng@Test2026",
                            List.of(66000L, 66100L, 66200L)
                    )
            );
            Spec4TestFixtures.seedTenantWithUser(
                    tenantMappers,
                    new Spec4TestFixtures.TenantSeed(
                            20020L, "原生测试套餐B",
                            2002L, "M2002", "聚合门店",
                            20021L, "店长B", "shop_admin_b",
                            20022L, "owner_b", "李四", "Ateng@Test2026",
                            List.of(66000L, 66100L, 66200L)
                    )
            );

            ExtMemberClientMapper clientMapper = ctx.getBean(ExtMemberClientMapper.class);
            ExtMemberUserMapper userMapper = ctx.getBean(ExtMemberUserMapper.class);
            ExtMemberIdentityMapper identityMapper = ctx.getBean(ExtMemberIdentityMapper.class);
            JdbcTemplate jdbcTemplate = ctx.getBean(JdbcTemplate.class);

            String appleSecretJson = mapper.writeValueAsString(Map.of("applePrivateKeyPem", applePrivateKeyPem));
            insertClient(clientMapper, 6001L, 0L, "MOBILE_APP", "聚合壳", "agg-mobile-app", "{}", "{}", null, 1, 1);
            insertClient(clientMapper, 6002L, 0L, "WECHAT_APP", "共享微信App", "wx-app-shared", "{}",
                    "{\"appSecret\":\"shared-wx-secret\"}", "shar****cret", 1, 1);
            insertClient(clientMapper, 6003L, 2001L, "MOBILE_APP", "独立品牌壳", "brand-mobile-app", "{}", "{}", null, 0, 1);
            insertClient(clientMapper, 6004L, 2001L, "WECHAT_APP", "品牌微信App", "wx-app-t1", "{}",
                    "{\"appSecret\":\"brand-wx-secret\"}", "bran****cret", 0, 1);
            insertClient(clientMapper, 6005L, 2001L, "APPLE", "品牌Apple", "com.solid.brand.app",
                    "{\"appleTeamId\":\"TEAM123456\",\"appleKeyId\":\"KEY1234567\"}",
                    appleSecretJson, "P8****已配置", 0, 1);

            // 预埋同租户既有 WECHAT_MP 会员（用于 unionId 自动归并）
            LocalDateTime now = LocalDateTime.now();
            TenantContextHolder.runWithTenant(2001L, () -> {
                ExtMemberUser existingMpUser = new ExtMemberUser();
                existingMpUser.setId(9101L);
                existingMpUser.setTenantId(2001L);
                existingMpUser.setMemberNo("M9101");
                existingMpUser.setNickname("小程序老会员");
                existingMpUser.setGender(2);
                existingMpUser.setStatus(CommonStatusEnum.NORMAL.getCode());
                existingMpUser.setRegisterChannel("WECHAT_MP");
                existingMpUser.setLastLoginTime(now);
                userMapper.insert(existingMpUser);

                ExtMemberIdentity existingMpId = new ExtMemberIdentity();
                existingMpId.setId(9201L);
                existingMpId.setTenantId(2001L);
                existingMpId.setMemberId(9101L);
                existingMpId.setChannelType("WECHAT_MP");
                existingMpId.setAppId("wx-mp-t1");
                existingMpId.setOpenId("o-mp-9101");
                existingMpId.setUnionId("u-shared-2001");
                existingMpId.setBoundTime(now);
                existingMpId.setLastLoginTime(now);
                identityMapper.insert(existingMpId);
            });

            // 1. 启动引导多端能力位：独立品牌态与平台聚合态
            mockMvc.perform(get("/app/auth/boot-config")
                            .header(SolidConstants.CLIENT_APP_ID_HEADER_NAME, "brand-mobile-app"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.effectiveTenantId").value(2001))
                    .andExpect(jsonPath("$.data.clientMode").value("STANDALONE"))
                    .andExpect(jsonPath("$.data.wechatMpEnabled").value(false))
                    .andExpect(jsonPath("$.data.wechatAppEnabled").value(true))
                    .andExpect(jsonPath("$.data.appleLoginEnabled").value(true));

            mockMvc.perform(get("/app/auth/boot-config")
                            .header(SolidConstants.CLIENT_APP_ID_HEADER_NAME, "agg-mobile-app")
                            .header(SolidConstants.TENANT_HEADER_NAME, "2002"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.effectiveTenantId").value(2002))
                    .andExpect(jsonPath("$.data.clientMode").value("PLATFORM_AGGREGATED"))
                    .andExpect(jsonPath("$.data.wechatMpEnabled").value(false))
                    .andExpect(jsonPath("$.data.wechatAppEnabled").value(true))
                    .andExpect(jsonPath("$.data.appleLoginEnabled").value(false));

            // 2. 微信 App 同租户 unionId 归并既有 WECHAT_MP 会员 + 补写 WECHAT_APP 身份行
            MvcResult mergeRes = mockMvc.perform(post("/app/auth/wx-app/login")
                            .header(SolidConstants.CLIENT_APP_ID_HEADER_NAME, "brand-mobile-app")
                            .header(SolidConstants.APP_PLATFORM_HEADER_NAME, "ANDROID")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"code\":\"code-merge-mp\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.memberId").value(9101))
                    .andExpect(jsonPath("$.data.isNewMember").value(false))
                    .andReturn();
            String mergedToken = mapper.readTree(mergeRes.getResponse().getContentAsString())
                    .path("data").path("tokenValue").asText();
            SaTerminalInfo mergedTerminal = LoginHelper.getTerminalInfoByToken(SolidConstants.APP_LOGIN_TYPE, mergedToken);
            assertThat(mergedTerminal.getDeviceType()).isEqualTo("APP-ANDROID");
            assertThat(((Number) mergedTerminal.getExtra("loginAtEpochSec")).longValue()).isPositive();

            ExtMemberIdentity appendedWxAppId = TenantContextHolder.runWithTenant(2001L, () -> identityMapper.selectOne(
                    Wrappers.<ExtMemberIdentity>lambdaQuery()
                            .eq(ExtMemberIdentity::getTenantId, 2001L)
                            .eq(ExtMemberIdentity::getChannelType, "WECHAT_APP")
                            .eq(ExtMemberIdentity::getOpenId, "o-wxapp-merge")
            ));
            assertThat(appendedWxAppId).isNotNull();
            assertThat(appendedWxAppId.getMemberId()).isEqualTo(9101L);

            // 微信 App 首登新建（超长昵称裁剪至 64 + 合法 https:// 头像落盘）与错误凭证 127033
            MvcResult newWxAppRes = mockMvc.perform(post("/app/auth/wx-app/login")
                            .header(SolidConstants.CLIENT_APP_ID_HEADER_NAME, "brand-mobile-app")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"code\":\"code-new-app\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.isNewMember").value(true))
                    .andReturn();
            JsonNode newWxAppData = mapper.readTree(newWxAppRes.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data");
            assertThat(newWxAppData.path("nickname").asText()).hasSize(64);
            assertThat(newWxAppData.path("avatarUrl").asText()).isEqualTo("https://cdn.example.com/new.png");
            SaTerminalInfo defaultWxTerminal = LoginHelper.getTerminalInfoByToken(
                    SolidConstants.APP_LOGIN_TYPE, newWxAppData.path("tokenValue").asText());
            assertThat(defaultWxTerminal.getDeviceType()).isEqualTo("MOBILE-APP");

            mockMvc.perform(post("/app/auth/wx-app/login")
                            .header(SolidConstants.CLIENT_APP_ID_HEADER_NAME, "brand-mobile-app")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"code\":\"code-bad\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(127033));

            // 3. Apple 原生首登建档、RS256 JWKS + rawNonce 验签、ES256 .p8 换 refresh_token 加密落盘与刷新
            String rawNonce = "solid-apple-raw-nonce-1";
            String appleJwt = signAppleIdToken(
                    appleRsaKeyPair.getPrivate(), appleKid, mockIssuerRef.get(),
                    "com.solid.brand.app", "apple-sub-0001", DigestUtil.sha256Hex(rawNonce)
            );
            MvcResult appleRes1 = mockMvc.perform(post("/app/auth/apple/login")
                            .header(SolidConstants.CLIENT_APP_ID_HEADER_NAME, "brand-mobile-app")
                            .header(SolidConstants.APP_PLATFORM_HEADER_NAME, "IOS")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "identityToken", appleJwt,
                                    "authorizationCode", "apple-auth-code-1",
                                    "rawNonce", rawNonce,
                                    "nickname", "Apple新会员"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.isNewMember").value(true))
                    .andExpect(jsonPath("$.data.nickname").value("Apple新会员"))
                    .andReturn();
            JsonNode appleData1 = mapper.readTree(appleRes1.getResponse().getContentAsString()).path("data");
            long appleMemberId = appleData1.path("memberId").asLong();
            SaTerminalInfo appleTerminal = LoginHelper.getTerminalInfoByToken(
                    SolidConstants.APP_LOGIN_TYPE, appleData1.path("tokenValue").asText());
            assertThat(appleTerminal.getDeviceType()).isEqualTo("APP-IOS");
            assertThat(((Number) appleTerminal.getExtra("loginAtEpochSec")).longValue()).isPositive();

            String rawCipher1 = jdbcTemplate.queryForObject(
                    "SELECT revoke_token FROM ext_member_identity WHERE tenant_id = 2001 AND channel_type = 'APPLE' AND open_id = 'apple-sub-0001'",
                    String.class
            );
            assertThat(rawCipher1).isNotBlank().isNotEqualTo("apple-rt-1");
            ExtMemberIdentity decrypted1 = TenantContextHolder.runWithTenant(2001L, () -> identityMapper.selectOne(
                    Wrappers.<ExtMemberIdentity>lambdaQuery()
                            .eq(ExtMemberIdentity::getTenantId, 2001L)
                            .eq(ExtMemberIdentity::getChannelType, "APPLE")
                            .eq(ExtMemberIdentity::getOpenId, "apple-sub-0001")
            ));
            assertThat(decrypted1.getRevokeToken()).isEqualTo("apple-rt-1");

            // 二次登录刷新 revoke_token 为 apple-rt-2，并测试 body.deviceType 最高优先级
            MvcResult appleRes2 = mockMvc.perform(post("/app/auth/apple/login")
                            .header(SolidConstants.CLIENT_APP_ID_HEADER_NAME, "brand-mobile-app")
                            .header(SolidConstants.APP_PLATFORM_HEADER_NAME, "IOS")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "identityToken", appleJwt,
                                    "authorizationCode", "apple-auth-code-2",
                                    "rawNonce", rawNonce,
                                    "deviceType", "CUSTOM-IPAD"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.isNewMember").value(false))
                    .andExpect(jsonPath("$.data.memberId").value(appleMemberId))
                    .andReturn();
            String appleToken2 = mapper.readTree(appleRes2.getResponse().getContentAsString())
                    .path("data").path("tokenValue").asText();
            assertThat(LoginHelper.getTerminalInfoByToken(SolidConstants.APP_LOGIN_TYPE, appleToken2).getDeviceType())
                    .isEqualTo("CUSTOM-IPAD");
            ExtMemberIdentity decrypted2 = TenantContextHolder.runWithTenant(2001L, () -> identityMapper.selectOne(
                    Wrappers.<ExtMemberIdentity>lambdaQuery()
                            .eq(ExtMemberIdentity::getTenantId, 2001L)
                            .eq(ExtMemberIdentity::getChannelType, "APPLE")
                            .eq(ExtMemberIdentity::getOpenId, "apple-sub-0001")
            ));
            assertThat(decrypted2.getRevokeToken()).isEqualTo("apple-rt-2");

            // 错误 identityToken 映射为 127032
            mockMvc.perform(post("/app/auth/apple/login")
                            .header(SolidConstants.CLIENT_APP_ID_HEADER_NAME, "brand-mobile-app")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"identityToken\":\"not-a-valid-jwt\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(127032));

            // 4. 停用会员通过 wx-app 与 apple 登录均拒绝并返回 127002
            TenantContextHolder.runWithTenant(2001L, () -> {
                userMapper.update(new ExtMemberUser(), Wrappers.<ExtMemberUser>lambdaUpdate()
                        .eq(ExtMemberUser::getTenantId, 2001L)
                        .in(ExtMemberUser::getId, List.of(9101L, appleMemberId))
                        .set(ExtMemberUser::getStatus, CommonStatusEnum.DISABLED.getCode()));
            });
            mockMvc.perform(post("/app/auth/wx-app/login")
                            .header(SolidConstants.CLIENT_APP_ID_HEADER_NAME, "brand-mobile-app")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"code\":\"code-merge-mp\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(127002));
            mockMvc.perform(post("/app/auth/apple/login")
                            .header(SolidConstants.CLIENT_APP_ID_HEADER_NAME, "brand-mobile-app")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("identityToken", appleJwt, "rawNonce", rawNonce))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(127002));
        }
    }

    @Test
    @DisplayName("三态版本发布后台治理（66300）与匿名版本检查：CRUD、127029/127030/127031、三态边界与独立/聚合租户隔离")
    void shouldPassAppVersionAdminGovernanceAndTriStateCheckLifecycle() throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_mem_ver_" + System.nanoTime()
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
                        "--ateng.solid.auth.captcha-enabled=false",
                        "--ateng.solid.tenant.enabled=true",
                        "--ateng.boot.mybatis-plus.tenant.enabled=true",
                        "--ateng.solid.ext.member.enabled=true"
                )) {
            MockMvc mockMvc = Spec4TestFixtures.buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String adminToken = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);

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
                            20010L, "版本测试套餐",
                            2001L, "M2001", "独立品牌店",
                            20011L, "店长", "shop_admin",
                            20012L, "owner_ver", "张三", "Ateng@Test2026",
                            List.of(66000L, 66100L, 66200L, 66300L, 66301L, 66302L, 66303L, 66304L)
                    )
            );

            ExtMemberClientMapper clientMapper = ctx.getBean(ExtMemberClientMapper.class);
            insertClient(clientMapper, 7001L, 0L, "MOBILE_APP", "聚合壳", "agg-ver-app", "{}", "{}", null, 1, 1);
            insertClient(clientMapper, 7002L, 2001L, "MOBILE_APP", "品牌壳", "brand-ver-app", "{}", "{}", null, 0, 1);

            // 1. 无已发布记录直接返回 UP_TO_DATE
            mockMvc.perform(get("/app/auth/app-version/check")
                            .param("platform", "ANDROID")
                            .param("versionCode", "100"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.updateType").value("UP_TO_DATE"));

            // 2. 参数与协议校验 -> 127031
            mockMvc.perform(post("/admin/ext/member/versions")
                            .header("satoken-admin", adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"platform\":\"ANDROID\",\"versionName\":\"1.2.0\",\"versionCode\":120,\"minSupportedCode\":130,\"downloadUrl\":\"https://cdn.example.com/a.apk\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(127031));
            mockMvc.perform(post("/admin/ext/member/versions")
                            .header("satoken-admin", adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"platform\":\"ANDROID\",\"versionName\":\"1.2.0\",\"versionCode\":120,\"minSupportedCode\":100,\"downloadUrl\":\"http://cdn.example.com/a.apk\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(127031));

            // 3. 新增平台 0 草稿版本（含更新日志与内部备注），重复构建号抛 127030，详情与分页可查
            MvcResult createRes = mockMvc.perform(post("/admin/ext/member/versions")
                            .header("satoken-admin", adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"platform\":\"ANDROID\",\"versionName\":\"1.2.0\",\"versionCode\":120,\"minSupportedCode\":110,\"updateLog\":\"修复已知问题\",\"remark\":\"平台 1.2.0 回归备注\",\"downloadUrl\":\"market://details?id=com.solid.app\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.status").value(1))
                    .andExpect(jsonPath("$.data.updateLog").value("修复已知问题"))
                    .andExpect(jsonPath("$.data.remark").value("平台 1.2.0 回归备注"))
                    .andReturn();
            long platformVerId = mapper.readTree(createRes.getResponse().getContentAsString())
                    .path("data").path("id").asLong();

            mockMvc.perform(post("/admin/ext/member/versions")
                            .header("satoken-admin", adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"platform\":\"ANDROID\",\"versionName\":\"1.2.0\",\"versionCode\":120,\"minSupportedCode\":110,\"downloadUrl\":\"https://cdn.example.com/a.apk\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(127030));

            mockMvc.perform(get("/admin/ext/member/versions/" + platformVerId)
                            .header("satoken-admin", adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.versionCode").value(120));

            mockMvc.perform(get("/admin/ext/member/versions/page")
                            .header("satoken-admin", adminToken)
                            .param("platform", "ANDROID")
                            .param("keyword", "1.2"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.total").value(1));

            // 4. 一键发布刷新 publishTime 且严禁清空 updateLog / remark，已发布禁删 127029
            mockMvc.perform(put("/admin/ext/member/versions/" + platformVerId + "/status")
                            .header("satoken-admin", adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"status\":0}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.status").value(0))
                    .andExpect(jsonPath("$.data.publishTime").isNotEmpty())
                    .andExpect(jsonPath("$.data.updateLog").value("修复已知问题"))
                    .andExpect(jsonPath("$.data.remark").value("平台 1.2.0 回归备注"));

            mockMvc.perform(delete("/admin/ext/member/versions/" + platformVerId)
                            .header("satoken-admin", adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(127029));

            // 5. 三态边界：109 -> FORCE，110 -> OPTIONAL，120 -> UP_TO_DATE（保留发布日志）
            mockMvc.perform(get("/app/auth/app-version/check")
                            .param("platform", "ANDROID").param("versionCode", "109"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.updateType").value("FORCE"))
                    .andExpect(jsonPath("$.data.latestVersionCode").value(120))
                    .andExpect(jsonPath("$.data.updateLog").value("修复已知问题"));
            mockMvc.perform(get("/app/auth/app-version/check")
                            .param("platform", "ANDROID").param("versionCode", "110"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.updateType").value("OPTIONAL"));
            mockMvc.perform(get("/app/auth/app-version/check")
                            .param("platform", "ANDROID").param("versionCode", "120"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.updateType").value("UP_TO_DATE"));

            // 6. 独立品牌租户 2001 隔离版本 vs 聚合态切租户 2001 仍稳定读取平台 0 版本不漂移
            ExtMemberAppVersionMapper versionMapper = ctx.getBean(ExtMemberAppVersionMapper.class);
            LocalDateTime now = LocalDateTime.now();
            TenantContextHolder.runWithTenant(2001L, () -> {
                ExtMemberAppVersion tenantVer = new ExtMemberAppVersion();
                tenantVer.setTenantId(2001L);
                tenantVer.setPlatform("ANDROID");
                tenantVer.setVersionName("2.0.0");
                tenantVer.setVersionCode(200);
                tenantVer.setMinSupportedCode(150);
                tenantVer.setUpdateLog("品牌独立大版本");
                tenantVer.setDownloadUrl("https://cdn.example.com/brand-2.0.0.apk");
                tenantVer.setStatus(0);
                tenantVer.setPublishTime(now);
                versionMapper.insert(tenantVer);
            });

            mockMvc.perform(get("/app/auth/app-version/check")
                            .header(SolidConstants.CLIENT_APP_ID_HEADER_NAME, "brand-ver-app")
                            .param("platform", "ANDROID").param("versionCode", "120"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.updateType").value("FORCE"))
                    .andExpect(jsonPath("$.data.latestVersionCode").value(200));

            mockMvc.perform(get("/app/auth/app-version/check")
                            .header(SolidConstants.CLIENT_APP_ID_HEADER_NAME, "agg-ver-app")
                            .header(SolidConstants.TENANT_HEADER_NAME, "2001")
                            .param("platform", "ANDROID").param("versionCode", "120"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.updateType").value("UP_TO_DATE"))
                    .andExpect(jsonPath("$.data.latestVersionCode").value(120));

            // 7. 下线后仍保留 updateLog / remark 且允许逻辑删除
            mockMvc.perform(put("/admin/ext/member/versions/" + platformVerId + "/status")
                            .header("satoken-admin", adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"status\":1}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value(1))
                    .andExpect(jsonPath("$.data.updateLog").value("修复已知问题"))
                    .andExpect(jsonPath("$.data.remark").value("平台 1.2.0 回归备注"));
            mockMvc.perform(delete("/admin/ext/member/versions/" + platformVerId)
                            .header("satoken-admin", adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            // 8. 终端应用切换状态与互斥设默认时严禁误清空 remark
            MvcResult client1Res = mockMvc.perform(post("/admin/ext/member/clients")
                            .header("satoken-admin", adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"channelType\":\"MOBILE_APP\",\"clientName\":\"保留备注应用A\",\"appId\":\"com.solid.remark.a\",\"platformShared\":1,\"isDefault\":1,\"status\":0,\"remark\":\"终端备注A\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.remark").value("终端备注A"))
                    .andReturn();
            long client1Id = mapper.readTree(client1Res.getResponse().getContentAsString())
                    .path("data").path("id").asLong();
            MvcResult client2Res = mockMvc.perform(post("/admin/ext/member/clients")
                            .header("satoken-admin", adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"channelType\":\"MOBILE_APP\",\"clientName\":\"保留备注应用B\",\"appId\":\"com.solid.remark.b\",\"platformShared\":1,\"isDefault\":0,\"status\":0,\"remark\":\"终端备注B\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            long client2Id = mapper.readTree(client2Res.getResponse().getContentAsString())
                    .path("data").path("id").asLong();

            mockMvc.perform(put("/admin/ext/member/clients/" + client1Id + "/status")
                            .header("satoken-admin", adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"status\":1}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value(1))
                    .andExpect(jsonPath("$.data.remark").value("终端备注A"));
            mockMvc.perform(put("/admin/ext/member/clients/" + client2Id + "/default")
                            .header("satoken-admin", adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.isDefault").value(1))
                    .andExpect(jsonPath("$.data.remark").value("终端备注B"));
            mockMvc.perform(get("/admin/ext/member/clients/" + client1Id)
                            .header("satoken-admin", adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.isDefault").value(0))
                    .andExpect(jsonPath("$.data.remark").value("终端备注A"));
        }
    }

    @Test
    @DisplayName("身份管理与即时自助注销闭环：零敏感泄漏、绑定冲突拒合、最后凭证底线、DELETE_ACCOUNT 发码、ext-mall 在途阻断与 Apple 吊销降级")
    void shouldPassIdentityManagementDeleteSmsAndAccountDeletionWithExtMallGuard(@TempDir Path tempDir) throws Exception {
        KeyPairGenerator rsaGen = KeyPairGenerator.getInstance("RSA");
        rsaGen.initialize(2048);
        KeyPair appleRsaKeyPair = rsaGen.generateKeyPair();

        KeyPairGenerator ecGen = KeyPairGenerator.getInstance("EC");
        ecGen.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair appleP8KeyPair = ecGen.generateKeyPair();
        String applePrivateKeyPem = toPkcs8Pem(appleP8KeyPair.getPrivate());

        AtomicInteger appleTokenSeq = new AtomicInteger(0);
        AtomicInteger appleRevokeCount = new AtomicInteger(0);
        AtomicBoolean appleRevokeReturn500 = new AtomicBoolean(false);
        String appleKid = "apple-del-kid-1";
        String jwksJson = buildRsaJwksJson((RSAPublicKey) appleRsaKeyPair.getPublic(), appleKid);

        mockWechatServer = startMockNativeSocialServer(jwksJson, appleTokenSeq, appleRevokeCount, appleRevokeReturn500);
        int socialPort = mockWechatServer.getAddress().getPort();
        String baseUrl = "http://127.0.0.1:" + socialPort;

        String dbUrl = "jdbc:h2:mem:ext_mem_delete_" + System.nanoTime()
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
                        "--ateng.boot.storage.local.secret-key=solid-member-del-storage-secret-key",
                        "--ateng.solid.ext.member.enabled=true",
                        "--ateng.solid.ext.member.mock-login-enabled=true",
                        "--ateng.solid.ext.member.sms.enabled=true",
                        "--ateng.solid.ext.member.sms.channel=mock",
                        "--ateng.solid.ext.member.sms.template-id=SMS_DEL_01",
                        "--ateng.solid.ext.member.sms.resend-cooldown-seconds=0",
                        "--ateng.solid.ext.member.sms.rate-limit.phone-hourly-limit=20",
                        "--ateng.solid.ext.member.sms.rate-limit.phone-daily-limit=20",
                        "--ateng.solid.ext.member.wechat-open-base-url=" + baseUrl,
                        "--ateng.solid.ext.member.apple.issuer-uri=" + baseUrl,
                        "--ateng.solid.ext.member.apple.jwks-uri=" + baseUrl + "/auth/keys",
                        "--ateng.solid.ext.member.apple.token-uri=" + baseUrl + "/auth/token",
                        "--ateng.solid.ext.member.apple.revocation-uri=" + baseUrl + "/auth/revoke",
                        "--ateng.solid.ext.member.apple.allow-insecure-http=true",
                        "--ateng.solid.ext.mall.enabled=true"
                )) {
            MockMvc mockMvc = Spec4TestFixtures.buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            CapturingSmsConfig.SmsCapture capture = ctx.getBean(CapturingSmsConfig.SmsCapture.class);
            String adminToken = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);

            ExtMemberClientMapper clientMapper = ctx.getBean(ExtMemberClientMapper.class);
            ExtMemberUserMapper userMapper = ctx.getBean(ExtMemberUserMapper.class);
            ExtMemberIdentityMapper identityMapper = ctx.getBean(ExtMemberIdentityMapper.class);
            ExtMallOrderMapper mallOrderMapper = ctx.getBean(ExtMallOrderMapper.class);
            ExtMallAfterSaleMapper mallAfterSaleMapper = ctx.getBean(ExtMallAfterSaleMapper.class);
            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);

            String appleSecretJson = mapper.writeValueAsString(Map.of("applePrivateKeyPem", applePrivateKeyPem));
            insertClient(clientMapper, 8001L, 0L, "MOBILE_APP", "聚合壳", "del-agg-app", "{}", "{}", null, 1, 1);
            insertClient(clientMapper, 8002L, 0L, "WECHAT_APP", "平台微信App", "wx-app-del", "{}",
                    "{\"appSecret\":\"del-wx-secret\"}", "del-****cret", 1, 1);
            insertClient(clientMapper, 8003L, 0L, "APPLE", "平台Apple", "com.solid.del.app",
                    "{\"appleTeamId\":\"TEAM123456\",\"appleKeyId\":\"KEY1234567\"}",
                    appleSecretJson, "P8****已配置", 1, 1);

            // 1. Mock 登录（含 MOCK 身份与手机）形成双设备令牌
            MvcResult mockRes1 = mockMvc.perform(post("/app/auth/mock/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"phone\":\"13800138801\",\"deviceType\":\"H5\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            JsonNode mockData1 = mapper.readTree(mockRes1.getResponse().getContentAsString()).path("data");
            String phoneToken1 = mockData1.path("tokenValue").asText();
            long phoneMemberId = mockData1.path("memberId").asLong();

            MvcResult mockRes2 = mockMvc.perform(post("/app/auth/mock/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"phone\":\"13800138801\",\"deviceType\":\"APP-ANDROID\"}"))
                    .andExpect(status().isOk())
                    .andReturn();
            String phoneToken2 = mapper.readTree(mockRes2.getResponse().getContentAsString())
                    .path("data").path("tokenValue").asText();

            // 上传私有头像用于注销后删旧核验
            MockMultipartFile avatarFile = new MockMultipartFile("file", "del.png", "image/png", VALID_PNG_BYTES);
            mockMvc.perform(multipart("/app/member/avatar").file(avatarFile).header("satoken-app", phoneToken1))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            // 2. 身份列表过滤 MOCK 且零敏感字段；绑定微信 App 与 Apple；后台详情零暴露 revokeToken
            MvcResult emptyIdRes = mockMvc.perform(get("/app/member/identities")
                            .header("satoken-app", phoneToken1))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.length()").value(0))
                    .andReturn();
            assertThat(emptyIdRes.getResponse().getContentAsString())
                    .doesNotContain("openId", "unionId", "revokeToken");

            mockMvc.perform(post("/app/member/bind-wx-app")
                            .header("satoken-app", phoneToken1)
                            .header(SolidConstants.CLIENT_APP_ID_HEADER_NAME, "del-agg-app")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"code\":\"code-new-app\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data[0].channelType").value("WECHAT_APP"))
                    .andExpect(jsonPath("$.data[0].unbindable").value(true));

            String rawNonce = "apple-del-nonce-1";
            String appleJwt1 = signAppleIdToken(
                    appleRsaKeyPair.getPrivate(), appleKid, baseUrl,
                    "com.solid.del.app", "apple-sub-del-1", DigestUtil.sha256Hex(rawNonce)
            );
            MvcResult bindAppleRes = mockMvc.perform(post("/app/member/bind-apple")
                            .header("satoken-app", phoneToken1)
                            .header(SolidConstants.CLIENT_APP_ID_HEADER_NAME, "del-agg-app")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "identityToken", appleJwt1,
                                    "authorizationCode", "ac-bind-1",
                                    "rawNonce", rawNonce
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.length()").value(2))
                    .andReturn();
            assertThat(bindAppleRes.getResponse().getContentAsString())
                    .doesNotContain("openId", "unionId", "revokeToken", "appId");

            // 后台详情检查零暴露 revokeToken
            MvcResult adminDetailRes = mockMvc.perform(get("/admin/ext/member/users/" + phoneMemberId)
                            .header("satoken-admin", adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            assertThat(adminDetailRes.getResponse().getContentAsString()).doesNotContain("revokeToken");

            // 另一纯 Apple 会员尝试绑定已被占用的微信 App 与 Apple 身份 -> 均抛 127024
            String appleJwt2 = signAppleIdToken(
                    appleRsaKeyPair.getPrivate(), appleKid, baseUrl,
                    "com.solid.del.app", "apple-sub-solo-2", DigestUtil.sha256Hex(rawNonce)
            );
            MvcResult soloAppleLogin = mockMvc.perform(post("/app/auth/apple/login")
                            .header(SolidConstants.CLIENT_APP_ID_HEADER_NAME, "del-agg-app")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "identityToken", appleJwt2,
                                    "authorizationCode", "ac-solo-1",
                                    "rawNonce", rawNonce
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            String soloAppleToken = mapper.readTree(soloAppleLogin.getResponse().getContentAsString())
                    .path("data").path("tokenValue").asText();
            long soloAppleMemberId = mapper.readTree(soloAppleLogin.getResponse().getContentAsString())
                    .path("data").path("memberId").asLong();

            mockMvc.perform(post("/app/member/bind-wx-app")
                            .header("satoken-app", soloAppleToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"code\":\"code-new-app\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(127024));
            mockMvc.perform(post("/app/member/bind-apple")
                            .header("satoken-app", soloAppleToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("identityToken", appleJwt1, "rawNonce", rawNonce))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(127024));

            // 3. 解绑校验：纯 Apple 唯一凭证禁止解绑 (127025)；未绑定微信解绑 (127034)；手机会员解绑 Apple 真实命中 /auth/revoke
            mockMvc.perform(delete("/app/member/identities/WECHAT_MP").header("satoken-app", soloAppleToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(127034));
            mockMvc.perform(delete("/app/member/identities/APPLE").header("satoken-app", soloAppleToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(127025));

            int revokeBeforeUnbind = appleRevokeCount.get();
            mockMvc.perform(delete("/app/member/identities/APPLE").header("satoken-app", phoneToken1))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.length()").value(1));
            assertThat(appleRevokeCount.get()).isEqualTo(revokeBeforeUnbind + 1);

            // 4. DELETE_ACCOUNT 短信发码安全守卫：匿名 401、纯三方未绑手机 127004、越权他人手机号 127004
            mockMvc.perform(post("/app/auth/sms/send")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"phone\":\"13800138801\",\"scene\":\"DELETE_ACCOUNT\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(401));
            mockMvc.perform(post("/app/auth/sms/send")
                            .header("satoken-app", soloAppleToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"scene\":\"DELETE_ACCOUNT\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(127004));
            mockMvc.perform(post("/app/auth/sms/send")
                            .header("satoken-app", phoneToken1)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"phone\":\"13900139999\",\"scene\":\"DELETE_ACCOUNT\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(127004));

            // 留空 phone 自动向本人手机发送 DELETE_ACCOUNT 验证码
            mockMvc.perform(post("/app/auth/sms/send")
                            .header("satoken-app", phoneToken1)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"scene\":\"DELETE_ACCOUNT\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            String deleteCode = capture.lastCode.get();
            assertThat(deleteCode).isNotBlank();

            // 5. 真实 ext-mall 同容器在途订单与售后阻断联动（127026）
            long orderId = 991001L;
            insertMallOrder(mallOrderMapper, orderId, 0L, "MO_DEL_1", phoneMemberId, "PENDING_PAY");
            mockMvc.perform(post("/app/member/account/delete")
                            .header("satoken-app", phoneToken1)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"confirmed\":true,\"smsCode\":\"" + deleteCode + "\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(127026));

            // 重发新码前更新订单状态并确认在途状态全部阻断（直接用 otpStore 写入测试验证码跳过冷却）
            MemberSmsOtpStore otpStore = ctx.getBean(MemberSmsOtpStore.class);
            SolidExtMemberProperties memberProps = ctx.getBean(SolidExtMemberProperties.class);
            for (String blockedOrderStatus : List.of("PENDING_SHIP", "SHIPPED")) {
                updateMallOrderStatus(mallOrderMapper, orderId, blockedOrderStatus);
                otpStore.issueCode(0L, io.github.atengk.solid.ext.member.api.enums.MemberSmsScene.DELETE_ACCOUNT,
                        "13800138801", "127.0.0.1", "654321", memberProps);
                mockMvc.perform(post("/app/member/account/delete")
                                .header("satoken-app", phoneToken1)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"confirmed\":true,\"smsCode\":\"654321\"}"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(127026));
            }

            updateMallOrderStatus(mallOrderMapper, orderId, "COMPLETED");
            long afterSaleId = 992001L;
            insertMallAfterSale(mallAfterSaleMapper, afterSaleId, 0L, "MA_DEL_1", orderId, "MO_DEL_1", phoneMemberId, "APPLIED");
            for (String blockedAsStatus : List.of("APPLIED", "APPROVED", "REFUNDING")) {
                updateMallAfterSaleStatus(mallAfterSaleMapper, afterSaleId, blockedAsStatus);
                otpStore.issueCode(0L, io.github.atengk.solid.ext.member.api.enums.MemberSmsScene.DELETE_ACCOUNT,
                        "13800138801", "127.0.0.1", "654321", memberProps);
                mockMvc.perform(post("/app/member/account/delete")
                                .header("satoken-app", phoneToken1)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"confirmed\":true,\"smsCode\":\"654321\"}"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(127026));
            }

            // 售后完结为 REFUNDED 后即时注销成功，全端令牌失效、主表匿名化软删、身份物理清空、重登建新号
            updateMallAfterSaleStatus(mallAfterSaleMapper, afterSaleId, "REFUNDED");
            otpStore.issueCode(0L, io.github.atengk.solid.ext.member.api.enums.MemberSmsScene.DELETE_ACCOUNT,
                    "13800138801", "127.0.0.1", "654321", memberProps);
            mockMvc.perform(post("/app/member/account/delete")
                            .header("satoken-app", phoneToken1)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"confirmed\":true,\"smsCode\":\"654321\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            mockMvc.perform(get("/app/member/profile").header("satoken-app", phoneToken1))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(401));
            mockMvc.perform(get("/app/member/profile").header("satoken-app", phoneToken2))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(401));

            Map<String, Object> deletedRow = jdbc.queryForMap(
                    "SELECT phone, nickname, avatar_url, status, deleted FROM ext_member_user WHERE id = ?",
                    phoneMemberId
            );
            assertThat(deletedRow.get("phone")).isNull();
            assertThat(deletedRow.get("nickname")).isEqualTo("已注销用户");
            assertThat(deletedRow.get("avatar_url")).isNull();
            assertThat(((Number) deletedRow.get("status")).intValue()).isEqualTo(1);
            assertThat(((Number) deletedRow.get("deleted")).longValue()).isEqualTo(phoneMemberId);
            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM ext_member_identity WHERE member_id = ?",
                    Integer.class, phoneMemberId
            )).isZero();

            MvcResult reRegisterRes = mockMvc.perform(post("/app/auth/mock/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"phone\":\"13800138801\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.isNewMember").value(true))
                    .andReturn();
            long newMemberId = mapper.readTree(reRegisterRes.getResponse().getContentAsString())
                    .path("data").path("memberId").asLong();
            assertThat(newMemberId).isNotEqualTo(phoneMemberId);

            // 6. 纯三方 Apple 会员超时 15 分钟重认证拦截（127027）；重登后 /auth/revoke 500 仍不回滚注销且重登建新号
            SaTerminalInfo soloTerminal = LoginHelper.getTerminalInfoByToken(SolidConstants.APP_LOGIN_TYPE, soloAppleToken);
            soloTerminal.setExtra("loginAtEpochSec", Instant.now().minusSeconds(1000).getEpochSecond());
            LoginHelper.getStpLogic(SolidConstants.APP_LOGIN_TYPE)
                    .getSessionByLoginId(LoginHelper.buildCompositeLoginId("0", String.valueOf(soloAppleMemberId)))
                    .update();

            mockMvc.perform(post("/app/member/account/delete")
                            .header("satoken-app", soloAppleToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"confirmed\":true}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(127027));

            MvcResult soloReLogin = mockMvc.perform(post("/app/auth/apple/login")
                            .header(SolidConstants.CLIENT_APP_ID_HEADER_NAME, "del-agg-app")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "identityToken", appleJwt2,
                                    "authorizationCode", "ac-solo-2",
                                    "rawNonce", rawNonce
                            ))))
                    .andExpect(status().isOk())
                    .andReturn();
            String freshSoloToken = mapper.readTree(soloReLogin.getResponse().getContentAsString())
                    .path("data").path("tokenValue").asText();

            appleRevokeReturn500.set(true);
            int revokeBeforeDel = appleRevokeCount.get();
            mockMvc.perform(post("/app/member/account/delete")
                            .header("satoken-app", freshSoloToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"confirmed\":true}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            assertThat(appleRevokeCount.get()).isEqualTo(revokeBeforeDel + 1);
            mockMvc.perform(get("/app/member/profile").header("satoken-app", freshSoloToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(401));

            MvcResult soloRecreated = mockMvc.perform(post("/app/auth/apple/login")
                            .header(SolidConstants.CLIENT_APP_ID_HEADER_NAME, "del-agg-app")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "identityToken", appleJwt2,
                                    "rawNonce", rawNonce
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.isNewMember").value(true))
                    .andReturn();
            long recreatedAppleId = mapper.readTree(soloRecreated.getResponse().getContentAsString())
                    .path("data").path("memberId").asLong();
            assertThat(recreatedAppleId).isNotEqualTo(soloAppleMemberId);
        }
    }

    private static void insertMallOrder(
            ExtMallOrderMapper orderMapper,
            long id,
            long tenantId,
            String orderNo,
            long memberId,
            String status
    ) {
        LocalDateTime now = LocalDateTime.now();
        TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtMallOrder order = new ExtMallOrder();
            order.setId(id);
            order.setTenantId(tenantId);
            order.setOrderNo(orderNo);
            order.setMemberId(memberId);
            order.setStatus(status);
            order.setAfterSaleStatus("NONE");
            order.setGoodsAmount(new BigDecimal("10.00"));
            order.setFreightAmount(BigDecimal.ZERO);
            order.setPayAmount(new BigDecimal("10.00"));
            order.setReceiverName("测试收货人");
            order.setReceiverPhone("13800138801");
            order.setReceiverRegion("广东省深圳市南山区");
            order.setReceiverAddress("科苑路 1 号");
            order.setPayAnomaly(0);
            order.setExpireTime(now.plusMinutes(30));
            orderMapper.insert(order);
        });
    }

    private static void updateMallOrderStatus(ExtMallOrderMapper orderMapper, long orderId, String status) {
        TenantContextHolder.runWithTenant(0L, () -> orderMapper.update(
                new ExtMallOrder(),
                Wrappers.<ExtMallOrder>lambdaUpdate()
                        .eq(ExtMallOrder::getId, orderId)
                        .set(ExtMallOrder::getStatus, status)
        ));
    }

    private static void insertMallAfterSale(
            ExtMallAfterSaleMapper afterSaleMapper,
            long id,
            long tenantId,
            String afterSaleNo,
            long orderId,
            String orderNo,
            long memberId,
            String status
    ) {
        TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtMallAfterSale as = new ExtMallAfterSale();
            as.setId(id);
            as.setTenantId(tenantId);
            as.setAfterSaleNo(afterSaleNo);
            as.setOrderId(orderId);
            as.setOrderNo(orderNo);
            as.setMemberId(memberId);
            as.setAfterSaleType("REFUND_ONLY");
            as.setStatus(status);
            as.setRefundAmount(new BigDecimal("10.00"));
            as.setReason("七天无理由");
            as.setEvidenceJson("[]");
            as.setRetrySeq(0);
            afterSaleMapper.insert(as);
        });
    }

    private static void updateMallAfterSaleStatus(ExtMallAfterSaleMapper afterSaleMapper, long id, String status) {
        TenantContextHolder.runWithTenant(0L, () -> afterSaleMapper.update(
                new ExtMallAfterSale(),
                Wrappers.<ExtMallAfterSale>lambdaUpdate()
                        .eq(ExtMallAfterSale::getId, id)
                        .set(ExtMallAfterSale::getStatus, status)
        ));
    }

    private static void insertClient(
            ExtMemberClientMapper clientMapper,
            long id,
            long tenantId,
            String channelType,
            String name,
            String appId,
            String publicConfigJson,
            String secretConfigJson,
            String secretMasked,
            int platformShared,
            int isDefault
    ) {
        TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtMemberClient c = new ExtMemberClient();
            c.setId(id);
            c.setTenantId(tenantId);
            c.setChannelType(channelType);
            c.setClientName(name);
            c.setAppId(appId);
            c.setPublicConfigJson(publicConfigJson);
            c.setSecretConfigJson(secretConfigJson);
            c.setSecretMasked(secretMasked);
            c.setPlatformShared(platformShared);
            c.setIsDefault(isDefault);
            c.setStatus(CommonStatusEnum.NORMAL.getCode());
            clientMapper.insert(c);
        });
    }

    private static HttpServer startMockNativeSocialServer(String jwksJson, AtomicInteger tokenSeq) throws IOException {
        return startMockNativeSocialServer(jwksJson, tokenSeq, new AtomicInteger(0), new AtomicBoolean(false));
    }

    private static HttpServer startMockNativeSocialServer(
            String jwksJson,
            AtomicInteger tokenSeq,
            AtomicInteger revokeCount,
            AtomicBoolean revokeReturn500
    ) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/sns/oauth2/access_token", exchange -> {
            String query = exchange.getRequestURI().getRawQuery();
            if (query != null && query.contains("code=code-merge-mp")) {
                writeJson(exchange, "{\"access_token\":\"at-merge\",\"expires_in\":7200,\"openid\":\"o-wxapp-merge\",\"unionid\":\"u-shared-2001\"}");
            } else if (query != null && query.contains("code=code-new-app")) {
                writeJson(exchange, "{\"access_token\":\"at-new\",\"expires_in\":7200,\"openid\":\"o-wxapp-new\",\"unionid\":\"u-wxapp-only\"}");
            } else {
                writeJson(exchange, "{\"errcode\":40029,\"errmsg\":\"invalid code\"}");
            }
        });
        server.createContext("/sns/userinfo", exchange -> {
            String query = exchange.getRequestURI().getRawQuery();
            if (query != null && query.contains("access_token=at-new")) {
                String longNick = "新".repeat(80);
                writeJson(exchange, "{\"openid\":\"o-wxapp-new\",\"unionid\":\"u-wxapp-only\",\"nickname\":\""
                        + longNick + "\",\"headimgurl\":\"https://cdn.example.com/new.png\"}");
            } else {
                writeJson(exchange, "{\"openid\":\"o-wxapp-merge\",\"unionid\":\"u-shared-2001\",\"nickname\":\"合并用户\",\"headimgurl\":\"https://cdn.example.com/m.png\"}");
            }
        });
        server.createContext("/auth/keys", exchange -> writeJson(exchange, jwksJson));
        server.createContext("/auth/token", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (!body.contains("grant_type=authorization_code") || !hasValidNumericClientSecret(body)) {
                byte[] err = "{\"error\":\"invalid_client\"}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json;charset=UTF-8");
                exchange.sendResponseHeaders(400, err.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(err);
                }
                return;
            }
            int seq = tokenSeq.incrementAndGet();
            writeJson(exchange, "{\"access_token\":\"apple-at-" + seq
                    + "\",\"refresh_token\":\"apple-rt-" + seq
                    + "\",\"expires_in\":3600,\"token_type\":\"Bearer\"}");
        });
        server.createContext("/auth/revoke", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (!hasValidNumericClientSecret(body)) {
                byte[] err = "{\"error\":\"invalid_client\"}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json;charset=UTF-8");
                exchange.sendResponseHeaders(400, err.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(err);
                }
                return;
            }
            revokeCount.incrementAndGet();
            byte[] resp = (revokeReturn500.get() ? "{\"error\":\"server_error\"}" : "{}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json;charset=UTF-8");
            exchange.sendResponseHeaders(revokeReturn500.get() ? 500 : 200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        server.start();
        return server;
    }

    /**
     * 校验 Apple client_secret JWT 载荷中的 iat/exp 严格为 RFC 7519 JSON 整型数值，
     * 防止全局 long-to-string 序列化配置污染协议层。
     */
    private static boolean hasValidNumericClientSecret(String formBody) {
        if (formBody == null || formBody.isBlank()) {
            return false;
        }
        String clientSecret = null;
        for (String pair : formBody.split("&")) {
            String[] kv = pair.split("=", 2);
            if (kv.length == 2 && "client_secret".equals(kv[0])) {
                clientSecret = URLDecoder.decode(kv[1], StandardCharsets.UTF_8);
                break;
            }
        }
        if (clientSecret == null || clientSecret.isBlank()) {
            return false;
        }
        String[] parts = clientSecret.split("\\.");
        if (parts.length != 3) {
            return false;
        }
        try {
            byte[] payloadBytes = Base64.getUrlDecoder().decode(parts[1]);
            JsonNode payload = new ObjectMapper().readTree(payloadBytes);
            JsonNode iat = payload.get("iat");
            JsonNode exp = payload.get("exp");
            return iat != null && exp != null
                    && iat.isIntegralNumber() && exp.isIntegralNumber()
                    && exp.asLong() > iat.asLong();
        } catch (Exception ex) {
            return false;
        }
    }

    private static String signAppleIdToken(
            PrivateKey privateKey,
            String kid,
            String issuer,
            String audience,
            String subject,
            String hashedNonce
    ) throws Exception {
        Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
        ObjectMapper om = new ObjectMapper();
        String header = b64.encodeToString(om.writeValueAsBytes(Map.of("alg", "RS256", "kid", kid, "typ", "JWT")));
        long nowSec = Instant.now().getEpochSecond();
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", issuer);
        claims.put("aud", audience);
        claims.put("sub", subject);
        claims.put("iat", nowSec - 5);
        claims.put("exp", nowSec + 300);
        claims.put("nonce", hashedNonce);
        claims.put("email", "relay@privaterelay.appleid.com");
        claims.put("email_verified", true);
        String payload = b64.encodeToString(om.writeValueAsBytes(claims));
        String signingInput = header + "." + payload;
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(privateKey);
        signer.update(signingInput.getBytes(StandardCharsets.US_ASCII));
        return signingInput + "." + b64.encodeToString(signer.sign());
    }

    private static String buildRsaJwksJson(RSAPublicKey publicKey, String kid) throws IOException {
        Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
        String n = b64.encodeToString(toUnsignedBytes(publicKey.getModulus()));
        String e = b64.encodeToString(toUnsignedBytes(publicKey.getPublicExponent()));
        return new ObjectMapper().writeValueAsString(Map.of(
                "keys", List.of(Map.of(
                        "kty", "RSA",
                        "kid", kid,
                        "use", "sig",
                        "alg", "RS256",
                        "n", n,
                        "e", e
                ))
        ));
    }

    private static byte[] toUnsignedBytes(BigInteger value) {
        byte[] raw = value.toByteArray();
        if (raw.length > 1 && raw[0] == 0) {
            byte[] stripped = new byte[raw.length - 1];
            System.arraycopy(raw, 1, stripped, 0, stripped.length);
            return stripped;
        }
        return raw;
    }

    private static String toPkcs8Pem(PrivateKey privateKey) {
        String encoded = Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(privateKey.getEncoded());
        return "-----BEGIN PRIVATE KEY-----\n" + encoded + "\n-----END PRIVATE KEY-----";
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
