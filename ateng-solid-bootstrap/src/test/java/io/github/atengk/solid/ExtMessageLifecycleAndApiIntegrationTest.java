package io.github.atengk.solid;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.core.spi.TenantIgnoreTableProvider;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.common.spi.message.MessageSendCommand;
import io.github.atengk.solid.common.spi.message.MessageSendResult;
import io.github.atengk.solid.common.spi.message.MessageSendService;
import io.github.atengk.solid.common.spi.message.MessageSendStatus;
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
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 多通道消息中心扩展（{@code ext-message}）关闭零装配、H2 MySQL/PostgreSQL 双库独立 Flyway 迁移、
 * {@code 57000 ~ 57005} 菜单种子、渠道与模板全生命周期、防注入权威预览与本地 {@link HttpServer} 连通性试发集成测试。
 *
 * @author Ateng
 * @since 2026-12-13
 */
class ExtMessageLifecycleAndApiIntegrationTest {

    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";

    @AfterEach
    void clearContexts() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
    }

    @Test
    @DisplayName("默认关闭态（enabled=false）下零装配、零建表、零菜单种子且后台接口未挂载")
    void shouldStayCompletelyAbsentWhenDisabled() throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_message_off_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, false, false, false)) {
            assertThat(ctx.getBeansOfType(SolidExtensionDescriptor.class).values())
                    .extracting(SolidExtensionDescriptor::getExtensionId)
                    .doesNotContain("message");
            assertThat(ctx.getBeansOfType(FlywayModuleRegistration.class))
                    .doesNotContainKey("extMessageFlywayRegistration");
            assertThat(ctx.containsBean("messageChannelController")).isFalse();
            assertThat(ctx.containsBean("messageTemplateController")).isFalse();

            // 本工单期间 MessageSendService 仍由 NoopMessageSendService 兜底
            MessageSendService sendService = ctx.getBean(MessageSendService.class);
            MessageSendResult noopResult = sendService.send(new MessageSendCommand(
                    0L, "tpl", "ch", List.of(), List.of(), Map.of(), "BIZ", "1", List.of(), List.of(), false
            ));
            assertThat(noopResult.status()).isEqualTo(MessageSendStatus.SKIPPED);

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN "
                            + "('ext_message_channel', 'ext_message_template', 'ext_message_log', "
                            + "'flyway_schema_history_ext_message')",
                    Integer.class
            );
            Integer menuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 57000 AND 57005",
                    Integer.class
            );
            assertThat(tableCount).isZero();
            assertThat(menuCount).isZero();

            MockMvc mockMvc = buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String token = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);
            mockMvc.perform(get("/admin/ext/message/channels/page").header(ADMIN_TOKEN_HEADER, token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(404));
        }
    }

    @ParameterizedTest(name = "enabled=true 双库模式：{0}")
    @ValueSource(strings = {"MySQL", "PostgreSQL"})
    @DisplayName("开启态完整执行双库迁移建表、凭据严格加密、渠道与模板生命周期、权威预览及本地试发台账写入")
    void shouldExecuteFullLifecycleAndApiInDualDialects(String mode) throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_message_" + mode.toLowerCase() + "_" + System.nanoTime()
                + ";MODE=" + mode + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        AtomicReference<String> receivedWebhookBody = new AtomicReference<>();
        HttpServer mockRobotServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockRobotServer.createContext("/wecom/hook", exchange -> {
            receivedWebhookBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] ok = "{\"errcode\":0,\"errmsg\":\"ok\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, ok.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(ok);
            }
        });
        mockRobotServer.start();

        try (ConfigurableApplicationContext ctx = startContext(dbUrl, true, true, true)) {
            assertThat(ctx.getBeansOfType(SolidExtensionDescriptor.class).values())
                    .anySatisfy(descriptor -> {
                        assertThat(descriptor.getExtensionId()).isEqualTo("message");
                        assertThat(descriptor.exposeBeforeLogin()).isFalse();
                        assertThat(descriptor.isMonolithOnlyForFrontend()).isFalse();
                        assertThat(descriptor.isTenantPackageGated()).isTrue();
                    });
            assertThat(ctx.getBeansOfType(FlywayModuleRegistration.class))
                    .containsKey("extMessageFlywayRegistration");

            Set<String> ignoredTables = new HashSet<>();
            for (TenantIgnoreTableProvider provider : ctx.getBeansOfType(TenantIgnoreTableProvider.class).values()) {
                ignoredTables.addAll(provider.getIgnoreTables());
            }
            assertThat(ignoredTables).doesNotContain(
                    "ext_message_channel", "ext_message_template", "ext_message_log");

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN "
                            + "('ext_message_channel', 'ext_message_template', 'ext_message_log', "
                            + "'flyway_schema_history_ext_message')",
                    Integer.class
            );
            Integer menuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 57000 AND 57005 AND platform_only = 0",
                    Integer.class
            );
            Integer presetChannelCount = jdbc.queryForObject("SELECT COUNT(*) FROM ext_message_channel", Integer.class);
            assertThat(tableCount).isEqualTo(4);
            assertThat(menuCount).isEqualTo(6);
            assertThat(presetChannelCount).isZero();

            // 1. 种子多租户管理员与授权菜单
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
                    9920L, "消息中心全功能套餐",
                    9921L, "msgcorp", "消息中心测试企业",
                    9922L, "消息管理员", "msg_admin",
                    9923L, "msgadmin", "消息管理员", "Ateng@Msg2026",
                    List.of(2000L, 57000L, 57001L, 57002L, 57003L, 57004L, 57005L)
            ));

            MockMvc mockMvc = buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String tenantToken = Spec4TestFixtures.loginAndGetToken(
                    mockMvc, mapper, "msgcorp", "msgadmin", "Ateng@Msg2026");

            String hookUrl = "http://127.0.0.1:" + mockRobotServer.getAddress().getPort() + "/wecom/hook?key=secret-key-abc";

            // 2. 创建群机器人渠道，验证严格加密落库与 VO 零明文
            MvcResult createChRes = mockMvc.perform(post("/admin/ext/message/channels")
                            .header(ADMIN_TOKEN_HEADER, tenantToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "channelName", "研发企微通知群",
                                    "channelCode", "wecom_rd",
                                    "channelType", "WECOM",
                                    "isDefault", 1,
                                    "platformShared", 0,
                                    "publicConfig", Map.of("permitsPerMinute", 20),
                                    "secretConfig", Map.of("webhookUrl", hookUrl)
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.secretStatus.webhookUrlConfigured").value(true))
                    .andReturn();

            String createChJson = createChRes.getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertThat(createChJson).doesNotContain("secret-key-abc");
            long channelId = mapper.readTree(createChJson).path("data").path("id").asLong();

            String storedCipher = jdbc.queryForObject(
                    "SELECT secret_config_json FROM ext_message_channel WHERE id = ?",
                    String.class,
                    channelId
            );
            assertThat(storedCipher).startsWith("v1:").doesNotContain("secret-key-abc");

            // 3. 留空凭据更新保留原密文，且支持连通性试发写入 is_test=1 台账
            mockMvc.perform(put("/admin/ext/message/channels/" + channelId)
                            .header(ADMIN_TOKEN_HEADER, tenantToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "channelName", "研发企微通知群-改",
                                    "isDefault", 1,
                                    "publicConfig", Map.of("permitsPerMinute", 18),
                                    "secretConfig", Map.of("webhookUrl", "")
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.channelName").value("研发企微通知群-改"))
                    .andExpect(jsonPath("$.data.secretStatus.webhookUrlConfigured").value(true));

            MvcResult testRes = mockMvc.perform(post("/admin/ext/message/channels/test")
                            .header(ADMIN_TOKEN_HEADER, tenantToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "channelId", channelId,
                                    "testContent", "双库集成试发验证"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.success").value(true))
                    .andReturn();
            long testLogId = mapper.readTree(testRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("data").path("logId").asLong();
            assertThat(receivedWebhookBody.get()).contains("双库集成试发验证");

            Map<String, Object> logRow = jdbc.queryForMap(
                    "SELECT is_test, retryable, receiver_encrypted, status FROM ext_message_log WHERE id = ?",
                    testLogId
            );
            assertThat(((Number) logRow.get("IS_TEST")).intValue()).isEqualTo(1);
            assertThat(((Number) logRow.get("RETRYABLE")).intValue()).isZero();
            assertThat(logRow.get("RECEIVER_ENCRYPTED")).isNull();
            assertThat(logRow.get("STATUS")).isEqualTo("SUCCESS");

            // 4. 新建绑定该渠道的消息模板、验证删除渠道阻断 118005、以及权威防注入预览
            MvcResult createTplRes = mockMvc.perform(post("/admin/ext/message/templates")
                            .header(ADMIN_TOKEN_HEADER, tenantToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "templateName", "工单异常通知",
                                    "templateCode", "order_alert",
                                    "channelType", "WECOM",
                                    "channelId", channelId,
                                    "contentType", "MARKDOWN",
                                    "titleTemplate", "工单告警",
                                    "contentTemplate", "订单 ${orderNo} 异常: ${reason}",
                                    "variableSchema", List.of(
                                            Map.of("key", "orderNo", "label", "订单号", "required", true, "exampleValue", "SO001"),
                                            Map.of("key", "reason", "label", "原因", "required", false, "defaultValue", "超时")
                                    )
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            long templateId = mapper.readTree(createTplRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("data").path("id").asLong();

            mockMvc.perform(delete("/admin/ext/message/channels/" + channelId)
                            .header(ADMIN_TOKEN_HEADER, tenantToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(118005));

            mockMvc.perform(post("/admin/ext/message/templates/preview")
                            .header(ADMIN_TOKEN_HEADER, tenantToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "channelType", "WECOM",
                                    "contentType", "MARKDOWN",
                                    "titleTemplate", "工单告警",
                                    "contentTemplate", "订单 ${orderNo} 异常: ${reason}",
                                    "variableSchema", List.of(
                                            Map.of("key", "orderNo", "label", "订单号", "required", true, "exampleValue", "SO001"),
                                            Map.of("key", "reason", "label", "原因", "required", false, "defaultValue", "超时")
                                    ),
                                    "variables", Map.of("reason", "@all 危险链接 [点我](javascript:alert(1))")
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.renderedContent").value(org.hamcrest.Matchers.containsString("SO001")))
                    .andExpect(jsonPath("$.data.renderedContent").value(org.hamcrest.Matchers.containsString("@\u200Ball")));

            // 5. 删模板后再删渠道成功
            mockMvc.perform(delete("/admin/ext/message/templates/" + templateId)
                            .header(ADMIN_TOKEN_HEADER, tenantToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            mockMvc.perform(delete("/admin/ext/message/channels/" + channelId)
                            .header(ADMIN_TOKEN_HEADER, tenantToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
        } finally {
            mockRobotServer.stop(0);
        }
    }

    private static ConfigurableApplicationContext startContext(
            String dbUrl,
            boolean enabled,
            boolean allowPrivateWebhook,
            boolean multiTenant
    ) {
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
                        "--ateng.solid.tenant.enabled=" + multiTenant,
                        "--ateng.boot.mybatis-plus.tenant.enabled=" + multiTenant,
                        "--ateng.solid.ext.message.enabled=" + enabled,
                        "--ateng.solid.ext.message.allow-private-webhook-in-non-prod=" + allowPrivateWebhook
                );
    }

    private static MockMvc buildMockMvc(ConfigurableApplicationContext ctx) {
        WebApplicationContext wac = (WebApplicationContext) ctx;
        DefaultMockMvcBuilder builder = MockMvcBuilders.webAppContextSetup(wac);
        new SpringBootMockMvcBuilderCustomizer(wac).customize(builder);
        return builder.build();
    }
}
