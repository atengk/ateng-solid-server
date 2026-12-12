package io.github.atengk.solid;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.boot.mybatisplus.handler.EncryptTypeHandler;
import io.github.atengk.boot.webhook.constant.WebhookHeaderConstants;
import io.github.atengk.boot.webhook.model.WebhookVerifyResult;
import io.github.atengk.boot.webhook.template.WebhookTemplate;
import io.github.atengk.solid.common.event.UserDeletedEvent;
import io.github.atengk.solid.common.spi.open.NoopOpenWebhookEventPublisher;
import io.github.atengk.solid.common.spi.open.OpenAppContextHolder;
import io.github.atengk.solid.common.spi.open.OpenWebhookEventPublisher;
import io.github.atengk.solid.ext.open.platform.enums.ExtOpenPlatformResultCode;
import io.github.atengk.solid.ext.open.platform.enums.OpenWebhookDeliveryStatusEnum;
import io.github.atengk.solid.ext.open.platform.scheduler.OpenPlatformLogCleanupScheduler;
import io.github.atengk.solid.ext.open.platform.scheduler.OpenWebhookRetryScheduler;
import io.github.atengk.solid.ext.open.platform.service.OpenWebhookDeliveryService;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.autoconfigure.web.servlet.SpringBootMockMvcBuilderCustomizer;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 出站 Webhook 订阅治理、事件目录、管理台测试推送与双密钥轮换吊销、{@link UserDeletedEvent} 事务
 * {@code afterCommit} 投递、熔断与静默计数复位、CAS 租约重投、不可变死信重放以及低峰清理单体全链路集成测试。
 *
 * @author Ateng
 * @since 2026-12-12
 */
class ExtOpenPlatformWebhookIntegrationTest {

    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";
    private static final String TEST_CRYPTO_KEY = "ateng-solid-test-deterministic-key-32b";

    @AfterEach
    void clearContexts() {
        OpenAppContextHolder.clear();
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
        EncryptTypeHandler.setGlobalSecretKey(TEST_CRYPTO_KEY);
    }

