package io.github.atengk.solid;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.common.spi.screen.ScreenMetricPublisher;
import io.github.atengk.solid.ext.screen.controller.ScreenPublicController;
import io.github.atengk.solid.system.entity.SysTenant;
import io.github.atengk.solid.system.support.TenantStatusCache;
import io.github.atengk.solid.system.mapper.SysRoleMapper;
import io.github.atengk.solid.system.mapper.SysRoleMenuMapper;
import io.github.atengk.solid.system.mapper.SysTenantMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMenuMapper;
import io.github.atengk.solid.system.mapper.SysUserMapper;
import io.github.atengk.solid.system.mapper.SysUserRoleMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code ext-screen} 受控分享两步解锁、5 次错口令锁定 15 分钟、撤销/下线/软删/停用租户瞬断、
 * 以及随机端口真实双端点 WebSocket 握手隔离、{@code $subscribe} Fail-Closed、实时推流与 {@code 4002} 强退集成测试。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@SpringBootTest(
        classes = SolidApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.datasource.url=jdbc:h2:mem:ext_screen_share_rt_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "ateng.solid.init.enabled=true",
                "ateng.solid.init.super-admin-password=Ateng@Test2026",
                "ateng.solid.auth.captcha-enabled=false",
                "ateng.solid.tenant.enabled=true",
                "ateng.boot.mybatis-plus.tenant.enabled=true",
                "ateng.solid.ext.screen.enabled=true",
                "ateng.solid.ext.screen.realtime-enabled=true",
                "ateng.solid.ext.screen.demo-metrics-enabled=true",
                "ateng.boot.web.trusted-proxies=127.0.0.1,::1"
        }
)
@ActiveProfiles("test")
@AutoConfigureMockMvc
class ExtScreenShareAndRealtimeIntegrationTest {

    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";

    @LocalServerPort
    private int serverPort;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ScreenMetricPublisher screenMetricPublisher;

    @Autowired
    private SysTenantPackageMapper packageMapper;

    @Autowired
    private SysTenantPackageMenuMapper packageMenuMapper;

    @Autowired
    private SysTenantMapper tenantMapper;

    @Autowired
    private SysRoleMapper roleMapper;

    @Autowired
    private SysRoleMenuMapper roleMenuMapper;

    @Autowired
    private SysUserMapper userMapper;

    @Autowired
    private SysUserRoleMapper userRoleMapper;

    @Autowired
    private TenantStatusCache tenantStatusCache;

    @AfterEach
    void clearTenantContext() {
        TenantContextHolder.clear();
    }

