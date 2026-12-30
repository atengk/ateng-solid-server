package io.github.atengk.solid;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.core.util.PasswordUtil;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.boot.satoken.defense.LoginFailureLockService;
import io.github.atengk.boot.satoken.model.LoginUser;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.boot.storage.driver.StorageDriver;
import io.github.atengk.boot.storage.guard.StorageGuard;
import io.github.atengk.boot.storage.model.PresignedDownloadRequest;
import io.github.atengk.boot.storage.model.PresignedUrl;
import io.github.atengk.boot.storage.model.StorageObject;
import io.github.atengk.boot.storage.properties.StorageGuardProperties;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.boot.storage.template.StorageTemplate;
import io.github.atengk.boot.web.captcha.properties.CaptchaProperties;
import io.github.atengk.boot.web.captcha.store.CaptchaStore;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.system.entity.SysLoginLog;
import io.github.atengk.solid.system.entity.SysTenant;
import io.github.atengk.solid.system.entity.SysUser;
import io.github.atengk.solid.system.mapper.SysLoginLogMapper;
import io.github.atengk.solid.system.mapper.SysTenantMapper;
import io.github.atengk.solid.system.mapper.SysUserMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.mockito.Mockito;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.util.unit.DataSize;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 图形验证码一次一密（{@code 101001}）、IP 维度防爆破（{@code 101004}）、{@code X-Tenant-Id} 登录头、个人资料唯一性冲突（{@code 102002}）与头像魔数（{@code 100004}）MockMvc 契约测试。
 *
 * @author Ateng
 * @since 2026-11-25
 */
