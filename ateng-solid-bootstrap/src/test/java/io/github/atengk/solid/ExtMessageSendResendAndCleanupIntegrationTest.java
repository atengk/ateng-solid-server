package io.github.atengk.solid;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.core.util.PasswordUtil;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.spi.message.MessageSendCommand;
import io.github.atengk.solid.common.spi.message.MessageSendService;
import io.github.atengk.solid.ext.message.scheduler.MessageLogCleanupScheduler;
import io.github.atengk.solid.ext.message.service.ExtMessageSendService;
import io.github.atengk.solid.system.entity.SysUser;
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
import org.slf4j.MDC;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.autoconfigure.web.servlet.SpringBootMockMvcBuilderCustomizer;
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
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code ext-message} 端到端发信引擎覆盖、零 PII 选人接口、失败密文按需落库、
 * 根行 CAS 不可变重发、事务提交后发送守卫与定时台账清理集成测试。
 *
 * @author Ateng
 * @since 2026-12-13
 */
class ExtMessageSendResendAndCleanupIntegrationTest {

    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";

    @AfterEach
    void clearContexts() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
    }

    @Test
    @DisplayName("完整端到端验证：零 PII 选人、HTTP 500 失败加密落库、CAS 不可变重发闭环、sendAfterCommit 与过期日志清理")
    void shouldVerifySendResendAfterCommitAndCleanupEndToEnd() throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_msg_send_e2e_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";

        AtomicInteger stubStatusCode = new AtomicInteger(500);
        List<String> receivedBodies = new CopyOnWriteArrayList<>();

        HttpServer stubRobotServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        stubRobotServer.createContext("/wecom/e2e", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            receivedBodies.add(body);
            int code = stubStatusCode.get();
            byte[] resp = (code == 200
                    ? "{\"errcode\":0,\"errmsg\":\"ok\"}"
                    : "{\"errcode\":50001,\"errmsg\":\"simulated upstream error\"}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(code, resp.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(resp);
            }
        });
        stubRobotServer.start();

        try (ConfigurableApplicationContext ctx = startContext(dbUrl)) {
            MessageSendService sendService = ctx.getBean(MessageSendService.class);
            assertThat(sendService).isInstanceOf(ExtMessageSendService.class);

            // 1. 初始化多租户管理员与同租户含敏感手机号/邮箱的内部员工
            Spec4TestFixtures.TenantMappers mappers = new Spec4TestFixtures.TenantMappers(
                    ctx.getBean(SysTenantPackageMapper.class),
                    ctx.getBean(SysTenantPackageMenuMapper.class),
                    ctx.getBean(SysTenantMapper.class),
                    ctx.getBean(SysRoleMapper.class),
                    ctx.getBean(SysRoleMenuMapper.class),
                    ctx.getBean(SysUserMapper.class),
                    ctx.getBean(SysUserRoleMapper.class)
            );
            Spec4TestFixtures.seedTenantWithUser(mappers, new Spec4TestFixtures.TenantSeed(
                    9930L, "全能消息套餐",
                    9931L, "sendcorp", "发信测试公司",
                    9932L, "消息主管理员", "send_admin",
                    9933L, "sendadmin", "发信管理员", "Ateng@Msg2026",
                    List.of(2000L, 57000L, 57001L, 57002L, 57003L, 57004L, 57005L)
            ));

            TenantContextHolder.runWithTenant(9931L, () -> {
                SysUser emp = new SysUser();
                emp.setId(9934L);
                emp.setTenantId(9931L);
                emp.setUsername("zhangsan");
                emp.setNickname("张三测试");
                emp.setPassword(PasswordUtil.hash("Ateng@Emp2026"));
                emp.setPhone("13800139934");
                emp.setEmail("zhangsan@sendcorp.example.com");
                emp.setStatus(CommonStatusEnum.NORMAL.getCode());
                mappers.userMapper().insert(emp);
            });

            MockMvc mockMvc = buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String token = Spec4TestFixtures.loginAndGetToken(
                    mockMvc, mapper, "sendcorp", "sendadmin", "Ateng@Msg2026");

            // 2. 验证零 PII 选人接口绝不泄露手机号或邮箱
            MvcResult recipientRes = mockMvc.perform(get("/admin/ext/message/recipient-users")
                            .header(ADMIN_TOKEN_HEADER, token)
                            .param("keyword", "zhang")
                            .param("limit", "10"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data[0].username").value("zhangsan"))
                    .andReturn();
            String recipientJson = recipientRes.getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertThat(recipientJson)
                    .doesNotContain("13800139934")
                    .doesNotContain("zhangsan@sendcorp.example.com")
                    .doesNotContain("phone")
                    .doesNotContain("email");

            // 3. 创建本地企微渠道与模板
            String hookUrl = "http://127.0.0.1:" + stubRobotServer.getAddress().getPort()
                    + "/wecom/e2e?key=e2e-webhook-secret";
            MvcResult chRes = mockMvc.perform(post("/admin/ext/message/channels")
                            .header(ADMIN_TOKEN_HEADER, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "channelName", "E2E 企微群",
                                    "channelCode", "wecom_e2e",
                                    "channelType", "WECOM",
                                    "isDefault", 1,
                                    "publicConfig", Map.of("permitsPerMinute", 60),
                                    "secretConfig", Map.of("webhookUrl", hookUrl)
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            long channelId = mapper.readTree(chRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("data").path("id").asLong();

            mockMvc.perform(post("/admin/ext/message/templates")
                            .header(ADMIN_TOKEN_HEADER, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "templateName", "系统告警",
                                    "templateCode", "sys_alert_e2e",
                                    "channelType", "WECOM",
                                    "channelId", channelId,
                                    "contentType", "TEXT",
                                    "contentTemplate", "告警事件: ${event}",
                                    "variableSchema", List.of(
                                            Map.of("key", "event", "label", "事件", "required", true)
                                    ),
                                    "allowMentionAll", 1
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            // 4. 初始 Stub 返回 HTTP 500 导致正式发送失败 -> 验证仅正式失败可重发行落库密文，VO 绝不泄密
            MvcResult failSendRes = mockMvc.perform(post("/admin/ext/message/send")
                            .header(ADMIN_TOKEN_HEADER, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "templateCode", "sys_alert_e2e",
                                    "variables", Map.of("event", "CPU 超过 90%"),
                                    "bizType", "MONITOR",
                                    "bizId", "M-1001"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.status").value("FAILED"))
                    .andExpect(jsonPath("$.data.failedCount").value(1))
                    .andReturn();
            long failedLogId = mapper.readTree(failSendRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("data").path("items").get(0).path("logId").asLong();

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Map<String, Object> storedRootRow = jdbc.queryForMap(
                    "SELECT status, is_test, retryable, retry_count, retry_resolved, "
                            + "receiver_encrypted, resend_payload_json FROM ext_message_log WHERE id = ?",
                    failedLogId
            );
            assertThat(col(storedRootRow, "status")).isEqualTo("FAILED");
            assertThat(numCol(storedRootRow, "is_test")).isZero();
            assertThat(numCol(storedRootRow, "retryable")).isEqualTo(1);
            assertThat(numCol(storedRootRow, "retry_count")).isZero();
            assertThat(numCol(storedRootRow, "retry_resolved")).isZero();
            assertThat(String.valueOf(col(storedRootRow, "receiver_encrypted"))).startsWith("v1:");
            assertThat(String.valueOf(col(storedRootRow, "resend_payload_json"))).startsWith("v1:");

            MvcResult detailRes = mockMvc.perform(get("/admin/ext/message/logs/" + failedLogId)
                            .header(ADMIN_TOKEN_HEADER, token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.canResend").value(true))
                    .andExpect(jsonPath("$.data.renderedSnippet").value(org.hamcrest.Matchers.containsString("CPU")))
                    .andReturn();
            String detailJson = detailRes.getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertThat(detailJson)
                    .doesNotContain("receiverEncrypted")
                    .doesNotContain("resendPayloadJson")
                    .doesNotContain("e2e-webhook-secret");

            // 5. 切换 Stub 返回 HTTP 200 -> 执行不可变重发并校验根行 CAS 闭环与二次重发阻断 118021
            stubStatusCode.set(200);
            MvcResult resendRes = mockMvc.perform(post("/admin/ext/message/logs/" + failedLogId + "/resend")
                            .header(ADMIN_TOKEN_HEADER, token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.rootLogId").value(failedLogId))
                    .andExpect(jsonPath("$.data.retryFromLogId").value(failedLogId))
                    .andExpect(jsonPath("$.data.status").value("SUCCESS"))
                    .andExpect(jsonPath("$.data.retryResolved").value(1))
                    .andExpect(jsonPath("$.data.canResend").value(false))
                    .andReturn();
            long childLogId = mapper.readTree(resendRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("data").path("id").asLong();
            assertThat(childLogId).isNotEqualTo(failedLogId);

            Map<String, Object> updatedRoot = jdbc.queryForMap(
                    "SELECT status, retry_count, retry_resolved FROM ext_message_log WHERE id = ?",
                    failedLogId
            );
            assertThat(col(updatedRoot, "status")).isEqualTo("FAILED");
            assertThat(numCol(updatedRoot, "retry_count")).isEqualTo(1);
            assertThat(numCol(updatedRoot, "retry_resolved")).isEqualTo(1);

            mockMvc.perform(post("/admin/ext/message/logs/" + failedLogId + "/resend")
                            .header(ADMIN_TOKEN_HEADER, token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(118021));

            // 6. 验证 sendAfterCommit：事务回滚绝不投递、提交后异步送达
            int bodiesBeforeTx = receivedBodies.size();
            TransactionTemplate txTemplate = ctx.getBean(TransactionTemplate.class);
            txTemplate.executeWithoutResult(status -> {
                sendService.sendAfterCommit(new MessageSendCommand(
                        9931L, "sys_alert_e2e", null, List.of(), List.of(),
                        Map.of("event", "ROLLBACK_MUST_NOT_SEND"), "TX", "RB1", List.of(), List.of(), false
                ));
                status.setRollbackOnly();
            });
            Thread.sleep(120L);
            assertThat(receivedBodies).hasSize(bodiesBeforeTx);

            txTemplate.executeWithoutResult(status -> sendService.sendAfterCommit(new MessageSendCommand(
                    9931L, "sys_alert_e2e", null, List.of(), List.of(),
                    Map.of("event", "COMMIT_SHOULD_SEND"), "TX", "CM1", List.of(), List.of(), false
            )));
            long deadline = System.currentTimeMillis() + 3000L;
            while (receivedBodies.stream().noneMatch(b -> b.contains("COMMIT_SHOULD_SEND"))
                    && System.currentTimeMillis() < deadline) {
                Thread.sleep(25L);
            }
            assertThat(receivedBodies).anyMatch(b -> b.contains("COMMIT_SHOULD_SEND"));
            assertThat(receivedBodies).noneMatch(b -> b.contains("ROLLBACK_MUST_NOT_SEND"));

            // 7. 构造一条 40 天前的历史台账，验证 MessageLogCleanupScheduler 仅清理过期日志、保留当日日志
            long expiredId = 8800001L;
            LocalDateTime expiredTime = LocalDateTime.now().minusDays(40);
            jdbc.update(
                    "INSERT INTO ext_message_log (id, tenant_id, batch_id, root_log_id, channel_type, "
                            + "receiver_type, receiver_masked, status, duration_ms, is_test, retryable, "
                            + "retry_count, retry_resolved, create_by, create_time, update_time) "
                            + "VALUES (?, ?, ?, ?, 'WECOM', 'ROBOT', 'old', 'SUCCESS', 10, 0, 0, 0, 0, 'SYSTEM', ?, ?)",
                    expiredId, 9931L, "old-batch", expiredId,
                    Timestamp.valueOf(expiredTime), Timestamp.valueOf(expiredTime)
            );
            MessageLogCleanupScheduler cleanupScheduler = ctx.getBean(MessageLogCleanupScheduler.class);
            MessageLogCleanupScheduler.CleanupSummary summary = cleanupScheduler.cleanExpiredLogs();
            assertThat(summary.lockAcquired()).isTrue();
            assertThat(summary.deletedLogs()).isEqualTo(1L);

            Integer expiredRemaining = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM ext_message_log WHERE id = ?", Integer.class, expiredId);
            Integer recentRemaining = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM ext_message_log WHERE id = ?", Integer.class, childLogId);
            assertThat(expiredRemaining).isZero();
            assertThat(recentRemaining).isEqualTo(1);
        } finally {
            stubRobotServer.stop(0);
        }
    }

    private static Object col(Map<String, Object> row, String name) {
        if (row.containsKey(name)) {
            return row.get(name);
        }
        String upper = name.toUpperCase(Locale.ROOT);
        if (row.containsKey(upper)) {
            return row.get(upper);
        }
        String lower = name.toLowerCase(Locale.ROOT);
        return row.get(lower);
    }

    private static int numCol(Map<String, Object> row, String name) {
        Object val = col(row, name);
        return val instanceof Number number ? number.intValue() : -1;
    }

    private static ConfigurableApplicationContext startContext(String dbUrl) {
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
                        "--ateng.solid.ext.message.enabled=true",
                        "--ateng.solid.ext.message.allow-private-webhook-in-non-prod=true"
                );
    }

    private static MockMvc buildMockMvc(ConfigurableApplicationContext ctx) {
        WebApplicationContext wac = (WebApplicationContext) ctx;
        DefaultMockMvcBuilder builder = MockMvcBuilders.webAppContextSetup(wac);
        new SpringBootMockMvcBuilderCustomizer(wac).customize(builder);
        return builder.build();
    }
}