    @Test
    @DisplayName("realtime-enabled=false 时调用 WS 短票据签发接口应当返回 117017")
    void shouldRejectWsTicketWhenRealtimeDisabled() throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_screen_no_rt_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(SolidApplication.class)
                .run(
                        "--spring.profiles.active=test",
                        "--server.port=0",
                        "--spring.main.banner-mode=off",
                        "--spring.flyway.enabled=true",
                        "--spring.datasource.url=" + dbUrl,
                        "--ateng.solid.init.enabled=true",
                        "--ateng.solid.init.super-admin-password=Ateng@Test2026",
                        "--ateng.solid.auth.captcha-enabled=false",
                        "--ateng.solid.ext.screen.enabled=true",
                        "--ateng.solid.ext.screen.realtime-enabled=false"
                )) {
            org.springframework.web.context.WebApplicationContext wac =
                    (org.springframework.web.context.WebApplicationContext) ctx;
            var builder = org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup(wac);
            new org.springframework.boot.test.autoconfigure.web.servlet.SpringBootMockMvcBuilderCustomizer(wac)
                    .customize(builder);
            MockMvc localMvc = builder.build();
            ObjectMapper localMapper = ctx.getBean(ObjectMapper.class);
            String token = Spec4TestFixtures.loginAsSuperAdmin(localMvc, localMapper);

            localMvc.perform(post("/admin/ext/screen/ws-ticket")
                            .header(ADMIN_TOKEN_HEADER, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(117017));
        }
    }

    @Test
    @DisplayName("分享治理、两步解锁与防爆破、跨端点 WS 协议隔离、群组 Fail-Closed、主动推流与 4002 强退全闭环")
    void shouldVerifyShareUnlockLifecycleAndRealWebSocketProtocol() throws Exception {
        Spec4TestFixtures.TenantMappers mappers = new Spec4TestFixtures.TenantMappers(
                packageMapper, packageMenuMapper, tenantMapper, roleMapper, roleMenuMapper, userMapper, userRoleMapper
        );
        Spec4TestFixtures.seedTenantWithUser(
                mappers,
                new Spec4TestFixtures.TenantSeed(
                        9951L, "投屏测试套餐", 9960L, "T9960", "投屏演示租户",
                        9970L, "大屏分享管理员", "screen_share_admin", 9980L,
                        "screen_share_user", "大屏运营", "Ateng@9960",
                        List.of(1000L, 2000L, 56000L, 56001L, 56002L, 56003L, 56004L, 56005L, 56006L, 56007L)
                )
        );
        String tenantToken = Spec4TestFixtures.loginAndGetToken(
                mockMvc, objectMapper, "T9960", "screen_share_user", "Ateng@9960"
        );

        // 1. 新建大屏（草稿态禁建分享 -> 117003），发布后建带口令分享
        MvcResult createRes = mockMvc.perform(post("/admin/ext/screen")
                        .header(ADMIN_TOKEN_HEADER, tenantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "screenName", "投屏实时大屏",
                                "screenCode", "public-wall",
                                "applyDefaultTemplate", true
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        long screenId = objectMapper.readTree(createRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("id").asLong();

        mockMvc.perform(post("/admin/ext/screen/" + screenId + "/shares")
                        .header(ADMIN_TOKEN_HEADER, tenantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("shareName", "草稿禁止分享"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(117003));

        mockMvc.perform(post("/admin/ext/screen/" + screenId + "/publish").header(ADMIN_TOKEN_HEADER, tenantToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        MvcResult shareCreateRes = mockMvc.perform(post("/admin/ext/screen/" + screenId + "/shares")
                        .header(ADMIN_TOKEN_HEADER, tenantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "shareName", "大堂监控屏",
                                "passcode", "668899"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.shareToken").isNotEmpty())
                .andReturn();
        JsonNode createdShare = objectMapper.readTree(shareCreateRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data");
        long shareId = createdShare.path("id").asLong();
        String shareToken = createdShare.path("shareToken").asText();

        // 列表查询绝不返还明文 shareToken
        MvcResult shareListRes = mockMvc.perform(get("/admin/ext/screen/" + screenId + "/shares")
                        .header(ADMIN_TOKEN_HEADER, tenantToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[0].tokenPrefix").isNotEmpty())
                .andReturn();
        assertThat(shareListRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .doesNotContain(shareToken);

        // 2. 公开 GET /meta 不泄露画布并忽略伪造 X-Tenant-Id
        MvcResult metaRes = mockMvc.perform(get("/public/ext/screen/shares/" + shareToken + "/meta")
                        .header("X-Tenant-Id", "999999"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.passcodeRequired").value(true))
                .andReturn();
        assertThat(metaRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .doesNotContain("widgets")
                .doesNotContain("schema");

        // 3. 连续 5 次错误口令触发 117014 锁定（换一个不同 IP 正常解锁）
        for (int i = 0; i < 4; i++) {
            mockMvc.perform(post("/public/ext/screen/shares/" + shareToken + "/unlock")
                            .header("X-Forwarded-For", "198.51.100.10")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("passcode", "wrong"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(117013));
        }
        mockMvc.perform(post("/public/ext/screen/shares/" + shareToken + "/unlock")
                        .header("X-Forwarded-For", "198.51.100.10")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("passcode", "wrong"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(117014));

        MvcResult unlockRes = mockMvc.perform(post("/public/ext/screen/shares/" + shareToken + "/unlock")
                        .header("X-Forwarded-For", "198.51.100.20")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("passcode", "668899"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.shareAccessToken").isNotEmpty())
                .andExpect(jsonPath("$.data.wsTicket").isNotEmpty())
                .andReturn();
        JsonNode unlockData = objectMapper.readTree(unlockRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data");
        String accessToken = unlockData.path("shareAccessToken").asText();
        String firstPublicWsTicket = unlockData.path("wsTicket").asText();
        String expectedGroupId = unlockData.path("groupId").asText();
        assertThat(expectedGroupId).isEqualTo("screen:9960:" + screenId + ":published");

        // 凭 X-Screen-Share-Token 调 snapshot 与断线换票
        mockMvc.perform(post("/public/ext/screen/shares/" + shareToken + "/metrics/snapshot")
                        .header(ScreenPublicController.SHARE_ACCESS_HEADER, accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.items.length()").value(9));

        MvcResult publicTicket2Res = mockMvc.perform(post("/public/ext/screen/shares/" + shareToken + "/ws-ticket")
                        .header(ScreenPublicController.SHARE_ACCESS_HEADER, accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        String secondPublicWsTicket = objectMapper.readTree(publicTicket2Res.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("ticket").asText();

        MvcResult adminTicketRes = mockMvc.perform(post("/admin/ext/screen/ws-ticket")
                        .header(ADMIN_TOKEN_HEADER, tenantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("screenId", screenId, "mode", "published"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        String adminWsTicket = objectMapper.readTree(adminTicketRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("ticket").asText();

        // 4. 真实 WebSocket 双端点隔离、多端并发、$subscribe Fail-Closed、主动推流与 4002 强退
        StandardWebSocketClient wsClient = new StandardWebSocketClient();

        // 4.1 跨端点持票建连必须被拒绝（admin 票连 public 端点；public 票连 admin 端点）
        MvcResult adminTicketForCross = mockMvc.perform(post("/admin/ext/screen/ws-ticket")
                        .header(ADMIN_TOKEN_HEADER, tenantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andReturn();
        String crossAdminTicket = objectMapper.readTree(adminTicketForCross.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("ticket").asText();
        assertThatThrownBy(() -> wsClient.execute(
                new RecordingWsHandler(),
                new WebSocketHttpHeaders(),
                URI.create("ws://127.0.0.1:" + serverPort + "/public/ext/screen/ws?ticket=" + crossAdminTicket)
        ).get(5, TimeUnit.SECONDS)).isInstanceOf(Exception.class);

        MvcResult pubTicketForCross = mockMvc.perform(post("/public/ext/screen/shares/" + shareToken + "/ws-ticket")
                        .header(ScreenPublicController.SHARE_ACCESS_HEADER, accessToken))
                .andExpect(status().isOk())
                .andReturn();
        String crossPubTicket = objectMapper.readTree(pubTicketForCross.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("ticket").asText();
        assertThatThrownBy(() -> wsClient.execute(
                new RecordingWsHandler(),
                new WebSocketHttpHeaders(),
                URI.create("ws://127.0.0.1:" + serverPort + "/admin/ext/screen/ws?ticket=" + crossPubTicket)
        ).get(5, TimeUnit.SECONDS)).isInstanceOf(Exception.class);

        // 4.2 双公开投屏终端并发建连与管理端 WS 建连
        RecordingWsHandler adminHandler = new RecordingWsHandler();
        RecordingWsHandler publicHandler1 = new RecordingWsHandler();
        RecordingWsHandler publicHandler2 = new RecordingWsHandler();

        WebSocketSession adminSession = wsClient.execute(
                adminHandler,
                new WebSocketHttpHeaders(),
                URI.create("ws://127.0.0.1:" + serverPort + "/admin/ext/screen/ws?ticket=" + adminWsTicket)
        ).get(5, TimeUnit.SECONDS);
        WebSocketSession pubSession1 = wsClient.execute(
                publicHandler1,
                new WebSocketHttpHeaders(),
                URI.create("ws://127.0.0.1:" + serverPort + "/public/ext/screen/ws?ticket=" + firstPublicWsTicket)
        ).get(5, TimeUnit.SECONDS);
        WebSocketSession pubSession2 = wsClient.execute(
                publicHandler2,
                new WebSocketHttpHeaders(),
                URI.create("ws://127.0.0.1:" + serverPort + "/public/ext/screen/ws?ticket=" + secondPublicWsTicket)
        ).get(5, TimeUnit.SECONDS);

        try {
            // 越权订阅草稿群组应返回 403 拒绝回执
            pubSession1.sendMessage(new TextMessage(objectMapper.writeValueAsString(Map.of(
                    "id", "sub-denied",
                    "event", "$subscribe",
                    "data", Map.of("groupId", "screen:9960:" + screenId + ":draft")
            ))));
            String deniedReply = publicHandler1.pollText(5);
            assertThat(objectMapper.readTree(deniedReply).path("data").path("code").asInt()).isEqualTo(403);

            // 合法订阅公开已发布大屏群组
            pubSession1.sendMessage(new TextMessage(objectMapper.writeValueAsString(Map.of(
                    "id", "sub-ok-1",
                    "event", "$subscribe",
                    "data", Map.of("groupId", expectedGroupId)
            ))));
            String okReply1 = publicHandler1.pollText(5);
            assertThat(objectMapper.readTree(okReply1).path("data").path("code").asInt()).isEqualTo(200);

            adminSession.sendMessage(new TextMessage(objectMapper.writeValueAsString(Map.of(
                    "id", "sub-admin",
                    "event", "$subscribe",
                    "data", Map.of("groupId", expectedGroupId)
            ))));
            assertThat(objectMapper.readTree(adminHandler.pollText(5)).path("data").path("code").asInt()).isEqualTo(200);

            // ScreenMetricPublisher 主动推流 -> 在线订阅终端收到 screen:metrics 帧
            screenMetricPublisher.publish(9960L, "demo.realtime_kpi", Map.of("scope", "all"),
                    Map.of("value", 99999, "unit", "笔"));
            String pushedFrame = publicHandler1.pollTextMatching(text -> text.contains("screen:metrics"), 5);
            assertThat(pushedFrame).isNotNull();

            // 5. 撤销分享立即驱逐 accessToken 并踢断全部关联 share:{shareId} 在线 WS 连接（4002）
            mockMvc.perform(post("/admin/ext/screen/shares/" + shareId + "/revoke")
                            .header(ADMIN_TOKEN_HEADER, tenantToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            CloseStatus close1 = publicHandler1.awaitClose(5);
            CloseStatus close2 = publicHandler2.awaitClose(5);
            assertThat(close1.getCode()).isEqualTo(4002);
            assertThat(close2.getCode()).isEqualTo(4002);

            // 旧 X-Screen-Share-Token 立即失效（117015）
            mockMvc.perform(post("/public/ext/screen/shares/" + shareToken + "/metrics/snapshot")
                            .header(ScreenPublicController.SHARE_ACCESS_HEADER, accessToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(117015));
        } finally {
            closeQuietly(adminSession);
            closeQuietly(pubSession1);
            closeQuietly(pubSession2);
        }

        // 6. 验证租户停用后即使重新建一条分享，访问亦返回 117016
        MvcResult share2Res = mockMvc.perform(post("/admin/ext/screen/" + screenId + "/shares")
                        .header(ADMIN_TOKEN_HEADER, tenantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("shareName", "二次验证分享"))))
                .andExpect(status().isOk())
                .andReturn();
        String share2Token = objectMapper.readTree(share2Res.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("shareToken").asText();

        SysTenant disabledTenant = tenantMapper.selectById(9960L);
        disabledTenant.setStatus(1);
        tenantMapper.updateById(disabledTenant);
        tenantStatusCache.evict(9960L);

        mockMvc.perform(get("/public/ext/screen/shares/" + share2Token + "/meta"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(117016));

        // 恢复租户可用以测试删除
        disabledTenant.setStatus(0);
        tenantMapper.updateById(disabledTenant);
        tenantStatusCache.evict(9960L);
        mockMvc.perform(delete("/admin/ext/screen/" + screenId).header(ADMIN_TOKEN_HEADER, tenantToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    private static void closeQuietly(WebSocketSession session) {
        if (session != null && session.isOpen()) {
            try {
                session.close();
            } catch (Exception ignored) {
            }
        }
    }

    private static final class RecordingWsHandler extends TextWebSocketHandler {

        private final BlockingQueue<String> messages = new LinkedBlockingQueue<>();
        private final CompletableFuture<CloseStatus> closedFuture = new CompletableFuture<>();

        @Override
        protected void handleTextMessage(WebSocketSession session, TextMessage message) {
            messages.offer(message.getPayload());
        }

        @Override
        public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
            closedFuture.complete(status);
        }

        String pollText(long timeoutSeconds) throws InterruptedException {
            return messages.poll(timeoutSeconds, TimeUnit.SECONDS);
        }

        String pollTextMatching(java.util.function.Predicate<String> predicate, long timeoutSeconds)
                throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
            while (System.nanoTime() < deadline) {
                long remainingMs = Math.max(10L, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()));
                String msg = messages.poll(remainingMs, TimeUnit.MILLISECONDS);
                if (msg != null && predicate.test(msg)) {
                    return msg;
                }
            }
            return null;
        }

        CloseStatus awaitClose(long timeoutSeconds) throws Exception {
            return closedFuture.get(timeoutSeconds, TimeUnit.SECONDS);
        }
    }
}