@SpringBootTest(
        classes = {SolidApplication.class, AuthSecurityEdgeMockMvcTest.MockStorageConfig.class},
        properties = {
                "ateng.solid.init.enabled=true",
                "ateng.solid.tenant.enabled=true",
                "ateng.boot.mybatis-plus.tenant.enabled=true",
                "ateng.solid.auth.captcha-enabled=true",
                "ateng.boot.satoken.login-defense.ip-max-retry-count=2",
                "ateng.boot.web.trusted-proxies=127.0.0.1,::1",
                "spring.datasource.url=jdbc:h2:mem:auth_security_edge_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"
        }
)
@ActiveProfiles("test")
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AuthSecurityEdgeMockMvcTest {

    private static final long TENANT_ID = 7001L;
    private static final String ATTACKER_IP = "203.0.113.55";
    private static final byte[] VALID_PNG_BYTES = new byte[]{
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
            0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01
    };

    @TestConfiguration
    static class MockStorageConfig {

        @Bean
        StorageGuard edgeStorageGuard() {
            StorageGuardProperties props = new StorageGuardProperties();
            props.setEnabled(true);
            props.setStrictMagicCheck(true);
            props.setMaxFileSize(DataSize.ofMegabytes(500));
            return new StorageGuard(props);
        }

        @Bean
        @SuppressWarnings("unchecked")
        StorageDriver edgeStorageDriver() {
            StorageDriver driver = Mockito.mock(StorageDriver.class);
            when(driver.upload(anyString(), any(InputStream.class), anyString(), anyLong()))
                    .thenAnswer(inv -> StorageObject.builder().path(inv.getArgument(0)).build());
            when(driver.upload(anyString(), any(InputStream.class), anyString(), anyLong(), nullable(Map.class)))
                    .thenAnswer(inv -> StorageObject.builder().path(inv.getArgument(0)).build());
            when(driver.upload(anyString(), any(InputStream.class), anyString(), anyLong(), nullable(Map.class), anyBoolean()))
                    .thenAnswer(inv -> StorageObject.builder().path(inv.getArgument(0)).build());
            when(driver.uploadIfAbsent(anyString(), any(InputStream.class), anyString(), anyLong(), nullable(Map.class), anyBoolean()))
                    .thenAnswer(inv -> StorageObject.builder().path(inv.getArgument(0)).build());
            when(driver.getPresignedUrl(any(PresignedDownloadRequest.class)))
                    .thenAnswer(inv -> {
                        PresignedDownloadRequest req = inv.getArgument(0);
                        return PresignedUrl.builder()
                                .url("https://mock-s3.local/" + req.getPath() + "?disposition=" + req.getResponseContentDisposition())
                                .build();
                    });
            when(driver.delete(anyString())).thenReturn(true);
            return driver;
        }

        @Bean
        StorageOperations edgeStorageOperations(StorageDriver driver, StorageGuard storageGuard) {
            StorageTemplate template = new StorageTemplate(driver);
            template.setStorageGuard(storageGuard);
            return template;
        }
    }

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private CaptchaStore captchaStore;
    @Autowired
    private CaptchaProperties captchaProperties;
    @Autowired
    private LoginFailureLockService loginFailureLockService;
    @Autowired
    private SysTenantMapper sysTenantMapper;
    @Autowired
    private SysUserMapper sysUserMapper;
    @Autowired
    private SysLoginLogMapper sysLoginLogMapper;

    @BeforeAll
    void setUpFixtures() {
        loginFailureLockService.clearLocalMemory();

        SysTenant tenant = new SysTenant();
        tenant.setId(TENANT_ID);
        tenant.setTenantCode("T7001");
        tenant.setTenantName("边缘安全企业");
        tenant.setAccountCount(-1);
        tenant.setStatus(CommonStatusEnum.NORMAL.getCode());
        sysTenantMapper.insert(tenant);

        TenantContextHolder.runWithTenant(TENANT_ID, () -> {
            insertUser(7101L, "alice_edge", "爱丽丝", "13900007101", "alice.edge@example.com");
            insertUser(7102L, "bob_edge", "鲍勃", "13900007102", "bob.edge@example.com");
        });
    }

    @AfterEach
    void clearContext() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
    }

    private void insertUser(Long id, String username, String nickname, String phone, String email) {
        SysUser user = new SysUser();
        user.setId(id);
        user.setTenantId(TENANT_ID);
        user.setUsername(username);
        user.setNickname(nickname);
        user.setPassword(PasswordUtil.hash("Ateng@Edge1"));
        user.setPhone(phone);
        user.setEmail(email);
        user.setGender("1");
        user.setStatus(CommonStatusEnum.NORMAL.getCode());
        sysUserMapper.insert(user);
    }

    private String issueKnownCaptcha(String code) {
        String key = "edge-cap-" + UUID.randomUUID();
        String prefix = captchaProperties.getKeyPrefix() != null ? captchaProperties.getKeyPrefix() : "captcha:";
        captchaStore.save(prefix + key, code, Duration.ofMinutes(2));
        return key;
    }

    @Test
    @DisplayName("应当生成真图形验证码、校验一次一密 101001 并支持不扣次数的 IP 维度 101004 防爆破熔断")
    void shouldVerifyOneTimeCaptchaAndEnforceIpDimensionLock() throws Exception {
        MvcResult capRes = mockMvc.perform(get("/admin/auth/captcha"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.enabled").value(true))
                .andExpect(jsonPath("$.data.tenantEnabled").value(true))
                .andExpect(jsonPath("$.data.captchaKey").isNotEmpty())
                .andExpect(jsonPath("$.data.imageBase64").isNotEmpty())
                .andExpect(jsonPath("$.data.expireSeconds").isNumber())
                .andReturn();
        String realKey = objectMapper.readTree(capRes.getResponse().getContentAsString())
                .path("data").path("captchaKey").asText();

        // 1. 错验证码返 101001 且不计 IP 失败次数（连续 3 次 > ip-max-retry-count=2 也不可触发 IP 锁）
        for (int i = 0; i < 3; i++) {
            mockMvc.perform(post("/admin/auth/login")
                            .header("X-Forwarded-For", ATTACKER_IP)
                            .header(SolidConstants.TENANT_HEADER_NAME, String.valueOf(TENANT_ID))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "username", "alice_edge",
                                    "password", "Wrong@Pass",
                                    "captchaKey", realKey,
                                    "captchaCode", "ZZZZ"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(101001));
        }
        assertThat(loginFailureLockService.isIpLocked(ATTACKER_IP)).isFalse();

        // 验证码失败审计应当归位到请求解析租户 TENANT_ID 而非固定平台租户 0
        long auditDeadline = System.currentTimeMillis() + Duration.ofSeconds(5).toMillis();
        java.util.List<SysLoginLog> captchaFailLogs = java.util.List.of();
        while (System.currentTimeMillis() < auditDeadline) {
            captchaFailLogs = TenantContextHolder.runWithTenant(TENANT_ID, () -> sysLoginLogMapper.selectList(
                    Wrappers.<SysLoginLog>lambdaQuery()
                            .eq(SysLoginLog::getTenantId, TENANT_ID)
                            .eq(SysLoginLog::getUsername, "alice_edge")
                            .eq(SysLoginLog::getStatus, 1)
            ));
            if (captchaFailLogs.stream().anyMatch(log -> log.getMsg() != null && log.getMsg().contains("验证码"))) {
                break;
            }
            Thread.sleep(50);
        }
        assertThat(captchaFailLogs).anyMatch(log -> log.getMsg() != null && log.getMsg().contains("验证码"));

        // 2. 第 1 次带正确验证码输错密码（ipRetry=1）-> 101002，且原验证码立即原子烧毁不能重放
        String oneTimeKey = issueKnownCaptcha("6688");
        mockMvc.perform(post("/admin/auth/login")
                        .header("X-Forwarded-For", ATTACKER_IP)
                        .header(SolidConstants.TENANT_HEADER_NAME, String.valueOf(TENANT_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", "alice_edge",
                                "password", "Wrong@Pass",
                                "captchaKey", oneTimeKey,
                                "captchaCode", "6688"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(101002));

        mockMvc.perform(post("/admin/auth/login")
                        .header("X-Forwarded-For", ATTACKER_IP)
                        .header(SolidConstants.TENANT_HEADER_NAME, String.valueOf(TENANT_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", "alice_edge",
                                "password", "Ateng@Edge1",
                                "captchaKey", oneTimeKey,
                                "captchaCode", "6688"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(101001));

        // 3. 同一 IP 更换用户名第 2 次输错密码（ipRetry=2 达阈值）-> 触发 IP 维度 101004
        String secondKey = issueKnownCaptcha("7799");
        MvcResult lockRes = mockMvc.perform(post("/admin/auth/login")
                        .header("X-Forwarded-For", ATTACKER_IP)
                        .header(SolidConstants.TENANT_HEADER_NAME, String.valueOf(TENANT_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", "bob_edge",
                                "password", "Wrong@Pass",
                                "captchaKey", secondKey,
                                "captchaCode", "7799"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(101004))
                .andExpect(jsonPath("$.data.lockType").value("IP"))
                .andExpect(jsonPath("$.data.remainSeconds").isNumber())
                .andReturn();
        assertThat(objectMapper.readTree(lockRes.getResponse().getContentAsString())
                .path("data").path("remainSeconds").asLong()).isGreaterThanOrEqualTo(1L);

        // 4. IP 锁定后即使用正确凭据与新验证码登录仍被前置拦截返回 IP 维度 101004
        String thirdKey = issueKnownCaptcha("8800");
        mockMvc.perform(post("/admin/auth/login")
                        .header("X-Forwarded-For", ATTACKER_IP)
                        .header(SolidConstants.TENANT_HEADER_NAME, String.valueOf(TENANT_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", "alice_edge",
                                "password", "Ateng@Edge1",
                                "captchaKey", thirdKey,
                                "captchaCode", "8800"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(101004))
                .andExpect(jsonPath("$.data.lockType").value("IP"));

        loginFailureLockService.unlockIp(ATTACKER_IP);
        loginFailureLockService.clearFailure(String.valueOf(TENANT_ID), "admin", "alice_edge");
        loginFailureLockService.clearFailure(String.valueOf(TENANT_ID), "admin", "bob_edge");
    }

    @Test
    @DisplayName("应当支持 X-Tenant-Id 头登录并校验个人中心手机/邮箱冲突 102002、参数必填与头像魔数 100004")
    void shouldLoginViaTenantHeaderAndValidateProfileConflictsAndAvatarUpload() throws Exception {
        String capKey = issueKnownCaptcha("4321");
        MvcResult loginRes = mockMvc.perform(post("/admin/auth/login")
                        .header(SolidConstants.TENANT_HEADER_NAME, String.valueOf(TENANT_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", "alice_edge",
                                "password", "Ateng@Edge1",
                                "captchaKey", capKey,
                                "captchaCode", "4321"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.tenantId").value(String.valueOf(TENANT_ID)))
                .andExpect(jsonPath("$.data.tenantName").value("边缘安全企业"))
                .andReturn();

        String aliceToken = objectMapper.readTree(loginRes.getResponse().getContentAsString())
                .path("data").path("tokenValue").asText();

        // 1. 缺少必填 gender 或资料字段违反 UserContactAndDictSupport 校验规则应当拦截返回 400/100001
        mockMvc.perform(put("/admin/auth/profile")
                        .header("satoken-admin", aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "nickname", "爱丽丝"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));

        mockMvc.perform(put("/admin/auth/profile")
                        .header("satoken-admin", aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "nickname", " a ",
                                "phone", "13900007101",
                                "email", "alice.edge@example.com",
                                "gender", "1"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(100001));

        mockMvc.perform(put("/admin/auth/profile")
                        .header("satoken-admin", aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "nickname", "爱丽丝",
                                "phone", "invalid-phone",
                                "email", "alice.edge@example.com",
                                "gender", "1"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(100001));

        mockMvc.perform(put("/admin/auth/profile")
                        .header("satoken-admin", aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "nickname", "爱丽丝",
                                "phone", "13900007101",
                                "email", "bad-email",
                                "gender", "1"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(100001));

        mockMvc.perform(put("/admin/auth/profile")
                        .header("satoken-admin", aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "nickname", "爱丽丝",
                                "phone", "13900007101",
                                "email", "alice.edge@example.com",
                                "gender", "9"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(100001));

        // 2. 手机号冲突（占用 bob_edge 手机）与大小写邮箱冲突（占用 bob_edge 邮箱）均应返回 102002
        mockMvc.perform(put("/admin/auth/profile")
                        .header("satoken-admin", aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "nickname", "爱丽丝",
                                "phone", "13900007102",
                                "email", "alice.edge@example.com",
                                "gender", "1"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(102002));

        mockMvc.perform(put("/admin/auth/profile")
                        .header("satoken-admin", aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "nickname", "爱丽丝",
                                "phone", "13900007101",
                                "email", "  BOB.EDGE@EXAMPLE.COM ",
                                "gender", "1"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(102002));

        // 3. 合法修改资料与读回
        mockMvc.perform(put("/admin/auth/profile")
                        .header("satoken-admin", aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "nickname", "爱丽丝-已变更",
                                "phone", "",
                                "email", "ALICE.NEW@EXAMPLE.COM",
                                "gender", "0"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(get("/admin/auth/profile")
                        .header("satoken-admin", aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.nickname").value("爱丽丝-已变更"))
                .andExpect(jsonPath("$.data.phone").isEmpty())
                .andExpect(jsonPath("$.data.email").value("alice.new@example.com"))
                .andExpect(jsonPath("$.data.gender").value("0"));

        LoginUser updatedSessionUser = LoginHelper.getSessionLoginUser(
                LoginHelper.buildCompositeLoginId(String.valueOf(TENANT_ID), "7101"),
                SolidConstants.ADMIN_LOGIN_TYPE
        );
        assertThat(updatedSessionUser).isNotNull();
        assertThat(updatedSessionUser.getUserName()).isEqualTo("爱丽丝-已变更");

        // 4. 头像上传：伪造 PNG 魔数或全局放宽至 500MB 后超 2MB 仍拦截 100004；真实 PNG 成功上传返回 objectPath 与 inline URL
        MockMultipartFile fakePng = new MockMultipartFile(
                "file", "fake.png", "image/png", "not-real-png".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(multipart("/admin/auth/profile/avatar")
                        .file(fakePng)
                        .header("satoken-admin", aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(100004));

        byte[] oversizePng = new byte[2 * 1024 * 1024 + 1024];
        System.arraycopy(VALID_PNG_BYTES, 0, oversizePng, 0, VALID_PNG_BYTES.length);
        MockMultipartFile oversizeAvatar = new MockMultipartFile(
                "file", "oversize.png", "image/png", oversizePng);
        mockMvc.perform(multipart("/admin/auth/profile/avatar")
                        .file(oversizeAvatar)
                        .header("satoken-admin", aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(100004));

        MockMultipartFile validPng = new MockMultipartFile(
                "file", "avatar.png", "image/png", VALID_PNG_BYTES);
        mockMvc.perform(multipart("/admin/auth/profile/avatar")
                        .file(validPng)
                        .header("satoken-admin", aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.objectPath").isString())
                .andExpect(jsonPath("$.data.avatarUrl").isString());

        // 5. 底座 MultipartException 细分拦截（ateng-boot#1178）：非 multipart 请求与缺失分片均映射为 400 而非 500
        mockMvc.perform(post("/admin/auth/profile/avatar")
                        .header("satoken-admin", aliceToken)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"file\":\"not-multipart\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.msg").value("文件上传请求格式不合法或内容解析失败"));

        mockMvc.perform(multipart("/admin/auth/profile/avatar")
                        .header("satoken-admin", aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    @DisplayName("超管跨租户观察态调用个人在线会话端点应当强锁定归属租户 0 且隔离目标租户会话句柄")
    void shouldLockPersonalSessionsToOwnerTenantUnderSuperAdminObservation() throws Exception {
        String superCap = issueKnownCaptcha("5566");
        MvcResult superLoginRes = mockMvc.perform(post("/admin/auth/login")
                        .header(SolidConstants.CLIENT_DEVICE_HEADER_NAME, "DESKTOP")
                        .header(SolidConstants.DEVICE_ID_HEADER_NAME, "edge-super-desk-01")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "tenantCode", "000000",
                                "username", "superadmin",
                                "password", "Ateng@Test2026",
                                "captchaKey", superCap,
                                "captchaCode", "5566"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        String superToken = objectMapper.readTree(superLoginRes.getResponse().getContentAsString())
                .path("data").path("tokenValue").asText();

        String aliceCap = issueKnownCaptcha("7788");
        MvcResult aliceLoginRes = mockMvc.perform(post("/admin/auth/login")
                        .header("X-Tenant-Id", String.valueOf(TENANT_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", "alice_edge",
                                "password", "Ateng@Edge1",
                                "captchaKey", aliceCap,
                                "captchaCode", "7788"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        String aliceToken = objectMapper.readTree(aliceLoginRes.getResponse().getContentAsString())
                .path("data").path("tokenValue").asText();

        try {
            // 超管携带 X-Tenant-Id=7001 观察态访问 /profile/sessions 仍强锁 ownerTenantId=0
            MvcResult observedPersonal = mockMvc.perform(get("/admin/auth/profile/sessions")
                            .header("satoken-admin", superToken)
                            .header("X-Tenant-Id", String.valueOf(TENANT_ID)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            JsonNode records = objectMapper.readTree(observedPersonal.getResponse().getContentAsString()).path("data");
            assertThat(records.isArray()).isTrue();
            assertThat(records.size()).isGreaterThanOrEqualTo(1);
            for (JsonNode item : records) {
                assertThat(item.path("tenantId").asText()).isEqualTo("0");
                assertThat(item.path("username").asText()).isEqualTo("superadmin");
            }

            // 即使从租户 7001 在线会话列表中拿到 alice 的句柄，也不能通过 /profile/sessions/{sessionId} 下线
            MvcResult tenantOnline = mockMvc.perform(get("/admin/auth/online/page")
                            .header("satoken-admin", superToken)
                            .header("X-Tenant-Id", String.valueOf(TENANT_ID))
                            .param("username", "alice_edge"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            String aliceTenantHandle = objectMapper.readTree(tenantOnline.getResponse().getContentAsString())
                    .path("data").path("records").get(0).path("sessionId").asText();
            mockMvc.perform(delete("/admin/auth/profile/sessions/{sessionId}", aliceTenantHandle)
                            .header("satoken-admin", superToken)
                            .header("X-Tenant-Id", String.valueOf(TENANT_ID)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400));
        } finally {
            mockMvc.perform(post("/admin/auth/logout").header("satoken-admin", superToken));
            mockMvc.perform(post("/admin/auth/logout").header("satoken-admin", aliceToken));
        }
    }
}
