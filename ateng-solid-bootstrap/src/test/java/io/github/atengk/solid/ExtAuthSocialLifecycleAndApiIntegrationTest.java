package io.github.atengk.solid;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.core.util.PasswordUtil;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.boot.social.http.RestClientSocialHttpClient;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.auth.social.auth.service.ExtAuthSocialService;
import io.github.atengk.solid.ext.auth.social.auth.store.SocialTicketStore;
import io.github.atengk.solid.ext.auth.social.storage.entity.ExtUserSocial;
import io.github.atengk.solid.ext.auth.social.storage.mapper.ExtUserSocialMapper;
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
import io.github.atengk.solid.system.service.SysUserService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.autoconfigure.web.servlet.SpringBootMockMvcBuilderCustomizer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 第三方社交登录扩展（{@code ext-auth-social}）单体壳双态开关隔离、实名核验绑定闭环、
 * {@code grantType = "social"} 直登、个人中心自解绑、{@code UserDeletedEvent} 同事务清理
 * 与操作日志敏感参数脱敏全链路集成测试。
 *
 * @author Ateng
 * @since 2026-12-08
 */
class ExtAuthSocialLifecycleAndApiIntegrationTest {

    private static final ObjectMapper STUB_MAPPER = new ObjectMapper();
    private static HttpServer githubStubServer;
    private static int githubStubPort;

    @BeforeAll
    static void startGithubStub() throws IOException {
        githubStubServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        githubStubServer.createContext("/", ExtAuthSocialLifecycleAndApiIntegrationTest::handleGithubStub);
        githubStubServer.start();
        githubStubPort = githubStubServer.getAddress().getPort();
    }

    @AfterAll
    static void stopGithubStub() {
        if (githubStubServer != null) {
            githubStubServer.stop(0);
        }
    }

