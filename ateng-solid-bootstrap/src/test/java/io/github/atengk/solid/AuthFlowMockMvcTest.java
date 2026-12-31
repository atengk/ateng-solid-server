package io.github.atengk.solid;

import cn.dev33.satoken.stp.StpLogic;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.boot.core.util.PasswordUtil;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.boot.satoken.defense.LoginFailureLockService;
import io.github.atengk.boot.satoken.model.LoginUser;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.auth.result.AuthResultCode;
import io.github.atengk.solid.auth.security.OpaqueSessionHandleCodec;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.spi.auth.AuthLogoutReasons;
import io.github.atengk.solid.common.spi.auth.AuthPostLogoutHook;
import io.github.atengk.solid.system.entity.SysDept;
import io.github.atengk.solid.system.entity.SysLoginLog;
import io.github.atengk.solid.system.entity.SysOperLog;
import io.github.atengk.solid.system.entity.SysRole;
import io.github.atengk.solid.system.entity.SysRoleMenu;
import io.github.atengk.solid.system.entity.SysUser;
import io.github.atengk.solid.system.entity.SysUserRole;
import io.github.atengk.solid.system.mapper.SysDeptMapper;
import io.github.atengk.solid.system.mapper.SysLoginLogMapper;
import io.github.atengk.solid.system.mapper.SysOperLogMapper;
import io.github.atengk.solid.system.mapper.SysRoleMapper;
import io.github.atengk.solid.system.mapper.SysRoleMenuMapper;
import io.github.atengk.solid.system.mapper.SysUserMapper;
import io.github.atengk.solid.system.mapper.SysUserRoleMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 管理端认证中心（{@code /admin/auth/**}）、账号防爆破 {@code 101004} 透传、不透明会话句柄、改密注销与审计事件 Layer 3 MockMvc 集成测试。
 *
 * @author Ateng
 * @since 2026-11-25
 */
@SpringBootTest(
        classes = SolidApplication.class,
        properties = {
                "ateng.solid.init.enabled=true",
                "ateng.solid.tenant.enabled=false",
                "ateng.solid.auth.captcha-enabled=false",
                "ateng.boot.web.trusted-proxies=127.0.0.1,::1",
                "spring.datasource.url=jdbc:h2:mem:auth_flow_mockmvc_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"
        }
)
@ActiveProfiles("test")
@Import(AuthFlowMockMvcTest.RecordingPostLogoutHookConfig.class)
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AuthFlowMockMvcTest {

    private static final long DEPT_IT_ID = 4100L;
    private static final long ROLE_VIEWER_ID = 4201L;
    private static final long USER_VIEWER_ID = 4301L;
    private static final long USER_TARGET_ID = 4302L;
    private static final long USER_BRUTE_ID = 4303L;

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private LoginFailureLockService loginFailureLockService;
    @Autowired
    private OpaqueSessionHandleCodec opaqueSessionHandleCodec;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private SysDeptMapper sysDeptMapper;
    @Autowired
    private SysRoleMapper sysRoleMapper;
    @Autowired
    private SysRoleMenuMapper sysRoleMenuMapper;
    @Autowired
    private SysUserMapper sysUserMapper;
    @Autowired
    private SysUserRoleMapper sysUserRoleMapper;
    @Autowired
    private SysLoginLogMapper sysLoginLogMapper;
    @Autowired
    private SysOperLogMapper sysOperLogMapper;
    @Autowired
    private RecordingPostLogoutHook recordingPostLogoutHook;

    private String superAdminToken;

    @BeforeAll
    void setUpFixtures() {
        loginFailureLockService.clearLocalMemory();

        TenantContextHolder.runWithTenant(SolidConstants.PLATFORM_TENANT_ID, () -> {
            SysDept dept = new SysDept();
            dept.setId(DEPT_IT_ID);
            dept.setTenantId(SolidConstants.PLATFORM_TENANT_ID);
            dept.setParentId(SolidConstants.DEFAULT_ROOT_DEPT_ID);
            dept.setAncestors("0,100");
            dept.setDeptName("研发中心");
            dept.setSort(1);
            dept.setStatus(CommonStatusEnum.NORMAL.getCode());
            sysDeptMapper.insert(dept);

            SysRole viewerRole = new SysRole();
            viewerRole.setId(ROLE_VIEWER_ID);
            viewerRole.setTenantId(SolidConstants.PLATFORM_TENANT_ID);
            viewerRole.setRoleName("只读访客");
            viewerRole.setRoleKey("viewer");
            viewerRole.setDataScope(5);
            viewerRole.setMenuCheckStrictly(1);
            viewerRole.setDeptCheckStrictly(0);
            viewerRole.setSort(2);
            viewerRole.setStatus(CommonStatusEnum.NORMAL.getCode());
            sysRoleMapper.insert(viewerRole);

            for (Long menuId : List.of(1000L, 1100L, 1101L)) {
                SysRoleMenu rm = new SysRoleMenu();
                rm.setTenantId(SolidConstants.PLATFORM_TENANT_ID);
                rm.setRoleId(ROLE_VIEWER_ID);
                rm.setMenuId(menuId);
                sysRoleMenuMapper.insert(rm);
            }

            insertUser(USER_VIEWER_ID, "viewer_user", "只读用户", "Ateng@Viewer1");
            insertUser(USER_TARGET_ID, "kick_target", "被踢会话测试员", "Ateng@Target1");
            insertUser(USER_BRUTE_ID, "brute_force_user", "防爆破测试员", "Ateng@Brute1");
        });
    }

    @AfterEach
    void clearContext() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
    }

    private void insertUser(Long userId, String username, String nickname, String rawPassword) {
        SysUser user = new SysUser();
        user.setId(userId);
        user.setTenantId(SolidConstants.PLATFORM_TENANT_ID);
        user.setDeptId(DEPT_IT_ID);
        user.setUsername(username);
        user.setNickname(nickname);
        user.setPassword(PasswordUtil.hash(rawPassword));
        user.setGender("2");
        user.setStatus(CommonStatusEnum.NORMAL.getCode());
        sysUserMapper.insert(user);

        SysUserRole ur = new SysUserRole();
        ur.setTenantId(SolidConstants.PLATFORM_TENANT_ID);
        ur.setUserId(userId);
        ur.setRoleId(ROLE_VIEWER_ID);
        sysUserRoleMapper.insert(ur);
    }

    @Test
    @Order(1)
    @DisplayName("匿名端点应当放行，未登录访问受保护端点应当返回 401")
    void shouldAllowAnonymousCaptchaAndRejectUnauthenticatedRequests() throws Exception {
        mockMvc.perform(get("/admin/auth/captcha"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.enabled").value(false))
                .andExpect(jsonPath("$.data.tenantEnabled").value(false))
                .andExpect(jsonPath("$.data.captchaKey").value(""))
                .andExpect(jsonPath("$.data.imageBase64").value(""))
                .andExpect(jsonPath("$.data.expireSeconds").value(0));

        mockMvc.perform(get("/admin/auth/login-config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.tenantEnabled").value(false))
                .andExpect(jsonPath("$.data.captchaEnabled").value(false))
                .andExpect(jsonPath("$.data.enabledGrantTypes.length()").value(1))
                .andExpect(jsonPath("$.data.enabledGrantTypes[0]").value("password"))
                .andExpect(jsonPath("$.data.loginExtensions").isArray())
                .andExpect(jsonPath("$.data.loginExtensions.length()").value(0));

        for (String path : List.of("/admin/auth/info", "/admin/auth/routes", "/admin/auth/online/page")) {
            mockMvc.perform(get(path))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(401));
        }
    }

    @Test
    @Order(2)
    @DisplayName("超管应当以首启凭据登录签发 satoken-admin，/info 返回 passwordNeedsChange=true 且 /routes 过滤多租户菜单")
    void shouldLoginSuperAdminAndReturnProfileInfoAndFilteredRoutes() throws Exception {
        MvcResult loginResult = mockMvc.perform(post("/admin/auth/login")
                        .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/131.0.0.0")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", "superadmin",
                                "password", "Ateng@Test2026"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.tokenName").value("satoken-admin"))
                .andExpect(jsonPath("$.data.tokenValue").isString())
                .andExpect(jsonPath("$.data.expireIn").isNumber())
                .andExpect(jsonPath("$.data.tenantId").value("0"))
                .andExpect(jsonPath("$.data.tenantName").value("平台默认租户"))
                .andReturn();

        superAdminToken = objectMapper.readTree(loginResult.getResponse().getContentAsString())
                .path("data").path("tokenValue").asText();
        assertThat(superAdminToken).isNotBlank();

        mockMvc.perform(get("/admin/auth/info")
                        .header("satoken-admin", superAdminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.userId").isString())
                .andExpect(jsonPath("$.data.tenantId").value("0"))
                .andExpect(jsonPath("$.data.tenantEnabled").value(false))
                .andExpect(jsonPath("$.data.username").value("superadmin"))
                .andExpect(jsonPath("$.data.passwordNeedsChange").value(true))
                .andExpect(jsonPath("$.data.roles[0]").value("super_admin"))
                .andExpect(jsonPath("$.data.permissions[0]").value("*:*:*"))
                .andExpect(jsonPath("$.data.enabledExtensions").isArray())
                .andExpect(jsonPath("$.data.enabledExtensions.length()").value(0));

        MvcResult routesResult = mockMvc.perform(get("/admin/auth/routes")
                        .header("satoken-admin", superAdminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();

        List<String> routeIds = objectMapper.readTree(routesResult.getResponse().getContentAsString())
                .path("data").findValuesAsText("id");
        assertThat(routeIds).contains("1000", "2000", "4000").doesNotContain("3000", "1101");
    }

    @Test
    @Order(3)
    @DisplayName("账号防爆破达阈值应当返回 code=101004 且 Result.data 透传 LoginLockDetailVO")
    void shouldReturnStructured101004AccountCountdownOnBruteForceThreshold() throws Exception {
        mockMvc.perform(post("/admin/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", "non_existent_user_123",
                                "password", "Wrong@123"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(101002));

        for (int i = 0; i < 4; i++) {
            mockMvc.perform(post("/admin/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "username", "brute_force_user",
                                    "password", "Wrong@Pass"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(101002));
        }

        MvcResult lockResult = mockMvc.perform(post("/admin/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", "brute_force_user",
                                "password", "Wrong@Pass"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(101004))
                .andExpect(jsonPath("$.data.lockType").value("ACCOUNT"))
                .andExpect(jsonPath("$.data.remainSeconds").isNumber())
                .andReturn();
        assertThat(objectMapper.readTree(lockResult.getResponse().getContentAsString())
                .path("data").path("remainSeconds").asLong()).isGreaterThanOrEqualTo(1L);

        mockMvc.perform(post("/admin/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", "brute_force_user",
                                "password", "Ateng@Brute1"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(101004))
                .andExpect(jsonPath("$.data.lockType").value("ACCOUNT"));

        loginFailureLockService.clearFailure("0", SolidConstants.ADMIN_LOGIN_TYPE, "brute_force_user");
        loginFailureLockService.clearLocalMemory();
    }

    @Test
    @Order(4)
    @DisplayName("在线会话应当屏蔽原始 Token、拦截越权/自踢 101007/伪造句柄 400 并支持强退另一会话")
    void shouldProtectOnlineSessionsAndSupportOpaqueHandleKickout() throws Exception {
        String viewerToken = loginAndGetToken("viewer_user", "Ateng@Viewer1");
        try {
            mockMvc.perform(get("/admin/auth/online/page")
                            .header("satoken-admin", viewerToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(403));

            String targetToken = loginAndGetToken("kick_target", "Ateng@Target1");
            MvcResult pageResult = mockMvc.perform(get("/admin/auth/online/page")
                            .header("satoken-admin", superAdminToken)
                            .param("current", "1")
                            .param("size", "20"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();

            String rawJson = pageResult.getResponse().getContentAsString();
            assertThat(rawJson).doesNotContain(superAdminToken).doesNotContain(targetToken).doesNotContain(viewerToken);

            JsonNode records = objectMapper.readTree(rawJson).path("data").path("records");
            String selfSessionId = null;
            String targetSessionId = null;
            for (JsonNode item : records) {
                assertThat(item.path("userId").isTextual()).isTrue();
                assertThat(item.path("tenantId").isTextual()).isTrue();
                assertThat(item.path("tokenTimeout").isNumber()).isTrue();
                assertThat(item.path("tokenMask").asText()).contains("****");
                if (item.path("currentSession").asBoolean()) {
                    selfSessionId = item.path("sessionId").asText();
                } else if ("kick_target".equals(item.path("username").asText())) {
                    targetSessionId = item.path("sessionId").asText();
                }
            }
            assertThat(selfSessionId).isNotBlank();
            assertThat(targetSessionId).isNotBlank();

            mockMvc.perform(delete("/admin/auth/online/{sessionId}", selfSessionId)
                            .header("satoken-admin", superAdminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(101007));

            mockMvc.perform(delete("/admin/auth/online/{sessionId}", "forged_invalid_handle_xyz")
                            .header("satoken-admin", superAdminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400));

            mockMvc.perform(delete("/admin/auth/online/{sessionId}", targetSessionId)
                            .header("satoken-admin", superAdminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            mockMvc.perform(get("/admin/auth/info")
                            .header("satoken-admin", targetToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(401));

            mockMvc.perform(delete("/admin/auth/online/{sessionId}", targetSessionId)
                            .header("satoken-admin", superAdminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            awaitKickoutOperateLog(targetSessionId);
        } finally {
            mockMvc.perform(post("/admin/auth/logout").header("satoken-admin", viewerToken));
        }
    }

    @Test
    @Order(5)
    @DisplayName("改密后原 Token 应当立即 401 且 pwd_update_time 非空，注销与全链路登录审计均落库")
    void shouldInvalidateAllTokensOnPasswordChangeAndPersistAuditLogs() throws Exception {
        mockMvc.perform(put("/admin/auth/password")
                        .header("satoken-admin", superAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "oldPassword", "WrongOld@1",
                                "newPassword", "Ateng@New2026"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(101006));

        mockMvc.perform(put("/admin/auth/password")
                        .header("satoken-admin", superAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "oldPassword", "Ateng@Test2026",
                                "newPassword", "123456"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(100001));

        mockMvc.perform(put("/admin/auth/password")
                        .header("satoken-admin", superAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "oldPassword", "Ateng@Test2026",
                                "newPassword", "Ateng@Test2026"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(100001));

        mockMvc.perform(put("/admin/auth/password")
                        .header("satoken-admin", superAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "oldPassword", "Ateng@Test2026",
                                "newPassword", "Ateng@New2026"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(get("/admin/auth/info")
                        .header("satoken-admin", superAdminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));

        Object pwdUpdateTime = jdbcTemplate.queryForObject(
                "SELECT pwd_update_time FROM sys_user WHERE tenant_id = 0 AND username = 'superadmin' AND deleted = 0",
                Object.class
        );
        assertThat(pwdUpdateTime).isNotNull();

        MvcResult loginResult2 = mockMvc.perform(post("/admin/auth/login")
                        .header("X-Forwarded-For", "198.51.100.88")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", "superadmin",
                                "password", "Ateng@New2026"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        String newToken = objectMapper.readTree(loginResult2.getResponse().getContentAsString())
                .path("data").path("tokenValue").asText();
        mockMvc.perform(get("/admin/auth/info")
                        .header("satoken-admin", newToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.passwordNeedsChange").value(false));

        awaitSuperAdminLoginIp("198.51.100.88");

        mockMvc.perform(post("/admin/auth/logout")
                        .header("X-Forwarded-For", "198.51.100.99")
                        .header("satoken-admin", newToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(get("/admin/auth/info")
                        .header("satoken-admin", newToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));

        awaitLoginAuditLogs();
        String loginIpAfterLogout = jdbcTemplate.queryForObject(
                "SELECT login_ip FROM sys_user WHERE tenant_id = 0 AND username = 'superadmin' AND deleted = 0",
                String.class
        );
        assertThat(loginIpAfterLogout).isEqualTo("198.51.100.88");
    }

    @Test
    @Order(6)
    @DisplayName("is-share=false 时同账号多端登录应签发独立令牌支持单端登出/强退，且在线分页超大页码应安全返回空分页")
    void shouldIssueIndependentSessionTokensAndGuardOnlinePageOverflow() throws Exception {
        String viewerTokenA = loginAndGetToken("viewer_user", "Ateng@Viewer1");
        String viewerTokenB = loginAndGetToken("viewer_user", "Ateng@Viewer1");
        assertThat(viewerTokenA).isNotBlank().isNotEqualTo(viewerTokenB);

        String adminTokenA = loginAndGetToken("superadmin", "Ateng@New2026");
        String adminTokenB = loginAndGetToken("superadmin", "Ateng@New2026");
        assertThat(adminTokenA).isNotBlank().isNotEqualTo(adminTokenB);

        try {
            // 1. 单端登出 viewerTokenA，同账号另一端 viewerTokenB 仍保持有效
            mockMvc.perform(post("/admin/auth/logout")
                            .header("satoken-admin", viewerTokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            mockMvc.perform(get("/admin/auth/info")
                            .header("satoken-admin", viewerTokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(401));
            mockMvc.perform(get("/admin/auth/info")
                            .header("satoken-admin", viewerTokenB))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            // 2. 在线会话列表中同账号双端会话独立可见，adminTokenA 强退 adminTokenB 不触发自杀保护 101007
            MvcResult listRes = mockMvc.perform(get("/admin/auth/online/page")
                            .header("satoken-admin", adminTokenA)
                            .param("username", "superadmin")
                            .param("current", "1")
                            .param("size", "100"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            JsonNode records = objectMapper.readTree(listRes.getResponse().getContentAsString())
                    .path("data").path("records");
            String expectedOtherMask = opaqueSessionHandleCodec.maskToken(adminTokenB);
            String otherAdminSessionId = null;
            for (JsonNode item : records) {
                if (!item.path("currentSession").asBoolean()
                        && expectedOtherMask.equals(item.path("tokenMask").asText())) {
                    otherAdminSessionId = item.path("sessionId").asText();
                    break;
                }
            }
            assertThat(otherAdminSessionId).isNotBlank();

            mockMvc.perform(delete("/admin/auth/online/{sessionId}", otherAdminSessionId)
                            .header("satoken-admin", adminTokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            mockMvc.perform(get("/admin/auth/info")
                            .header("satoken-admin", adminTokenB))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(401));
            mockMvc.perform(get("/admin/auth/info")
                            .header("satoken-admin", adminTokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            // 3. 超出 Integer.MAX_VALUE 或超出最大扫描窗口的页码应当安全返回空记录分页且保持请求页码
            long overflowCurrent = (long) Integer.MAX_VALUE + 1L;
            mockMvc.perform(get("/admin/auth/online/page")
                            .header("satoken-admin", adminTokenA)
                            .param("current", String.valueOf(overflowCurrent))
                            .param("size", "100"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.records").isEmpty())
                    .andExpect(jsonPath("$.data.current").value(overflowCurrent));

            mockMvc.perform(get("/admin/auth/online/page")
                            .header("satoken-admin", adminTokenA)
                            .param("current", "21")
                            .param("size", "100"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.records").isEmpty())
                    .andExpect(jsonPath("$.data.current").value(21));
        } finally {
            mockMvc.perform(post("/admin/auth/logout").header("satoken-admin", viewerTokenB));
            mockMvc.perform(post("/admin/auth/logout").header("satoken-admin", adminTokenA));
        }
    }

    @Test
    @Order(7)
    @DisplayName("低迭代历史 PBKDF2 口令登录成功后应当平滑升级至默认高强度迭代次数且不改动 pwd_update_time")
    void shouldUpgradeLegacyLowIterationHashWithoutTouchingPwdUpdateTime() throws Exception {
        String legacyHash = PasswordUtil.hash("Ateng@Viewer1", 10_000);
        LocalDateTime fixedPwdUpdateTime = LocalDateTime.of(2026, 1, 1, 8, 0, 0);
        jdbcTemplate.update(
                "UPDATE sys_user SET password = ?, pwd_update_time = ? WHERE id = ? AND tenant_id = 0",
                legacyHash, Timestamp.valueOf(fixedPwdUpdateTime), USER_VIEWER_ID
        );

        String token = loginAndGetToken("viewer_user", "Ateng@Viewer1");
        try {
            String upgradedHash = jdbcTemplate.queryForObject(
                    "SELECT password FROM sys_user WHERE id = ? AND tenant_id = 0",
                    String.class,
                    USER_VIEWER_ID
            );
            Timestamp currentPwdUpdateTime = jdbcTemplate.queryForObject(
                    "SELECT pwd_update_time FROM sys_user WHERE id = ? AND tenant_id = 0",
                    Timestamp.class,
                    USER_VIEWER_ID
            );
            assertThat(upgradedHash).startsWith("$pbkdf2-sha256$" + PasswordUtil.DEFAULT_ITERATIONS + "$");
            assertThat(PasswordUtil.needsUpgrade(upgradedHash)).isFalse();
            assertThat(PasswordUtil.matches("Ateng@Viewer1", upgradedHash)).isTrue();
            assertThat(currentPwdUpdateTime).isNotNull();
            assertThat(currentPwdUpdateTime.toLocalDateTime()).isEqualTo(fixedPwdUpdateTime);
        } finally {
            mockMvc.perform(post("/admin/auth/logout").header("satoken-admin", token));
        }
    }

    @Test
    @Order(8)
    @DisplayName("多设备 Fail-Closed 校验、DESKTOP 长会话、在线终端筛选、个人会话自管与末会话/改密登出钩子闭环")
    void shouldEnforceMultiDeviceLoginDesktopLongSessionPersonalSessionsAndLogoutHooks() throws Exception {
        // 1. 多设备请求头 Fail-Closed 校验
        mockMvc.perform(post("/admin/auth/login")
                        .header(SolidConstants.CLIENT_DEVICE_HEADER_NAME, "MOBILE")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", "viewer_user",
                                "password", "Ateng@Viewer1"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));

        mockMvc.perform(post("/admin/auth/login")
                        .header(SolidConstants.CLIENT_DEVICE_HEADER_NAME, "DESKTOP")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", "viewer_user",
                                "password", "Ateng@Viewer1"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));

        mockMvc.perform(post("/admin/auth/login")
                        .header(SolidConstants.CLIENT_DEVICE_HEADER_NAME, "DESKTOP")
                        .header(SolidConstants.DEVICE_ID_HEADER_NAME, "short")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", "viewer_user",
                                "password", "Ateng@Viewer1"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));

        mockMvc.perform(post("/admin/auth/login")
                        .header(SolidConstants.CLIENT_DEVICE_HEADER_NAME, "WEB")
                        .header(SolidConstants.DEVICE_ID_HEADER_NAME, "bad id!")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", "viewer_user",
                                "password", "Ateng@Viewer1"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));

        // 2. viewer_user 同时登录 WEB 与 DESKTOP，验证 DESKTOP 7d 长会话与设备指纹落入会话
        String webToken = loginAndGetToken("viewer_user", "Ateng@Viewer1");
        MvcResult desktopLoginRes = mockMvc.perform(post("/admin/auth/login")
                        .header(SolidConstants.CLIENT_DEVICE_HEADER_NAME, "DESKTOP")
                        .header(SolidConstants.DEVICE_ID_HEADER_NAME, "desktop-win-0001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", "viewer_user",
                                "password", "Ateng@Viewer1"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        JsonNode desktopData = objectMapper.readTree(desktopLoginRes.getResponse().getContentAsString()).path("data");
        String desktopToken = desktopData.path("tokenValue").asText();
        assertThat(desktopToken).isNotBlank().isNotEqualTo(webToken);
        assertThat(desktopData.path("expireIn").asLong()).isGreaterThan(86400L);

        String adminToken = loginAndGetToken("superadmin", "Ateng@New2026");
        try {
            // 3. 在线会话分页支持 loginDevice / deviceId 精确筛选并回显 deviceId，非法 loginDevice 返回 400
            mockMvc.perform(get("/admin/auth/online/page")
                            .header("satoken-admin", adminToken)
                            .param("loginDevice", "MOBILE"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400));

            MvcResult filteredOnline = mockMvc.perform(get("/admin/auth/online/page")
                            .header("satoken-admin", adminToken)
                            .param("loginDevice", "DESKTOP")
                            .param("deviceId", "desktop-win-0001")
                            .param("current", "1")
                            .param("size", "20"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.records.length()").value(1))
                    .andExpect(jsonPath("$.data.records[0].username").value("viewer_user"))
                    .andExpect(jsonPath("$.data.records[0].loginDevice").value("DESKTOP"))
                    .andExpect(jsonPath("$.data.records[0].deviceId").value("desktop-win-0001"))
                    .andReturn();
            assertThat(filteredOnline.getResponse().getContentAsString()).doesNotContain(desktopToken);

            // 4. 个人在线会话自管：列出本人双端、禁踢自身 101007、禁越权踢他人 403
            MvcResult mySessionsRes = mockMvc.perform(get("/admin/auth/profile/sessions")
                            .header("satoken-admin", desktopToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            String mySessionsJson = mySessionsRes.getResponse().getContentAsString();
            assertThat(mySessionsJson).doesNotContain(desktopToken).doesNotContain(webToken);

            JsonNode mySessions = objectMapper.readTree(mySessionsJson).path("data");
            assertThat(mySessions.size()).isEqualTo(2);
            String selfDeskSessionId = null;
            String otherWebSessionId = null;
            for (JsonNode item : mySessions) {
                if (item.path("currentSession").asBoolean()) {
                    selfDeskSessionId = item.path("sessionId").asText();
                    assertThat(item.path("loginDevice").asText()).isEqualTo("DESKTOP");
                    assertThat(item.path("deviceId").asText()).isEqualTo("desktop-win-0001");
                } else {
                    otherWebSessionId = item.path("sessionId").asText();
                    assertThat(item.path("loginDevice").asText()).isEqualTo("WEB");
                }
            }
            assertThat(selfDeskSessionId).isNotBlank();
            assertThat(otherWebSessionId).isNotBlank();

            mockMvc.perform(delete("/admin/auth/profile/sessions/{sessionId}", selfDeskSessionId)
                            .header("satoken-admin", desktopToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(AuthResultCode.CANNOT_KICKOUT_SELF.getCode()));

            String forgedAdminHandle = opaqueSessionHandleCodec.encode(
                    SolidConstants.ADMIN_LOGIN_TYPE, "0", adminToken
            );
            mockMvc.perform(delete("/admin/auth/profile/sessions/{sessionId}", forgedAdminHandle)
                            .header("satoken-admin", desktopToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(403));

            // 5. 踢出本人 WEB 会话时因 DESKTOP 仍活跃不应触发 AuthPostLogoutHook；退出最后 DESKTOP 会话才触发
            recordingPostLogoutHook.clear();
            mockMvc.perform(delete("/admin/auth/profile/sessions/{sessionId}", otherWebSessionId)
                            .header("satoken-admin", desktopToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            mockMvc.perform(get("/admin/auth/info").header("satoken-admin", webToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(401));
            mockMvc.perform(get("/admin/auth/info").header("satoken-admin", desktopToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            assertThat(recordingPostLogoutHook.events()).isEmpty();
            awaitPersonalSessionKickoutOperateLog(otherWebSessionId);

            mockMvc.perform(post("/admin/auth/logout").header("satoken-admin", desktopToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            assertThat(recordingPostLogoutHook.events())
                    .containsExactly("0:" + USER_VIEWER_ID + ":" + AuthLogoutReasons.USER_LOGOUT);

            // 6. 个人自助改密应全端强退并无条件触发 AuthPostLogoutHook(..., PASSWORD_RESET)
            String viewerWeb2 = loginAndGetToken("viewer_user", "Ateng@Viewer1");
            MvcResult viewerDesk2Res = mockMvc.perform(post("/admin/auth/login")
                            .header(SolidConstants.CLIENT_DEVICE_HEADER_NAME, "DESKTOP")
                            .header(SolidConstants.DEVICE_ID_HEADER_NAME, "desktop-win-0002")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "username", "viewer_user",
                                    "password", "Ateng@Viewer1"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            String viewerDesk2 = objectMapper.readTree(viewerDesk2Res.getResponse().getContentAsString())
                    .path("data").path("tokenValue").asText();

            recordingPostLogoutHook.clear();
            mockMvc.perform(put("/admin/auth/password")
                            .header("satoken-admin", viewerWeb2)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "oldPassword", "Ateng@Viewer1",
                                    "newPassword", "Ateng@Viewer2"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            assertThat(recordingPostLogoutHook.events())
                    .containsExactly("0:" + USER_VIEWER_ID + ":" + AuthLogoutReasons.PASSWORD_RESET);
            mockMvc.perform(get("/admin/auth/info").header("satoken-admin", viewerDesk2))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(401));
        } finally {
            mockMvc.perform(post("/admin/auth/logout").header("satoken-admin", adminToken));
            jdbcTemplate.update(
                    "UPDATE sys_user SET password = ? WHERE id = ? AND tenant_id = 0",
                    PasswordUtil.hash("Ateng@Viewer1"), USER_VIEWER_ID
            );
        }
    }

    @Test
    @Order(99)
    @DisplayName("关闭多租户模式降级运行时，携带非 0 租户历史会话令牌应当强制注销并拒绝（101005 -> 401）")
    void shouldLogoutAndRejectNonPlatformSessionWhenMultiTenantIsDisabled() throws Exception {
        StpLogic stpLogic = LoginHelper.getStpLogic(SolidConstants.ADMIN_LOGIN_TYPE);
        String staleCompositeId = LoginHelper.buildCompositeLoginId("5001", "99999");
        String staleToken = stpLogic.createLoginSession(staleCompositeId);
        LoginUser staleUser = LoginUser.builder()
                .userId("99999")
                .userAccount("stale_tenant_user")
                .userName("残留租户用户")
                .userType(SolidConstants.ADMIN_LOGIN_TYPE)
                .tenantId("5001")
                .build();
        stpLogic.getSessionByLoginId(staleCompositeId).set("login_user", JsonUtil.toJsonString(staleUser));

        mockMvc.perform(get("/admin/auth/info")
                        .header("satoken-admin", staleToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(AuthResultCode.TENANT_UNAVAILABLE.getCode()));

        mockMvc.perform(get("/admin/auth/info")
                        .header("satoken-admin", staleToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));
    }

    private String loginAndGetToken(String username, String password) throws Exception {
        MvcResult res = mockMvc.perform(post("/admin/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", username,
                                "password", password
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString())
                .path("data").path("tokenValue").asText();
    }

    private void awaitSuperAdminLoginIp(String expectedIp) throws InterruptedException {
        long deadline = System.currentTimeMillis() + Duration.ofSeconds(5).toMillis();
        String actualIp = null;
        while (System.currentTimeMillis() < deadline) {
            actualIp = jdbcTemplate.queryForObject(
                    "SELECT login_ip FROM sys_user WHERE tenant_id = 0 AND username = 'superadmin' AND deleted = 0",
                    String.class
            );
            if (expectedIp.equals(actualIp)) {
                return;
            }
            Thread.sleep(50);
        }
        assertThat(actualIp).isEqualTo(expectedIp);
    }

    private void awaitLoginAuditLogs() throws InterruptedException {
        long deadline = System.currentTimeMillis() + Duration.ofSeconds(5).toMillis();
        List<SysLoginLog> logs = List.of();
        while (System.currentTimeMillis() < deadline) {
            logs = sysLoginLogMapper.selectList(Wrappers.lambdaQuery());
            boolean hasSuccess = logs.stream().anyMatch(log -> Integer.valueOf(0).equals(log.getStatus())
                    && "登录成功".equals(log.getMsg()));
            boolean hasFailure = logs.stream().anyMatch(log -> Integer.valueOf(1).equals(log.getStatus()));
            boolean hasLogout = logs.stream().anyMatch(log -> "退出登录成功".equals(log.getMsg()));
            if (hasSuccess && hasFailure && hasLogout) {
                return;
            }
            Thread.sleep(50);
        }
        assertThat(logs).extracting(SysLoginLog::getMsg).contains("登录成功", "退出登录成功");
    }

    private void awaitKickoutOperateLog(String sensitiveSessionId) throws InterruptedException {
        long deadline = System.currentTimeMillis() + Duration.ofSeconds(5).toMillis();
        List<SysOperLog> logs = List.of();
        while (System.currentTimeMillis() < deadline) {
            logs = sysOperLogMapper.selectList(Wrappers.<SysOperLog>lambdaQuery()
                    .eq(SysOperLog::getModule, "在线会话")
                    .orderByDesc(SysOperLog::getId));
            if (logs != null && !logs.isEmpty()) {
                SysOperLog latest = logs.get(0);
                assertThat(latest.getRequestUrl()).isEqualTo("/admin/auth/online/{sessionId}");
                assertThat(latest.getRequestUrl()).doesNotContain(sensitiveSessionId);
                assertThat(latest.getRequestParams()).contains("[EXCLUDED]").doesNotContain(sensitiveSessionId);
                return;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("等待强退在线会话操作审计落库超时");
    }

    private void awaitPersonalSessionKickoutOperateLog(String sensitiveSessionId) throws InterruptedException {
        long deadline = System.currentTimeMillis() + Duration.ofSeconds(5).toMillis();
        while (System.currentTimeMillis() < deadline) {
            List<SysOperLog> logs = sysOperLogMapper.selectList(Wrappers.<SysOperLog>lambdaQuery()
                    .eq(SysOperLog::getModule, "个人中心")
                    .eq(SysOperLog::getDescription, "下线个人在线会话")
                    .orderByDesc(SysOperLog::getId));
            if (logs != null && !logs.isEmpty()) {
                SysOperLog latest = logs.get(0);
                assertThat(latest.getRequestUrl()).isEqualTo("/admin/auth/profile/sessions/{sessionId}");
                assertThat(latest.getRequestUrl()).doesNotContain(sensitiveSessionId);
                assertThat(latest.getRequestParams()).contains("[EXCLUDED]").doesNotContain(sensitiveSessionId);
                return;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("等待个人在线会话下线操作审计落库超时");
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class RecordingPostLogoutHookConfig {

        @Bean
        RecordingPostLogoutHook recordingPostLogoutHook() {
            return new RecordingPostLogoutHook();
        }
    }

    static final class RecordingPostLogoutHook implements AuthPostLogoutHook {

        private final CopyOnWriteArrayList<String> recorded = new CopyOnWriteArrayList<>();

        @Override
        public void afterLogout(Long ownerTenantId, Long userId, String reason) {
            recorded.add(ownerTenantId + ":" + userId + ":" + reason);
        }

        List<String> events() {
            return List.copyOf(recorded);
        }

        void clear() {
            recorded.clear();
        }
    }
}
