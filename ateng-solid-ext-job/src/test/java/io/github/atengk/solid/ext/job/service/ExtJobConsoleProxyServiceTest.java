package io.github.atengk.solid.ext.job.service;

import cn.dev33.satoken.context.mock.SaTokenContextMockUtil;
import cn.dev33.satoken.stp.StpLogic;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.model.LoginUser;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.ext.job.enums.ExtJobResultCode;
import io.github.atengk.solid.ext.job.properties.SolidExtJobProperties;
import io.github.atengk.solid.ext.job.support.ExtJobAccessResolver;
import io.github.atengk.solid.system.api.dto.TenantAuthDTO;
import io.github.atengk.solid.system.api.dto.TenantSummaryDTO;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link ExtJobConsoleProxyService} 与 {@link ExtJobAccessResolver} 端到端离线代理契约测试：
 * 验证静态资源零身份头透传与重定向改写、路径穿越拦截、客户端伪造头剥离、多租户二维硬隔离、
 * 套餐实时门控、中文展示名 RFC 7230 安全净化及实时 SSE 零缓冲流直通。
 *
 * @author Ateng
 * @since 2027-01-01
 */
class ExtJobConsoleProxyServiceTest {

    private static final String PROXY_SECRET = "test-proxy-shared-secret-9876543210";
    private static final AtomicReference<CapturedRequest> LAST_CAPTURED = new AtomicReference<>();

    private static HttpServer upstreamMock;
    private static String upstreamBaseUrl;

    @BeforeAll
    static void startMockUpstream() throws IOException {
        upstreamMock = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        upstreamMock.createContext("/", ExtJobConsoleProxyServiceTest::handleUpstream);
        upstreamMock.start();
        upstreamBaseUrl = "http://127.0.0.1:" + upstreamMock.getAddress().getPort();
    }

    @AfterAll
    static void stopMockUpstream() {
        if (upstreamMock != null) {
            upstreamMock.stop(0);
        }
    }

    @AfterEach
    void resetCaptured() {
        LAST_CAPTURED.set(null);
    }

    @Test
    @DisplayName("静态资源代理应当零身份头零密钥透传、安全改写 302 前缀并拒绝非法方法与路径穿越")
    void shouldProxyStaticAssetsWithoutIdentityHeadersAndBlockTraversal() throws IOException {
        ProxyTestFixture fixture = createFixture(true, Set.of(1001L), Set.of(1001L));

        // 1. 无尾斜杠访问 /ateng-job -> 上游返回 302 /ateng-job/，BFF 改写或保持 /admin/ext/job/console/ateng-job/
        try (ExtJobConsoleProxyService.ProxyStreamResponse resp = fixture.proxyService.proxyStatic(
                new ExtJobConsoleProxyService.ProxyHttpRequest(
                        "GET", "", "/admin/ext/job/console/ateng-job", "embed=1",
                        Map.of(
                                "X-Forwarded-User", List.of("evil"),
                                "X-Ateng-Job-Proxy-Secret", List.of("evil"),
                                "satoken-admin", List.of("leaked-token")
                        ),
                        null
                ))) {
            assertThat(resp.statusCode()).isEqualTo(302);
            assertThat(resp.headers().get("Location"))
                    .containsExactly("/admin/ext/job/console/ateng-job/?embed=1");
        }
        CapturedRequest captured = LAST_CAPTURED.get();
        assertThat(captured).isNotNull();
        assertThat(captured.firstHeader("X-Forwarded-Prefix")).isEqualTo("/admin/ext/job/console");
        assertThat(captured.firstHeader("X-Forwarded-User")).isNull();
        assertThat(captured.firstHeader("X-Ateng-Job-Proxy-Secret")).isNull();
        assertThat(captured.firstHeader("satoken-admin")).isNull();

        // 2. 静态资源入口拒绝 POST 与路径穿越
        assertThatThrownBy(() -> fixture.proxyService.proxyStatic(
                new ExtJobConsoleProxyService.ProxyHttpRequest(
                        "POST", "/index.html", "/admin/ext/job/console/ateng-job/index.html", null, Map.of(), null
                )
        )).isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ExtJobResultCode.METHOD_NOT_ALLOWED.getCode());