    @AfterEach
    void clearContexts() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
    }

    @Test
    @DisplayName("默认关闭态应当零装配社交组件，/login-config 零暴露且社交端点全部拒访，并包含 4 项日志脱敏字段")
    void shouldKeepExtAuthSocialDisabledByDefaultAndProtectAuditLogs() throws Exception {
        String dbOff = "jdbc:h2:mem:ext_social_off_" + System.nanoTime()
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
            assertThat(ctx.getBeansOfType(SocialTicketStore.class)).isEmpty();
            assertThat(ctx.getBeansOfType(ExtAuthSocialService.class)).isEmpty();
            assertThat(ctx.getBeansOfType(SolidExtensionDescriptor.class).values())
                    .extracting(SolidExtensionDescriptor::getExtensionId)
                    .doesNotContain("auth-social");
            assertThat(ctx.getEnvironment().getProperty("ateng.boot.social.enabled", Boolean.class)).isFalse();

            // 脱敏清单校验
            List<String> excludeParams = org.springframework.boot.context.properties.bind.Binder.get(ctx.getEnvironment())
                    .bind("ateng.boot.web.operate-log.default-exclude-params",
                            org.springframework.boot.context.properties.bind.Bindable.listOf(String.class))
                    .orElse(List.of());
            assertThat(excludeParams).contains("authCode", "state", "loginTicket", "bindTicket");

            MockMvc mockMvc = buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);

            mockMvc.perform(get("/admin/auth/login-config"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.enabledGrantTypes.length()").value(1))
                    .andExpect(jsonPath("$.data.loginExtensions").isEmpty());

            mockMvc.perform(post("/admin/ext/auth-social/authorize")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"providerKey\":\"github\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(401));

            String adminToken = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);
            mockMvc.perform(get("/admin/ext/auth-social/bindings")
                            .header("satoken-admin", adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(404));
        }
    }

    @Test
    @DisplayName("开启态应当跑通 /authorize -> /callback(BIND_REQUIRED) -> 账密绑定 -> /bindings 查询与自解绑 -> social 直登与删户自动清理")
    void shouldExecuteFullSocialLifecycleInMonolith() throws Exception {
        String dbOn = "jdbc:h2:mem:ext_social_on_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(
                SolidApplication.class, GithubUrlRewriterTestConfig.class)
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
                        "--ateng.solid.auth.captcha-enabled=false",
                        "--ateng.boot.social.enabled=true",
                        "--ateng.solid.ext.auth-social.enabled=true",
                        "--ateng.solid.ext.auth-social.allowed-redirect-origins[0]=http://localhost:28000",
                        "--ateng.solid.ext.auth-social.providers.github.enabled=true",
                        "--ateng.solid.ext.auth-social.providers.github.provider=GITHUB",
                        "--ateng.solid.ext.auth-social.providers.github.display-name=GitHub",
                        "--ateng.solid.ext.auth-social.providers.github.sort=10",
                        "--ateng.solid.ext.auth-social.providers.github.client-id=test-gh-cid",
                        "--ateng.solid.ext.auth-social.providers.github.client-secret=test-gh-sec"
                )) {
            MockMvc mockMvc = buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            ExtUserSocialMapper socialMapper = ctx.getBean(ExtUserSocialMapper.class);
            SysUserService sysUserService = ctx.getBean(SysUserService.class);
            SysLoginLogMapper loginLogMapper = ctx.getBean(SysLoginLogMapper.class);

            long socialUserId = 39001L;
            seedSocialUser(ctx, socialUserId, "social_alice", "Social Alice");

            // 1. /login-config 暴露零密钥 auth-social 元数据与 social grantType
            mockMvc.perform(get("/admin/auth/login-config"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.enabledGrantTypes").isArray())
                    .andExpect(jsonPath("$.data.loginExtensions[0].id").value("auth-social"))
                    .andExpect(jsonPath("$.data.loginExtensions[0].metadata.providers[0].providerKey").value("github"))
                    .andExpect(jsonPath("$.data.loginExtensions[0].metadata.providers[0].clientSecret").doesNotExist());

            // 2. /authorize -> 提取 state 并请求 /callback -> 未绑定签发 bindTicket
            String state1 = requestAuthorizeAndExtractState(
                    mockMvc, mapper, "github", "login", "http://localhost:28000/auth/social/callback", null
            );
            MvcResult cb1Res = mockMvc.perform(post("/admin/ext/auth-social/callback")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "state", state1,
                                    "code", "code-alice-1"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.status").value("BIND_REQUIRED"))
                    .andExpect(jsonPath("$.data.bindTicket").isNotEmpty())
                    .andReturn();
            String bindTicket = mapper.readTree(cb1Res.getResponse().getContentAsString())
                    .path("data").path("bindTicket").asText();

            // 3. 携 socialBindTicket 走统一登录完成首次绑定并签发 token
            MvcResult bindLoginRes = mockMvc.perform(post("/admin/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "username", "social_alice",
                                    "password", "Ateng@Social123",
                                    "extras", Map.of("socialBindTicket", bindTicket)
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.tokenValue").isNotEmpty())
                    .andReturn();
            String aliceToken = mapper.readTree(bindLoginRes.getResponse().getContentAsString())
                    .path("data").path("tokenValue").asText();

            // 4. 个人中心查询个人绑定列表
            mockMvc.perform(get("/admin/ext/auth-social/bindings")
                            .header("satoken-admin", aliceToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.length()").value(1))
                    .andExpect(jsonPath("$.data[0].providerKey").value("github"))
                    .andExpect(jsonPath("$.data[0].externalUsername").value("octocat"));

            // 5. 再次社交授权登录返回 LOGIN_READY 并用 grantType=social 直登
            String state2 = requestAuthorizeAndExtractState(
                    mockMvc, mapper, "github", "login", "http://localhost:28000/auth/social/callback", null
            );
            MvcResult cb2Res = mockMvc.perform(post("/admin/ext/auth-social/callback")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "state", state2,
                                    "code", "code-alice-2"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.status").value("LOGIN_READY"))
                    .andExpect(jsonPath("$.data.loginTicket").isNotEmpty())
                    .andReturn();
            String loginTicket = mapper.readTree(cb2Res.getResponse().getContentAsString())
                    .path("data").path("loginTicket").asText();

            mockMvc.perform(post("/admin/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "grantType", "social",
                                    "extras", Map.of("ticket", loginTicket)
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.tokenValue").isNotEmpty());

            // 异步审计验证
            long deadline = System.currentTimeMillis() + 5000L;
            List<SysLoginLog> logs = List.of();
            while (System.currentTimeMillis() < deadline) {
                logs = loginLogMapper.selectList(Wrappers.lambdaQuery());
                if (logs.stream().anyMatch(l -> "social_alice".equals(l.getUsername())
                        && "社交账号登录成功".equals(l.getMsg()))) {
                    break;
                }
                Thread.sleep(50);
            }
            assertThat(logs).anyMatch(l -> "social_alice".equals(l.getUsername())
                    && "社交账号登录成功".equals(l.getMsg()));

            // 6. 管理员逻辑删除用户 -> 同物理事务触发 UserDeletedEvent 自动逻辑软删绑定记录
            sysUserService.deleteUsers(String.valueOf(socialUserId));
            List<ExtUserSocial> remaining = socialMapper.selectList(Wrappers.<ExtUserSocial>lambdaQuery()
                    .eq(ExtUserSocial::getUserId, socialUserId));
            assertThat(remaining).isEmpty();

            // 7. 超管个人中心绑定后再解绑验证 DELETE 端点的可用性
            String superAdminToken = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);
            String bindState = requestAuthorizeAndExtractState(
                    mockMvc, mapper, "github", "bind", "http://localhost:28000/auth/social/callback", superAdminToken
            );
            mockMvc.perform(post("/admin/ext/auth-social/callback")
                            .header("satoken-admin", superAdminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "state", bindState,
                                    "code", "code-super-bind"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.status").value("BOUND"));

            mockMvc.perform(delete("/admin/ext/auth-social/bindings/github")
                            .header("satoken-admin", superAdminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            mockMvc.perform(get("/admin/ext/auth-social/bindings")
                            .header("satoken-admin", superAdminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data").isEmpty());
        }
    }

    private static String requestAuthorizeAndExtractState(
            MockMvc mockMvc,
            ObjectMapper mapper,
            String providerKey,
            String mode,
            String redirectUri,
            String adminToken
    ) throws Exception {
        var reqBuilder = post("/admin/ext/auth-social/authorize")
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of(
                        "providerKey", providerKey,
                        "mode", mode,
                        "redirectUri", redirectUri
                )));
        if (adminToken != null) {
            reqBuilder.header("satoken-admin", adminToken);
        }
        MvcResult authRes = mockMvc.perform(reqBuilder)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        String authorizeUrl = mapper.readTree(authRes.getResponse().getContentAsString())
                .path("data").path("authorizeUrl").asText();
        String rawState = UriComponentsBuilder.fromUri(URI.create(authorizeUrl))
                .build().getQueryParams().getFirst("state");
        return URLDecoder.decode(rawState, StandardCharsets.UTF_8);
    }

    private static void seedSocialUser(
            ConfigurableApplicationContext ctx,
            long userId,
            String username,
            String nickname
    ) {
        SysDeptMapper deptMapper = ctx.getBean(SysDeptMapper.class);
        SysRoleMapper roleMapper = ctx.getBean(SysRoleMapper.class);
        SysRoleMenuMapper roleMenuMapper = ctx.getBean(SysRoleMenuMapper.class);
        SysUserMapper userMapper = ctx.getBean(SysUserMapper.class);
        SysUserRoleMapper userRoleMapper = ctx.getBean(SysUserRoleMapper.class);

        long roleId = 39500L;
        if (roleMapper.selectById(roleId) == null) {
            SysRole role = new SysRole();
            role.setId(roleId);
            role.setTenantId(SolidConstants.PLATFORM_TENANT_ID);
            role.setRoleName("社交测试角色");
            role.setRoleKey("social_tester");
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
        user.setPassword(PasswordUtil.hash("Ateng@Social123"));
        user.setGender("1");
        user.setStatus(CommonStatusEnum.NORMAL.getCode());
        userMapper.insert(user);

        SysUserRole ur = new SysUserRole();
        ur.setTenantId(SolidConstants.PLATFORM_TENANT_ID);
        ur.setUserId(userId);
        ur.setRoleId(roleId);
        userRoleMapper.insert(ur);
    }

    private static void handleGithubStub(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        Map<String, Object> body;
        if (path.endsWith("/login/oauth/access_token")) {
            body = Map.of("access_token", "gh-mono-token", "token_type", "bearer", "scope", "read:user");
        } else {
            body = Map.of(
                    "id", 987654,
                    "login", "octocat",
                    "name", "Octocat Monolith",
                    "avatar_url", "https://cdn.example.com/octo.png"
            );
        }
        byte[] bytes = STUB_MAPPER.writeValueAsBytes(body);
        exchange.getResponseHeaders().set("Content-Type", "application/json;charset=UTF-8");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static MockMvc buildMockMvc(ConfigurableApplicationContext ctx) {
        WebApplicationContext wac = (WebApplicationContext) ctx;
        DefaultMockMvcBuilder builder = MockMvcBuilders.webAppContextSetup(wac);
        new SpringBootMockMvcBuilderCustomizer(wac).customize(builder);
        return builder.build();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class GithubUrlRewriterTestConfig {

        @Bean
        RestClientSocialHttpClient socialHttpClient() {
            RestClientSocialHttpClient client = new RestClientSocialHttpClient();
            String base = "http://127.0.0.1:" + githubStubPort;
            client.setUrlRewriter(url -> {
                if (url.startsWith("https://github.com")) {
                    return base + url.substring("https://github.com".length());
                }
                if (url.startsWith("https://api.github.com")) {
                    return base + url.substring("https://api.github.com".length());
                }
                return url;
            });
            return client;
        }
    }
}