    @Test
    @DisplayName("扩展关闭态（enabled=false）下自动回落 NoopOpenWebhookEventPublisher 且绝不注册 Webhook 控制器")
    void shouldFallbackToNoopPublisherWhenDisabled() {
        String dbUrl = "jdbc:h2:mem:ext_wh_off_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, false)) {
            OpenWebhookEventPublisher publisher = ctx.getBean(OpenWebhookEventPublisher.class);
            assertThat(publisher).isInstanceOf(NoopOpenWebhookEventPublisher.class);
            assertThat(ctx.containsBean("openWebhookController")).isFalse();
        }
    }

    @ParameterizedTest(name = "Webhook 双库集成测试：{0}")
    @ValueSource(strings = {"MySQL", "PostgreSQL"})
    @DisplayName("完整执行 Webhook CRUD、真实签名验签、事务 afterCommit、熔断静默复位、租约重投、不可变重放与日志清理")
    void shouldExecuteEndToEndWebhookLifecycleInDualDialects(String mode) throws Exception {
        List<CapturedWebhookHttp> captured = new CopyOnWriteArrayList<>();
        AtomicInteger statusToReturn = new AtomicInteger(200);
        HttpServer receiver = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        int port = receiver.getAddress().getPort();
        receiver.createContext("/webhook-sink", exchange -> {
            byte[] body = exchange.getRequestBody().readAllBytes();
            captured.add(new CapturedWebhookHttp(exchange.getRequestHeaders(), body));
            int code = statusToReturn.get();
            byte[] resp = (code == 200 ? "{\"received\":true}" : "upstream unavailable")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(code, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        receiver.start();

        String dbUrl = "jdbc:h2:mem:ext_wh_" + mode.toLowerCase() + "_" + System.nanoTime()
                + ";MODE=" + mode + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, true)) {
            assertThat(ctx.getBean(OpenWebhookEventPublisher.class)).isInstanceOf(OpenWebhookDeliveryService.class);

            Spec4TestFixtures.TenantMappers mappers = new Spec4TestFixtures.TenantMappers(
                    ctx.getBean(SysTenantPackageMapper.class),
                    ctx.getBean(SysTenantPackageMenuMapper.class),
                    ctx.getBean(SysTenantMapper.class),
                    ctx.getBean(SysRoleMapper.class),
                    ctx.getBean(SysRoleMenuMapper.class),
                    ctx.getBean(SysUserMapper.class),
                    ctx.getBean(SysUserRoleMapper.class)
            );
            Spec4TestFixtures.seedTenantWithUser(
                    mappers,
                    new Spec4TestFixtures.TenantSeed(
                            9901L, "Webhook 租户套餐", 9910L, "T9910", "Webhook 集成租户",
                            9920L, "Webhook 管理员", "open_wh_admin", 9930L,
                            "wh_admin_user", "Webhook 运维", "Ateng@9901",
                            List.of(1000L, 2000L, 55000L, 55001L, 55002L, 55003L, 55004L, 55005L, 55006L, 55007L)
                    )
            );

            MockMvc mockMvc = buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            WebhookTemplate webhookTemplate = ctx.getBean(WebhookTemplate.class);

            String token = Spec4TestFixtures.loginAndGetToken(mockMvc, mapper, "T9910", "wh_admin_user", "Ateng@9901");

            // 1. 查事件目录（含 open.ping.test 与 system.user.deleted）
            MvcResult eventsRes = mockMvc.perform(get("/admin/ext/open-platform/event-types")
                            .header(ADMIN_TOKEN_HEADER, token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            assertThat(eventsRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .contains("open.ping.test")
                    .contains("system.user.deleted");

            // 2. 先创建一个开放应用用于弱关联绑定，随后验证创建订阅返回一次性 whsec_ 且加密落库
            String appBody = mapper.writeValueAsString(Map.of(
                    "appName", "关联接收端应用",
                    "scopes", List.of("open:ping:read")
            ));
            MvcResult appRes = mockMvc.perform(post("/admin/ext/open-platform/apps")
                            .header(ADMIN_TOKEN_HEADER, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(appBody))
                    .andExpect(status().isOk())
                    .andReturn();
            long appId = Long.parseLong(mapper.readTree(
                    appRes.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data").path("id").asText());

            String createHookBody = mapper.writeValueAsString(Map.of(
                    "appId", appId,
                    "webhookName", "用户事件回调端点",
                    "targetUrl", "http://127.0.0.1:" + port + "/webhook-sink",
                    "subscribedEvents", List.of("open.ping.test", "system.user.deleted"),
                    "customHeaders", Map.of("X-Partner-Tag", "solid-wh"),
                    "timeoutMs", 4000,
                    "maxRetries", 3
            ));
            MvcResult hookRes = mockMvc.perform(post("/admin/ext/open-platform/webhooks")
                            .header(ADMIN_TOKEN_HEADER, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(createHookBody))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            JsonNode hookCreatedData = mapper.readTree(
                    hookRes.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data");
            long webhookId = Long.parseLong(hookCreatedData.path("id").asText());
            String firstWhsec = hookCreatedData.path("webhookSecret").asText();
            assertThat(firstWhsec).startsWith(WebhookHeaderConstants.SECRET_PREFIX);

            String whCipherInDb = jdbc.queryForObject(
                    "SELECT webhook_secret FROM ext_open_webhook WHERE id = ?", String.class, webhookId);
            assertThat(whCipherInDb).isNotEqualTo(firstWhsec).doesNotStartWith(WebhookHeaderConstants.SECRET_PREFIX);

            // 3. 绑定不存在的 appId 必须拦截 116019
            String invalidBindBody = mapper.writeValueAsString(Map.of(
                    "appId", 999999999L,
                    "webhookName", "非法应用绑定",
                    "targetUrl", "http://127.0.0.1:" + port + "/webhook-sink",
                    "subscribedEvents", List.of("open.ping.test")
            ));
            mockMvc.perform(post("/admin/ext/open-platform/webhooks")
                            .header(ADMIN_TOKEN_HEADER, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(invalidBindBody))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtOpenPlatformResultCode.OPEN_WEBHOOK_APP_BIND_INVALID.getCode()));

            // 4. 轮换 Webhook 密钥（宽限 24h）并测试推送验证双签名均可被 WebhookTemplate#verify 通过
            MvcResult rotateWhRes = mockMvc.perform(post("/admin/ext/open-platform/webhooks/" + webhookId + "/rotate-secret")
                            .header(ADMIN_TOKEN_HEADER, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"gracePeriodHours\":24}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            String secondWhsec = mapper.readTree(
                    rotateWhRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("data").path("webhookSecret").asText();
            assertThat(secondWhsec).startsWith(WebhookHeaderConstants.SECRET_PREFIX).isNotEqualTo(firstWhsec);

            captured.clear();
            mockMvc.perform(post("/admin/ext/open-platform/webhooks/" + webhookId + "/test")
                            .header(ADMIN_TOKEN_HEADER, token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.success").value(true));
            assertThat(captured).hasSize(1);
            CapturedWebhookHttp testHttp = captured.get(0);
            assertThat(testHttp.headers().getFirst("X-Partner-Tag")).isEqualTo("solid-wh");
            String sigHeader = testHttp.headers().getFirst(WebhookHeaderConstants.WEBHOOK_SIGNATURE);
            String whIdHdr = testHttp.headers().getFirst(WebhookHeaderConstants.WEBHOOK_ID);
            String tsHdr = testHttp.headers().getFirst(WebhookHeaderConstants.WEBHOOK_TIMESTAMP);
            WebhookVerifyResult verifyOld = webhookTemplate.verify(
                    testHttp.body(), sigHeader, whIdHdr, tsHdr, List.of(firstWhsec), Duration.ofMinutes(5));
            WebhookVerifyResult verifyNew = webhookTemplate.verify(
                    testHttp.body(), sigHeader, whIdHdr, tsHdr, List.of(secondWhsec), Duration.ofMinutes(5));
            assertThat(verifyOld.valid()).isTrue();
            assertThat(verifyNew.valid()).isTrue();

            // 5. 软删弱关联 App 后，Webhook 仅解绑 app_id=NULL 仍正常存活接收事务提交后的 UserDeletedEvent
            mockMvc.perform(delete("/admin/ext/open-platform/apps/" + appId)
                            .header(ADMIN_TOKEN_HEADER, token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            TransactionTemplate txTemplate = ctx.getBean(TransactionTemplate.class);
            ApplicationEventPublisher eventPublisher = ctx.getBean(ApplicationEventPublisher.class);
            captured.clear();

            // 5.1 事务回滚：绝不外发 Webhook
            txTemplate.executeWithoutResult(status -> {
                eventPublisher.publishEvent(UserDeletedEvent.builder()
                        .tenantId(9910L)
                        .userIds(List.of(77701L))
                        .build());
                status.setRollbackOnly();
            });
            Thread.sleep(200L);
            assertThat(captured).isEmpty();

            // 5.2 事务提交：发出零 PII 载荷 {"userId":"77702"}
            txTemplate.executeWithoutResult(status -> eventPublisher.publishEvent(UserDeletedEvent.builder()
                    .tenantId(9910L)
                    .userIds(List.of(77702L))
                    .build()));
            waitUntilCapturedSize(captured, 1);
            JsonNode delEnvelope = mapper.readTree(captured.get(0).body());
            assertThat(delEnvelope.path("eventType").asText()).isEqualTo("system.user.deleted");
            assertThat(delEnvelope.path("data").size()).isEqualTo(1);
            assertThat(delEnvelope.path("data").path("userId").asText()).isEqualTo("77702");

            // 6. 远端连续 500 达到熔断阈值 2 -> CIRCUIT_OPEN，再发事件静默递增 skippedCount 且不落新日志
            statusToReturn.set(500);
            captured.clear();
            OpenWebhookEventPublisher whPublisher = ctx.getBean(OpenWebhookEventPublisher.class);
            whPublisher.publish(9910L, "system.user.deleted", Map.of("userId", "88001"));
            waitUntilConsecutiveFailures(jdbc, webhookId, 1);
            whPublisher.publish(9910L, "system.user.deleted", Map.of("userId", "88002"));
            waitUntilStatus(jdbc, webhookId, "CIRCUIT_OPEN");

            long logsBeforeSkipped = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM ext_open_webhook_log WHERE webhook_id = ?", Long.class, webhookId);
            whPublisher.publish(9910L, "system.user.deleted", Map.of("userId", "88003"));
            waitUntilSkippedCount(jdbc, webhookId, 1L);
            long logsAfterSkipped = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM ext_open_webhook_log WHERE webhook_id = ?", Long.class, webhookId);
            assertThat(logsAfterSkipped).isEqualTo(logsBeforeSkipped);

            // 直接 PUT status=ACTIVE 在熔断态必须拒绝（116017）
            mockMvc.perform(put("/admin/ext/open-platform/webhooks/" + webhookId + "/status")
                            .header(ADMIN_TOKEN_HEADER, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"status\":\"ACTIVE\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtOpenPlatformResultCode.OPEN_WEBHOOK_CIRCUIT_OPEN.getCode()));

            // 7. 重置熔断后，恢复远端 200；验证 15 秒 CAS 租约重试调度器与不可变死信重放
            mockMvc.perform(post("/admin/ext/open-platform/webhooks/" + webhookId + "/reset-circuit")
                            .header(ADMIN_TOKEN_HEADER, token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            Long pendingLogId = jdbc.queryForObject(
                    "SELECT id FROM ext_open_webhook_log WHERE webhook_id = ? AND delivery_status = 'PENDING_RETRY' ORDER BY id ASC LIMIT 1",
                    Long.class,
                    webhookId
            );
            assertThat(pendingLogId).isNotNull();
            jdbc.update(
                    "UPDATE ext_open_webhook_log SET next_retry_time = ? WHERE id = ?",
                    Timestamp.valueOf(LocalDateTime.now().minusMinutes(1)),
                    pendingLogId
            );

            statusToReturn.set(200);
            int retried = ctx.getBean(OpenWebhookRetryScheduler.class).pollAndProcessDueRetries();
            assertThat(retried).isGreaterThanOrEqualTo(1);
            String retriedStatus = jdbc.queryForObject(
                    "SELECT delivery_status FROM ext_open_webhook_log WHERE id = ?", String.class, pendingLogId);
            assertThat(retriedStatus).isEqualTo(OpenWebhookDeliveryStatusEnum.SUCCESS.getCode());

            // 构造一条 DEAD_LETTER 进行不可变人工重放（生成新行 replay_from_log_id 且原行不变）
            Long deadLetterLogId = jdbc.queryForObject(
                    "SELECT id FROM ext_open_webhook_log WHERE webhook_id = ? AND delivery_status = 'PENDING_RETRY' ORDER BY id DESC LIMIT 1",
                    Long.class,
                    webhookId
            );
            assertThat(deadLetterLogId).isNotNull();
            jdbc.update(
                    "UPDATE ext_open_webhook_log SET delivery_status = 'DEAD_LETTER', next_retry_time = NULL WHERE id = ?",
                    deadLetterLogId
            );

            MvcResult replayRes = mockMvc.perform(post("/admin/ext/open-platform/webhook-logs/" + deadLetterLogId + "/replay")
                            .header(ADMIN_TOKEN_HEADER, token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.deliveryStatus").value("SUCCESS"))
                    .andExpect(jsonPath("$.data.replayFromLogId").value(String.valueOf(deadLetterLogId)))
                    .andReturn();
            long newReplayId = Long.parseLong(mapper.readTree(
                    replayRes.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data").path("id").asText());
            assertThat(newReplayId).isNotEqualTo(deadLetterLogId);
            String origStatusUnchanged = jdbc.queryForObject(
                    "SELECT delivery_status FROM ext_open_webhook_log WHERE id = ?", String.class, deadLetterLogId);
            assertThat(origStatusUnchanged).isEqualTo("DEAD_LETTER");

            // 8. 插入两条 45 天前历史双日志并触发夜间低峰清理调度器验证不误删当天记录
            Timestamp oldTs = Timestamp.valueOf(LocalDateTime.now().minusDays(45));
            jdbc.update(
                    "INSERT INTO ext_open_call_log (id, tenant_id, app_id, app_key, http_method, request_path, client_ip, http_status, biz_code, duration_ms, create_time) "
                            + "VALUES (?, 9910, 0, 'ak_old', 'GET', '/open/v1/ping', '127.0.0.1', 200, 200, 5, ?)",
                    990001L, oldTs
            );
            jdbc.update(
                    "INSERT INTO ext_open_webhook_log (id, tenant_id, webhook_id, event_id, event_type, target_url_masked, payload_json, delivery_status, duration_ms, retry_count, max_retries, is_test, create_time, update_time) "
                            + "VALUES (?, 9910, ?, 'evt_old', 'open.ping.test', 'http://127.0.0.1/hook', '{}', 'SUCCESS', 10, 0, 5, 0, ?, ?)",
                    990002L, webhookId, oldTs, oldTs
            );

            OpenPlatformLogCleanupScheduler.CleanupSummary cleanup =
                    ctx.getBean(OpenPlatformLogCleanupScheduler.class).cleanExpiredLogs();
            assertThat(cleanup.deletedCallLogs()).isEqualTo(1L);
            assertThat(cleanup.deletedWebhookLogs()).isEqualTo(1L);
            Integer remainingFreshWhLogs = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM ext_open_webhook_log WHERE webhook_id = ?", Integer.class, webhookId);
            assertThat(remainingFreshWhLogs).isGreaterThanOrEqualTo(3);
        } finally {
            receiver.stop(0);
        }
    }

    private static void waitUntilCapturedSize(List<CapturedWebhookHttp> captured, int expected) throws Exception {
        long deadline = System.currentTimeMillis() + 5000L;
        while (System.currentTimeMillis() < deadline) {
            if (captured.size() >= expected) {
                return;
            }
            Thread.sleep(40L);
        }
        throw new AssertionError("等待本地 Webhook HttpServer 收到 " + expected + " 次回调超时，当前=" + captured.size());
    }

    private static void waitUntilConsecutiveFailures(JdbcTemplate jdbc, long webhookId, int expected) throws Exception {
        long deadline = System.currentTimeMillis() + 5000L;
        while (System.currentTimeMillis() < deadline) {
            Integer count = jdbc.queryForObject(
                    "SELECT consecutive_failures FROM ext_open_webhook WHERE id = ?", Integer.class, webhookId);
            if (count != null && count >= expected) {
                return;
            }
            Thread.sleep(40L);
        }
        throw new AssertionError("等待连续失败计数达到 " + expected + " 超时");
    }

    private static void waitUntilStatus(JdbcTemplate jdbc, long webhookId, String expected) throws Exception {
        long deadline = System.currentTimeMillis() + 5000L;
        while (System.currentTimeMillis() < deadline) {
            String status = jdbc.queryForObject(
                    "SELECT status FROM ext_open_webhook WHERE id = ?", String.class, webhookId);
            if (expected.equals(status)) {
                return;
            }
            Thread.sleep(40L);
        }
        throw new AssertionError("等待 Webhook 状态跃迁至 " + expected + " 超时");
    }

    private static void waitUntilSkippedCount(JdbcTemplate jdbc, long webhookId, long expected) throws Exception {
        long deadline = System.currentTimeMillis() + 5000L;
        while (System.currentTimeMillis() < deadline) {
            Long count = jdbc.queryForObject(
                    "SELECT skipped_count FROM ext_open_webhook WHERE id = ?", Long.class, webhookId);
            if (count != null && count >= expected) {
                return;
            }
            Thread.sleep(40L);
        }
        throw new AssertionError("等待 skipped_count 达到 " + expected + " 超时");
    }

    private static ConfigurableApplicationContext startContext(String dbUrl, boolean enabled) {
        return new SpringApplicationBuilder(SolidApplication.class)
                .run(
                        "--spring.profiles.active=test",
                        "--server.port=0",
                        "--spring.main.banner-mode=off",
                        "--spring.flyway.enabled=true",
                        "--spring.datasource.url=" + dbUrl,
                        "--ateng.solid.init.enabled=true",
                        "--ateng.solid.init.super-admin-password=Ateng@Test2026",
                        "--ateng.solid.auth.captcha-enabled=false",
                        "--ateng.solid.tenant.enabled=true",
                        "--ateng.boot.mybatis-plus.tenant.enabled=true",
                        "--ateng.solid.ext.open-platform.enabled=" + enabled,
                        "--ateng.solid.ext.open-platform.cache-ttl-seconds=0",
                        "--ateng.solid.ext.open-platform.webhook.circuit-breaker-threshold=2",
                        "--ateng.boot.webhook.enabled=" + enabled,
                        "--ateng.boot.webhook.security.http-allowed-hosts[0]=127.0.0.1",
                        "--ateng.boot.webhook.security.private-address-allowed-hosts[0]=127.0.0.1"
                );
    }

    private static MockMvc buildMockMvc(ConfigurableApplicationContext ctx) {
        WebApplicationContext wac = (WebApplicationContext) ctx;
        DefaultMockMvcBuilder builder = MockMvcBuilders.webAppContextSetup(wac);
        new SpringBootMockMvcBuilderCustomizer(wac).customize(builder);
        return builder.build();
    }

    private record CapturedWebhookHttp(Headers headers, byte[] body) {
    }
}