        assertThatThrownBy(() -> fixture.proxyService.proxyStatic(
                new ExtJobConsoleProxyService.ProxyHttpRequest(
                        "GET", "/assets/../api/v1/bootstrap", "/admin/ext/job/console/ateng-job/assets/../api/v1/bootstrap",
                        null, Map.of(), null
                )
        )).isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ExtJobResultCode.INVALID_PROXY_PATH.getCode());

        assertThatThrownBy(() -> fixture.proxyService.proxyStatic(
                new ExtJobConsoleProxyService.ProxyHttpRequest(
                        "GET", "/api/v1/bootstrap", "/admin/ext/job/console/ateng-job/api/v1/bootstrap",
                        null, Map.of(), null
                )
        )).isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ExtJobResultCode.INVALID_PROXY_PATH.getCode());
    }

    @Test
    @DisplayName("平台超管访问控制面应当注入全六项权限、动态可用租户清单并支持切换至 global 或可用业务租户")
    void shouldForwardPlatformSuperAdminHeadersAndAllowGlobalSwitch() {
        ProxyTestFixture fixture = createFixture(true, Set.of(0L, 1001L, 1002L), Set.of(1001L));

        SaTokenContextMockUtil.setMockContext(() -> {
            LoginUser admin = buildLoginUser(1L, 0L, "admin", "系统管理员",
                    Set.of(SolidConstants.SUPER_ADMIN_ROLE), Set.of("*:*:*"));
            loginAdmin("0_1", admin);

            try (ExtJobConsoleProxyService.ProxyStreamResponse resp = fixture.proxyService.proxyApi(
                    new ExtJobConsoleProxyService.ProxyHttpRequest(
                            "GET",
                            "/api/v1/bootstrap",
                            "/admin/ext/job/console/ateng-job/api/v1/bootstrap",
                            "tenantId=global&page=1",
                            Map.of(
                                    "X-Ateng-Job-Tenant", List.of("global"),
                                    "X-Forwarded-User", List.of("spoofed-user"),
                                    "X-Forwarded-Permissions", List.of("ateng-job:read"),
                                    "X-Ateng-Job-Proxy-Secret", List.of("spoofed-secret"),
                                    "satoken-admin", List.of("should-be-stripped")
                            ),
                            null
                    ))) {
                assertThat(resp.statusCode()).isEqualTo(200);
                String body = new String(resp.bodyStream().readAllBytes(), StandardCharsets.UTF_8);
                assertThat(body).contains("\"ok\":true");
            } catch (IOException ex) {
                throw new RuntimeException(ex);
            } finally {
                LoginHelper.logout(SolidConstants.ADMIN_LOGIN_TYPE);
            }
        });

        CapturedRequest captured = LAST_CAPTURED.get();
        assertThat(captured).isNotNull();
        assertThat(captured.rawQuery()).isEqualTo("page=1");
        assertThat(captured.firstHeader("X-Forwarded-User")).isEqualTo("1");
        assertThat(captured.firstHeader("X-Forwarded-User-Name")).isEqualTo("admin");
        assertThat(captured.firstHeader("X-Forwarded-Tenant")).isEqualTo("global");
        assertThat(captured.firstHeader("X-Forwarded-Permissions"))
                .contains("ateng-job:read")
                .contains("ateng-job:tenant:admin");
        assertThat(captured.firstHeader("X-Forwarded-Available-Tenants"))
                .contains("0", "1001", "1002");
        assertThat(captured.firstHeader("X-Forwarded-Worker-Groups")).isNull();
        assertThat(captured.firstHeader("X-Ateng-Job-Proxy-Secret")).isEqualTo(PROXY_SECRET);
        assertThat(captured.firstHeader("satoken-admin")).isNull();
    }

    @Test
    @DisplayName("普通业务租户应当锁定自身租户与 solid-server 工作组、剥离 tenant:admin 并阻断跨租户与未开通套餐访问")
    void shouldIsolateBusinessTenantAndEnforcePackageGate() {
        ProxyTestFixture fixture = createFixture(true, Set.of(0L, 1001L, 1002L), Set.of(1001L));

        // 1. 已开通 job 套餐的租户 1001 正常访问（即使账号含中文且试图伪造 ext:job:tenant:admin，也不授予 tenant:admin）
        SaTokenContextMockUtil.setMockContext(() -> {
            LoginUser tenantUser = buildLoginUser(20L, 1001L, "租户账号", "张三",
                    Set.of("tenant_admin"),
                    Set.of("ext:job:read", "ext:job:log:read", "ext:job:tenant:admin"));
            loginAdmin("1001_20", tenantUser);
            try {
                try (ExtJobConsoleProxyService.ProxyStreamResponse resp = fixture.proxyService.proxyApi(
                        new ExtJobConsoleProxyService.ProxyHttpRequest(
                                "GET", "/api/v1/definitions",
                                "/admin/ext/job/console/ateng-job/api/v1/definitions",
                                null, Map.of(), null
                        ))) {
                    assertThat(resp.statusCode()).isEqualTo(200);
                } catch (IOException ex) {
                    throw new RuntimeException(ex);
                }

                // 试图通过头切换至 1002 或 global 必须被立即拒绝
                assertThatThrownBy(() -> fixture.proxyService.proxyApi(
                        new ExtJobConsoleProxyService.ProxyHttpRequest(
                                "GET", "/api/v1/definitions",
                                "/admin/ext/job/console/ateng-job/api/v1/definitions",
                                null, Map.of("X-Ateng-Job-Tenant", List.of("1002")), null
                        )
                )).isInstanceOf(BusinessException.class)
                        .extracting("code").isEqualTo(ExtJobResultCode.TENANT_SCOPE_FORBIDDEN.getCode());

                assertThatThrownBy(() -> fixture.proxyService.proxyApi(
                        new ExtJobConsoleProxyService.ProxyHttpRequest(
                                "GET", "/api/v1/definitions",
                                "/admin/ext/job/console/ateng-job/api/v1/definitions",
                                "tenantId=global", Map.of(), null
                        )
                )).isInstanceOf(BusinessException.class)
                        .extracting("code").isEqualTo(ExtJobResultCode.TENANT_SCOPE_FORBIDDEN.getCode());
            } finally {
                LoginHelper.logout(SolidConstants.ADMIN_LOGIN_TYPE);
            }
        });

        CapturedRequest captured = LAST_CAPTURED.get();
        assertThat(captured).isNotNull();
        assertThat(captured.firstHeader("X-Forwarded-User")).isEqualTo("20");
        // 中文用户名自动降级为 ASCII 安全标识，绝不触发 HttpClient 非法头异常
        assertThat(captured.firstHeader("X-Forwarded-User-Name")).isEqualTo("user-20");
        assertThat(captured.firstHeader("X-Forwarded-Tenant")).isEqualTo("1001");
        assertThat(captured.firstHeader("X-Forwarded-Permissions"))
                .isEqualTo("ateng-job:read,ateng-job:log:read");
        assertThat(captured.firstHeader("X-Forwarded-Available-Tenants")).isNull();
        assertThat(captured.firstHeader("X-Forwarded-Worker-Groups")).isEqualTo("solid-server");

        // 2. 未开通 job 套餐的租户 1002 必须被套餐门控拦截
        SaTokenContextMockUtil.setMockContext(() -> {
            LoginUser ungrantedUser = buildLoginUser(21L, 1002L, "tenant2", "租户二",
                    Set.of("tenant_admin"), Set.of("ext:job:read"));
            loginAdmin("1002_21", ungrantedUser);
            try {
                assertThatThrownBy(() -> fixture.proxyService.proxyApi(
                        new ExtJobConsoleProxyService.ProxyHttpRequest(
                                "GET", "/api/v1/bootstrap",
                                "/admin/ext/job/console/ateng-job/api/v1/bootstrap",
                                null, Map.of(), null
                        )
                )).isInstanceOf(BusinessException.class)
                        .extracting("code").isEqualTo(ExtJobResultCode.TENANT_PACKAGE_NOT_GRANTED.getCode());
            } finally {
                LoginHelper.logout(SolidConstants.ADMIN_LOGIN_TYPE);
            }
        });
    }

    @Test
    @DisplayName("实时日志 SSE 接口应当透传多帧事件并强制附加防缓冲头")
    void shouldStreamSseLogFramesWithoutBuffering() {
        ProxyTestFixture fixture = createFixture(false, Set.of(0L), Set.of());

        SaTokenContextMockUtil.setMockContext(() -> {
            LoginUser admin = buildLoginUser(1L, 0L, "admin", "Admin",
                    Set.of(SolidConstants.SUPER_ADMIN_ROLE), Set.of("*:*:*"));
            loginAdmin("0_1", admin);
            try (ExtJobConsoleProxyService.ProxyStreamResponse resp = fixture.proxyService.proxyApi(
                    new ExtJobConsoleProxyService.ProxyHttpRequest(
                            "GET",
                            "/api/v1/executions/exec-100/logs/stream",
                            "/admin/ext/job/console/ateng-job/api/v1/executions/exec-100/logs/stream",
                            "afterSeq=0",
                            Map.of("Accept", List.of("text/event-stream")),
                            null
                    ))) {
                assertThat(resp.statusCode()).isEqualTo(200);
                assertThat(resp.sse()).isTrue();
                assertThat(resp.headers().get("X-Accel-Buffering")).containsExactly("no");
                assertThat(resp.headers().get("Cache-Control")).containsExactly("no-cache, no-store, no-transform");
                String ssePayload = new String(resp.bodyStream().readAllBytes(), StandardCharsets.UTF_8);
                assertThat(ssePayload)
                        .contains("event: log")
                        .contains("event: end");
            } catch (IOException ex) {
                throw new RuntimeException(ex);
            } finally {
                LoginHelper.logout(SolidConstants.ADMIN_LOGIN_TYPE);
            }
        });

        CapturedRequest captured = LAST_CAPTURED.get();
        assertThat(captured).isNotNull();
        // 单租户模式固定 default 域且不授予 tenant:admin
        assertThat(captured.firstHeader("X-Forwarded-Tenant")).isEqualTo("default");
        assertThat(captured.firstHeader("X-Forwarded-Permissions"))
                .doesNotContain("ateng-job:tenant:admin");
    }

    private ProxyTestFixture createFixture(boolean multiTenant,
                                           Set<Long> availableTenants,
                                           Set<Long> grantedJobTenants) {
        SolidExtJobProperties props = new SolidExtJobProperties();
        props.setEnabled(true);
        props.setServerUrls(List.of(upstreamBaseUrl));
        props.setWorkerGroup("solid-server");
        props.getConsole().setProxySharedSecret(PROXY_SECRET);

        DefaultListableBeanFactory bf = new DefaultListableBeanFactory();
        SolidTenantProperties tenantProps = new SolidTenantProperties();
        tenantProps.setEnabled(multiTenant);
        bf.registerSingleton("solidTenantProperties", tenantProps);
        bf.registerSingleton("remoteTenantService", new RemoteTenantService() {
            @Override
            public TenantAuthDTO getTenantByCode(String tenantCode) {
                return null;
            }

            @Override
            public TenantAuthDTO getTenantById(Long tenantId) {
                return null;
            }

            @Override
            public boolean isTenantAvailable(Long tenantId) {
                return tenantId != null && availableTenants.contains(tenantId);
            }

            @Override
            public List<Long> listAvailableTenantIds() {
                return availableTenants.stream().sorted().toList();
            }

            @Override
            public List<TenantSummaryDTO> listAvailableTenants() {
                return List.of();
            }
        });
        bf.registerSingleton("remoteExtensionService", new RemoteExtensionService() {
            @Override
            public List<io.github.atengk.solid.system.api.dto.ExtensionDescriptorDTO> listSystemExtensions() {
                return List.of();
            }

            @Override
            public List<String> resolveTenantGrantedExtensions(Long ownerTenantId, List<String> candidateExtensionIds) {
                return grantedJobTenants.contains(ownerTenantId) ? List.of("job") : List.of();
            }
        });

        ExtJobAccessResolver resolver = new ExtJobAccessResolver(
                props,
                bf.getBeanProvider(SolidTenantProperties.class),
                bf.getBeanProvider(RemoteTenantService.class),
                bf.getBeanProvider(RemoteExtensionService.class)
        );
        ExtJobConsoleProxyService service = new ExtJobConsoleProxyService(props, resolver);
        return new ProxyTestFixture(service, resolver);
    }

    private static LoginUser buildLoginUser(Long userId,
                                            Long tenantId,
                                            String account,
                                            String displayName,
                                            Set<String> roles,
                                            Set<String> permissions) {
        LoginUser user = new LoginUser();
        user.setUserId(String.valueOf(userId));
        user.setTenantId(String.valueOf(tenantId));
        user.setUserAccount(account);
        user.setUserName(displayName);
        user.setRoles(roles);
        user.setPermissions(permissions);
        return user;
    }

    private static void loginAdmin(String loginId, LoginUser user) {
        StpLogic logic = LoginHelper.getStpLogic(SolidConstants.ADMIN_LOGIN_TYPE);
        logic.login(loginId);
        logic.getSession().set("login_user", user);
    }

    private static void handleUpstream(HttpExchange exchange) throws IOException {
        Map<String, List<String>> capturedHeaders = new LinkedHashMap<>();
        Headers reqHeaders = exchange.getRequestHeaders();
        for (Map.Entry<String, List<String>> entry : reqHeaders.entrySet()) {
            capturedHeaders.put(entry.getKey().toLowerCase(), List.copyOf(entry.getValue()));
        }
        String path = exchange.getRequestURI().getPath();
        String query = exchange.getRequestURI().getRawQuery();
        LAST_CAPTURED.set(new CapturedRequest(exchange.getRequestMethod(), path, query, capturedHeaders));

        if ("/ateng-job".equals(path)) {
            String location = "/ateng-job/" + (query != null && !query.isEmpty() ? "?" + query : "");
            exchange.getResponseHeaders().set("Location", location);
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
            return;
        }
        if (path.endsWith("/logs/stream")) {
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream;charset=UTF-8");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write("event: log\ndata: {\"seq\":1,\"message\":\"started\"}\n\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
                out.write("event: end\ndata: {\"status\":\"SUCCEEDED\"}\n\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
            return;
        }
        byte[] json = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json;charset=UTF-8");
        exchange.sendResponseHeaders(200, json.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(json);
        }
    }

    private record ProxyTestFixture(ExtJobConsoleProxyService proxyService, ExtJobAccessResolver accessResolver) {
    }

    private record CapturedRequest(
            String method,
            String path,
            String rawQuery,
            Map<String, List<String>> headersLower
    ) {
        String firstHeader(String name) {
            List<String> values = headersLower.get(name.toLowerCase());
            return (values == null || values.isEmpty()) ? null : values.getFirst();
        }
    }
}
