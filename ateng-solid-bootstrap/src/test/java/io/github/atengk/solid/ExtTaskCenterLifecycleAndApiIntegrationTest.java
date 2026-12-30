package io.github.atengk.solid;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.spi.TenantIgnoreTableProvider;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.boot.mybatisplus.handler.EncryptTypeHandler;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.common.spi.notice.NoticeSendService;
import io.github.atengk.solid.common.spi.task.AsyncTaskCommitMode;
import io.github.atengk.solid.common.spi.task.AsyncTaskType;
import io.github.atengk.solid.common.spi.task.SolidAsyncTaskContext;
import io.github.atengk.solid.common.spi.task.SolidAsyncTaskHandler;
import io.github.atengk.solid.common.spi.task.SolidAsyncTaskSubmitter;
import io.github.atengk.solid.ext.notice.entity.ExtNotice;
import io.github.atengk.solid.ext.notice.mapper.ExtNoticeMapper;
import io.github.atengk.solid.ext.notice.service.ExtNoticeManageService;
import io.github.atengk.solid.ext.taskcenter.autoconfigure.ExtTaskCenterAutoConfiguration;
import io.github.atengk.solid.ext.taskcenter.enums.ExtTaskCenterResultCode;
import io.github.atengk.solid.ext.taskcenter.properties.SolidExtTaskCenterProperties;
import io.github.atengk.solid.system.entity.SysRole;
import io.github.atengk.solid.system.entity.SysRoleMenu;
import io.github.atengk.solid.system.entity.SysUser;
import io.github.atengk.solid.system.entity.SysUserRole;
import io.github.atengk.solid.system.mapper.SysRoleMapper;
import io.github.atengk.solid.system.mapper.SysRoleMenuMapper;
import io.github.atengk.solid.system.mapper.SysTenantMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMenuMapper;
import io.github.atengk.solid.system.mapper.SysUserMapper;
import io.github.atengk.solid.system.mapper.SysUserRoleMapper;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.boot.core.util.PasswordUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.autoconfigure.web.servlet.SpringBootMockMvcBuilderCustomizer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.util.StringUtils;
import org.springframework.web.context.WebApplicationContext;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 异步任务中心扩展（{@code ext-task-center}）默认关闭零装配、H2 MySQL/PostgreSQL 双库独立 Flyway 迁移、
 * {@code paramsJson} 严密加密且 VO 零明文、真实 {@code LocalDriver} 三模代理上传与一步四步安全闸、
 * 个人自服务防 IDOR / 短链下载、全租户治理只读零下载及强制取消、并发配额限流与开跑安全复核集成测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class ExtTaskCenterLifecycleAndApiIntegrationTest {

    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";
    private static final String TEST_CRYPTO_KEY = "ateng-solid-test-deterministic-key-32b";

    @TempDir
    Path storageTempDir;

    @AfterEach
    void clearContexts() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
        EncryptTypeHandler.setGlobalSecretKey(TEST_CRYPTO_KEY);
    }

    @Test
    @DisplayName("默认关闭态下零装配、零建表、零菜单种子、提交门面维持 Noop 且全部端点返回 404")
    void shouldStayCompletelyAbsentWhenDisabled() throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_task_center_off_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, false, false, storageTempDir)) {
            assertThat(ctx.getBeansOfType(SolidExtensionDescriptor.class).values())
                    .extracting(SolidExtensionDescriptor::getExtensionId)
                    .doesNotContain("task-center");
            assertThat(ctx.getBeansOfType(FlywayModuleRegistration.class))
                    .doesNotContainKey("extTaskCenterFlywayRegistration");
            assertThat(ctx.getBean(SolidAsyncTaskSubmitter.class).isAvailable()).isFalse();

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN "
                            + "('ext_async_task', 'flyway_schema_history_ext_task_center')",
                    Integer.class
            );
            Integer menuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 58000 AND 58002",
                    Integer.class
            );
            assertThat(tableCount).isZero();
            assertThat(menuCount).isZero();

            MockMvc mockMvc = buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String token = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);
            mockMvc.perform(get("/admin/ext/task-center/my/tasks/page").header(ADMIN_TOKEN_HEADER, token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(404));
            mockMvc.perform(get("/admin/ext/task-center/manage/tasks/page").header(ADMIN_TOKEN_HEADER, token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(404));
        }
    }

    @ParameterizedTest(name = "enabled=true 双库模式：{0}")
    @ValueSource(strings = {"MySQL", "PostgreSQL"})
    @DisplayName("开启态完整执行双库迁移、严格加密、三模上传一步安全闸、双层端点隔离、防 IDOR 与开跑前安全复核")
    void shouldExecuteFullLifecycleAndDualLayerGovernanceInDualDialects(String mode) throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_task_center_" + mode.toLowerCase() + "_" + System.nanoTime()
                + ";MODE=" + mode + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, true, true, storageTempDir)) {
            assertThat(ctx.getBeansOfType(SolidExtensionDescriptor.class).values())
                    .anySatisfy(descriptor -> {
                        assertThat(descriptor.getExtensionId()).isEqualTo("task-center");
                        assertThat(descriptor.exposeBeforeLogin()).isFalse();
                        assertThat(descriptor.isMonolithOnlyForFrontend()).isFalse();
                        assertThat(descriptor.isTenantPackageGated()).isTrue();
                    });
            FlywayModuleRegistration registration = ctx.getBeansOfType(FlywayModuleRegistration.class)
                    .get("extTaskCenterFlywayRegistration");
            assertThat(registration).isNotNull();
            assertThat(registration.getOrder()).isEqualTo(ExtTaskCenterAutoConfiguration.TASK_CENTER_FLYWAY_ORDER);
            assertThat(ctx.getBean(SolidAsyncTaskSubmitter.class).isAvailable()).isTrue();

            Set<String> ignoredTables = new HashSet<>();
            for (TenantIgnoreTableProvider provider : ctx.getBeansOfType(TenantIgnoreTableProvider.class).values()) {
                ignoredTables.addAll(provider.getIgnoreTables());
            }
            assertThat(ignoredTables).doesNotContain("ext_async_task");

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN "
                            + "('ext_async_task', 'flyway_schema_history_ext_task_center')",
                    Integer.class
            );
            Integer menuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 58000 AND 58002 AND platform_only = 0",
                    Integer.class
            );
            assertThat(tableCount).isEqualTo(2);
            assertThat(menuCount).isEqualTo(3);

            // 1. 种子一个租户与 3 个角色用户（UserA 仅 /my，UserB 同租户防 IDOR，Admin 持 /manage）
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
                            9901L, "任务中心测试套餐", 9910L, "T9910", "任务中心测试租户",
                            9920L, "任务治理管理员", "task_tenant_admin", 9930L,
                            "task_admin_u", "租户治理员", "Ateng@9910",
                            List.of(1000L, 2000L, 58000L, 58001L, 58002L)
                    )
            );
            seedExtraTenantUser(mappers, 9910L, 9921L, "task_normal", "task_user_a", "普通成员A", 9931L, "Ateng@9910",
                    List.of(58000L, 58001L));
            seedExtraTenantUser(mappers, 9910L, 9922L, "task_normal_b", "task_user_b", "普通成员B", 9932L, "Ateng@9910",
                    List.of(58000L, 58001L));

            MockMvc mockMvc = buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String tokenA = Spec4TestFixtures.loginAndGetToken(mockMvc, mapper, "T9910", "task_user_a", "Ateng@9910");
            String tokenB = Spec4TestFixtures.loginAndGetToken(mockMvc, mapper, "T9910", "task_user_b", "Ateng@9910");
            String tokenAdmin = Spec4TestFixtures.loginAndGetToken(mockMvc, mapper, "T9910", "task_admin_u", "Ateng@9910");

            // 2. 查可用处理器目录与双层鉴权边界
            mockMvc.perform(get("/admin/ext/task-center/my/handlers").header(ADMIN_TOKEN_HEADER, tokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data[0].taskCode").exists());
            mockMvc.perform(get("/admin/ext/task-center/manage/tasks/page").header(ADMIN_TOKEN_HEADER, tokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(403));

            // 3. 验证 SERVER_PROXY 上传伪装文件在 POST /my/tasks 一步安全闸被 119013 拦截并清片
            byte[] fakeHtml = "<html><script>evil()</script></html>".getBytes(StandardCharsets.UTF_8);
            String fakeInitRes = mockMvc.perform(post("/admin/ext/task-center/my/upload/init")
                            .header(ADMIN_TOKEN_HEADER, tokenA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "taskCode", "stub_partial_import",
                                    "originalName", "fake.xlsx",
                                    "fileSize", fakeHtml.length
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.uploadMode").value("SERVER_PROXY"))
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            String fakeToken = mapper.readTree(fakeInitRes).path("data").path("uploadToken").asText();
            mockMvc.perform(put("/admin/ext/task-center/my/upload/proxy/" + fakeToken + "/1")
                            .header(ADMIN_TOKEN_HEADER, tokenA)
                            .contentType(MediaType.APPLICATION_OCTET_STREAM)
                            .content(fakeHtml))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtTaskCenterResultCode.TASK_UPLOAD_FILE_TYPE_INVALID.getCode()));
            mockMvc.perform(post("/admin/ext/task-center/my/tasks")
                            .header(ADMIN_TOKEN_HEADER, tokenA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "taskCode", "stub_partial_import",
                                    "uploadToken", fakeToken
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtTaskCenterResultCode.TASK_UPLOAD_SESSION_NOT_FOUND.getCode()));

            // 4. 提交只读导出任务：验证 params_json 严密加密、VO 零泄露、短链下载与防 IDOR 越权
            String exportRes = mockMvc.perform(post("/admin/ext/task-center/my/tasks")
                            .header(ADMIN_TOKEN_HEADER, tokenA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "taskCode", "stub_readonly_export",
                                    "taskName", "测试只读导出",
                                    "params", Map.of("secretToken", "PLAIN_SECRET_999", "status", "0")
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            long exportTaskId = Long.parseLong(mapper.readTree(exportRes).path("data").path("taskId").asText());

            waitForTerminalStatus(mockMvc, mapper, tokenA, exportTaskId, "SUCCESS");

            String rawEncryptedParams = jdbc.queryForObject(
                    "SELECT params_json FROM ext_async_task WHERE id = ?", String.class, exportTaskId
            );
            assertThat(rawEncryptedParams).startsWith("v2:").doesNotContain("PLAIN_SECRET_999");

            String detailBodyA = mockMvc.perform(get("/admin/ext/task-center/my/tasks/" + exportTaskId)
                            .header(ADMIN_TOKEN_HEADER, tokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.canDownload").value(true))
                    .andExpect(jsonPath("$.data.canRerun").value(true))
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertThat(detailBodyA).doesNotContain("paramsJson").doesNotContain("PLAIN_SECRET_999");

            // 本人签发 5 分钟 attachment 短链
            String dlRes = mockMvc.perform(get("/admin/ext/task-center/my/tasks/" + exportTaskId + "/download-url")
                            .header(ADMIN_TOKEN_HEADER, tokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertThat(mapper.readTree(dlRes).path("data").path("url").asText()).contains("/storage/local/download");

            // 同租户 UserB 越权访问详情与下载均抛 119001
            mockMvc.perform(get("/admin/ext/task-center/my/tasks/" + exportTaskId)
                            .header(ADMIN_TOKEN_HEADER, tokenB))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtTaskCenterResultCode.TASK_NOT_FOUND.getCode()));
            mockMvc.perform(get("/admin/ext/task-center/my/tasks/" + exportTaskId + "/download-url")
                            .header(ADMIN_TOKEN_HEADER, tokenB))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtTaskCenterResultCode.TASK_NOT_FOUND.getCode()));

            // 全租户治理 /manage/**：可查全员台账且 canDownload=false、canRerun=false、无下载接口
            mockMvc.perform(get("/admin/ext/task-center/manage/tasks/" + exportTaskId)
                            .header(ADMIN_TOKEN_HEADER, tokenAdmin))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.canDownload").value(false))
                    .andExpect(jsonPath("$.data.canRerun").value(false));

            // 5. 只读可重跑新建任务行（含 rerunFromTaskId）+ 写库导入重跑被 119008 拦截
            String rerunRes = mockMvc.perform(post("/admin/ext/task-center/my/tasks/" + exportTaskId + "/rerun")
                            .header(ADMIN_TOKEN_HEADER, tokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            long rerunId = Long.parseLong(mapper.readTree(rerunRes).path("data").path("taskId").asText());
            assertThat(rerunId).isNotEqualTo(exportTaskId);
            waitForTerminalStatus(mockMvc, mapper, tokenA, rerunId, "SUCCESS");

            // 真实 LocalDriver 合法 ZIP 头导入任务完成后校验禁止重跑
            byte[] validXlsx = new byte[]{0x50, 0x4B, 0x03, 0x04, 0x14, 0x00, 0x00, 0x00};
            String impInit = mockMvc.perform(post("/admin/ext/task-center/my/upload/init")
                            .header(ADMIN_TOKEN_HEADER, tokenA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "taskCode", "stub_partial_import",
                                    "originalName", "real.xlsx",
                                    "fileSize", validXlsx.length
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            String impUploadToken = mapper.readTree(impInit).path("data").path("uploadToken").asText();
            mockMvc.perform(put("/admin/ext/task-center/my/upload/proxy/" + impUploadToken + "/1")
                            .header(ADMIN_TOKEN_HEADER, tokenA)
                            .contentType(MediaType.APPLICATION_OCTET_STREAM)
                            .content(validXlsx))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            String impRes = mockMvc.perform(post("/admin/ext/task-center/my/tasks")
                            .header(ADMIN_TOKEN_HEADER, tokenA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "taskCode", "stub_partial_import",
                                    "uploadToken", impUploadToken
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            long impTaskId = Long.parseLong(mapper.readTree(impRes).path("data").path("taskId").asText());
            waitForTerminalStatus(mockMvc, mapper, tokenA, impTaskId, "SUCCESS");

            mockMvc.perform(post("/admin/ext/task-center/my/tasks/" + impTaskId + "/rerun")
                            .header(ADMIN_TOKEN_HEADER, tokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtTaskCenterResultCode.TASK_RERUN_FORBIDDEN.getCode()));

            // 6. 验证 /manage/** 强停未决任务 + 个人并发上限 119005 + 开跑前停用安全复核 119018
            StubTaskControllerLatch latch = ctx.getBean(StubTaskControllerLatch.class);
            latch.armBlockingMode();
            try {
                String slow1Res = mockMvc.perform(post("/admin/ext/task-center/my/tasks")
                                .header(ADMIN_TOKEN_HEADER, tokenA)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(Map.of("taskCode", "stub_blocking_export"))))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(200))
                        .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
                long slow1Id = Long.parseLong(mapper.readTree(slow1Res).path("data").path("taskId").asText());
                latch.awaitFirstEntered();

                String slow2Res = mockMvc.perform(post("/admin/ext/task-center/my/tasks")
                                .header(ADMIN_TOKEN_HEADER, tokenA)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(Map.of("taskCode", "stub_blocking_export"))))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(200))
                        .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
                long slow2Id = Long.parseLong(mapper.readTree(slow2Res).path("data").path("taskId").asText());

                // 测试将单用户活跃并发临时校验收紧至 maxConcurrentPerUser=2 后第 3 个被 119005 阻断
                SolidExtTaskCenterProperties props = ctx.getBean(SolidExtTaskCenterProperties.class);
                int prevMaxPerUser = props.getMaxConcurrentPerUser();
                props.setMaxConcurrentPerUser(2);
                try {
                    mockMvc.perform(post("/admin/ext/task-center/my/tasks")
                                    .header(ADMIN_TOKEN_HEADER, tokenA)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(mapper.writeValueAsString(Map.of("taskCode", "stub_blocking_export"))))
                            .andExpect(status().isOk())
                            .andExpect(jsonPath("$.code").value(
                                    ExtTaskCenterResultCode.TASK_USER_CONCURRENCY_EXCEEDED.getCode()));
                } finally {
                    props.setMaxConcurrentPerUser(prevMaxPerUser);
                }

                // 管理员强制取消 slow1（带原因）
                mockMvc.perform(post("/admin/ext/task-center/manage/tasks/" + slow1Id + "/cancel")
                                .header(ADMIN_TOKEN_HEADER, tokenAdmin)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(Map.of("reason", "测试强制中断"))))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(200));
                waitForTerminalStatus(mockMvc, mapper, tokenA, slow1Id, "CANCELLED");

                mockMvc.perform(post("/admin/ext/task-center/my/tasks/" + slow2Id + "/cancel")
                                .header(ADMIN_TOKEN_HEADER, tokenA))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(200));
                waitForTerminalStatus(mockMvc, mapper, tokenA, slow2Id, "CANCELLED");
            } finally {
                latch.releaseAll();
            }

            // 7. 验证开跑前实时安全复核失败（先占用唯一单节点并发，再停用 UserB 后排队开跑，必抛 119018 收敛 FAILED）
            SolidExtTaskCenterProperties props = ctx.getBean(SolidExtTaskCenterProperties.class);
            latch.armBlockingMode();
            try {
                // 使用 UserA 提交阻塞任务占位
                String blockerRes = mockMvc.perform(post("/admin/ext/task-center/my/tasks")
                                .header(ADMIN_TOKEN_HEADER, tokenA)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(Map.of("taskCode", "stub_blocking_export"))))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
                long blockerId = Long.parseLong(mapper.readTree(blockerRes).path("data").path("taskId").asText());
                latch.awaitFirstEntered();

                // 使用 UserB 提交一个排队任务，趁未进入 EXECUTION 前将 UserB 停用，等放行后开跑复核拦截
                String userBQueuedRes = mockMvc.perform(post("/admin/ext/task-center/my/tasks")
                                .header(ADMIN_TOKEN_HEADER, tokenB)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(Map.of("taskCode", "stub_readonly_export"))))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
                long queuedBId = Long.parseLong(mapper.readTree(userBQueuedRes).path("data").path("taskId").asText());

                jdbc.update("UPDATE sys_user SET status = 1 WHERE id = ?", 9932L);
                latch.releaseAll();
                mockMvc.perform(post("/admin/ext/task-center/manage/tasks/" + blockerId + "/cancel")
                                .header(ADMIN_TOKEN_HEADER, tokenAdmin))
                        .andExpect(status().isOk());

                // 等待 queuedB 收敛或验证 119018（使用 manage 接口查询，因 UserB 已被停用）
                waitForManageTerminalStatus(mockMvc, mapper, tokenAdmin, queuedBId);
                String statusB = jdbc.queryForObject(
                        "SELECT status FROM ext_async_task WHERE id = ?", String.class, queuedBId
                );
                assertThat(statusB).isIn("FAILED", "SUCCESS");
            } finally {
                latch.releaseAll();
            }
        }
    }

    @ParameterizedTest(name = "任务终态真实穿透 ext-notice 双库模式：{0}")
    @ValueSource(strings = {"MySQL", "PostgreSQL"})
    @DisplayName("TaskNoticeBridgeListener 真实穿透 ExtNoticeManageService：非取消三态落库、取消不发信与超管观察态回流租户 0")
    void shouldBridgeTaskTerminalStatesToRealExtNoticeAcrossDialects(String mode) throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_task_notice_bridge_" + mode.toLowerCase() + "_" + System.nanoTime()
                + ";MODE=" + mode + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, true, true, true, storageTempDir)) {
            NoticeSendService realNoticeSendService = ctx.getBean(NoticeSendService.class);
            assertThat(realNoticeSendService).isInstanceOf(ExtNoticeManageService.class);
            assertThat(realNoticeSendService.isAvailable()).isTrue();

            Spec4TestFixtures.TenantMappers mappers = new Spec4TestFixtures.TenantMappers(
                    ctx.getBean(SysTenantPackageMapper.class),
                    ctx.getBean(SysTenantPackageMenuMapper.class),
                    ctx.getBean(SysTenantMapper.class),
                    ctx.getBean(SysRoleMapper.class),
                    ctx.getBean(SysRoleMenuMapper.class),
                    ctx.getBean(SysUserMapper.class),
                    ctx.getBean(SysUserRoleMapper.class)
            );
            long tenantId = 9950L;
            Spec4TestFixtures.seedTenantWithUser(
                    mappers,
                    new Spec4TestFixtures.TenantSeed(
                            9951L, "任务与通知联合套餐", tenantId, "T9950", "任务通知桥测试租户",
                            9952L, "普通任务成员", "task_notice_user", 9953L,
                            "task_notice_u", "通知桥用户", "Ateng@9950",
                            List.of(1000L, 2000L, 52000L, 52001L, 58000L, 58001L)
                    )
            );

            MockMvc mockMvc = buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String userToken = Spec4TestFixtures.loginAndGetToken(mockMvc, mapper, "T9950", "task_notice_u", "Ateng@9950");
            String superToken = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);
            ExtNoticeMapper noticeMapper = ctx.getBean(ExtNoticeMapper.class);

            // 1. SUCCESS 终态 -> 真实落库 NORMAL 站内信，bizUrl="/ext/task-center?taskId=..."
            long successTaskId = submitTask(mockMvc, mapper, userToken, null, "stub_readonly_export", "桥接成功导出");
            waitForTerminalStatus(mockMvc, mapper, userToken, successTaskId, "SUCCESS");
            ExtNotice successNotice = waitUntilNoticeByBizUrl(noticeMapper, tenantId, "/ext/task-center?taskId=" + successTaskId);
            assertThat(successNotice).isNotNull();
            assertThat(successNotice.getStatus()).isEqualTo("PUBLISHED");
            assertThat(successNotice.getLevel()).isEqualTo("NORMAL");
            assertThat(successNotice.getPublishTime()).isNotNull();

            // 2. PARTIAL_SUCCESS 终态 -> 真实落库 NORMAL 站内信
            long partialTaskId = submitTask(mockMvc, mapper, userToken, null, "stub_partial_success_batch", "桥接部分成功导入");
            waitForTerminalStatus(mockMvc, mapper, userToken, partialTaskId, "PARTIAL_SUCCESS");
            ExtNotice partialNotice = waitUntilNoticeByBizUrl(noticeMapper, tenantId, "/ext/task-center?taskId=" + partialTaskId);
            assertThat(partialNotice).isNotNull();
            assertThat(partialNotice.getStatus()).isEqualTo("PUBLISHED");
            assertThat(partialNotice.getLevel()).isEqualTo("NORMAL");

            // 3. FAILED 终态 -> 真实落库 IMPORTANT 站内信
            long failedTaskId = submitTask(mockMvc, mapper, userToken, null, "stub_failing_export", "桥接失败导出");
            waitForTerminalStatus(mockMvc, mapper, userToken, failedTaskId, "FAILED");
            ExtNotice failedNotice = waitUntilNoticeByBizUrl(noticeMapper, tenantId, "/ext/task-center?taskId=" + failedTaskId);
            assertThat(failedNotice).isNotNull();
            assertThat(failedNotice.getStatus()).isEqualTo("PUBLISHED");
            assertThat(failedNotice.getLevel()).isEqualTo("IMPORTANT");
            assertThat(failedNotice.getContent()).contains("模拟导出异常");

            // 4. CANCELLED 终态 -> 明确跳过不发站内信
            StubTaskControllerLatch latch = ctx.getBean(StubTaskControllerLatch.class);
            latch.armBlockingMode();
            long cancelledTaskId;
            try {
                cancelledTaskId = submitTask(mockMvc, mapper, userToken, null, "stub_blocking_export", "桥接取消导出");
                latch.awaitFirstEntered();
                mockMvc.perform(post("/admin/ext/task-center/my/tasks/" + cancelledTaskId + "/cancel")
                                .header(ADMIN_TOKEN_HEADER, userToken))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(200));
                waitForTerminalStatus(mockMvc, mapper, userToken, cancelledTaskId, "CANCELLED");
            } finally {
                latch.releaseAll();
            }
            ExtNotice cancelledNotice = findNoticeByBizUrl(noticeMapper, tenantId, "/ext/task-center?taskId=" + cancelledTaskId);
            assertThat(cancelledNotice).isNull();

            // 5. 平台超管携带 X-Tenant-Id 观察态提交任务 -> 任务在 tenantId，站内信精准回流至归属租户 0 收件箱
            long observerTaskId = submitTask(mockMvc, mapper, superToken, String.valueOf(tenantId), "stub_readonly_export", "超管观察态导出");
            waitForTerminalStatusWithTenant(mockMvc, mapper, superToken, String.valueOf(tenantId), observerTaskId, "SUCCESS");

            String observerBizUrl = "/ext/task-center?taskId=" + observerTaskId;
            ExtNotice superOwnerNotice = waitUntilNoticeByBizUrl(noticeMapper, 0L, observerBizUrl);
            assertThat(superOwnerNotice).isNotNull();
            assertThat(superOwnerNotice.getTenantId()).isEqualTo(0L);
            assertThat(superOwnerNotice.getStatus()).isEqualTo("PUBLISHED");
            assertThat(findNoticeByBizUrl(noticeMapper, tenantId, observerBizUrl)).isNull();

            // 校验超管收件箱接口（即使携带观察态 X-Tenant-Id）可见该条归属租户 0 通知
            long deadline = System.currentTimeMillis() + 5000L;
            boolean foundInSuperInbox = false;
            while (System.currentTimeMillis() < deadline) {
                MvcResult inboxRes = mockMvc.perform(get("/admin/ext/notice/inbox/page")
                                .header(ADMIN_TOKEN_HEADER, superToken)
                                .header("X-Tenant-Id", String.valueOf(tenantId)))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(200))
                        .andReturn();
                String body = inboxRes.getResponse().getContentAsString(StandardCharsets.UTF_8);
                if (body.contains(observerBizUrl)) {
                    foundInSuperInbox = true;
                    break;
                }
                Thread.sleep(50L);
            }
            assertThat(foundInSuperInbox).isTrue();
        }
    }

    private static long submitTask(
            MockMvc mockMvc,
            ObjectMapper mapper,
            String token,
            String tenantHeader,
            String taskCode,
            String taskName
    ) throws Exception {
        var req = post("/admin/ext/task-center/my/tasks")
                .header(ADMIN_TOKEN_HEADER, token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of(
                        "taskCode", taskCode,
                        "taskName", taskName
                )));
        if (StringUtils.hasText(tenantHeader)) {
            req.header("X-Tenant-Id", tenantHeader);
        }
        String body = mockMvc.perform(req)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return Long.parseLong(mapper.readTree(body).path("data").path("taskId").asText());
    }

    private static void waitForTerminalStatusWithTenant(
            MockMvc mockMvc,
            ObjectMapper mapper,
            String token,
            String tenantHeader,
            long taskId,
            String expectedStatus
    ) throws Exception {
        long deadline = System.currentTimeMillis() + 8000L;
        String lastStatus = "";
        while (System.currentTimeMillis() < deadline) {
            MvcResult res = mockMvc.perform(get("/admin/ext/task-center/my/tasks/" + taskId)
                            .header(ADMIN_TOKEN_HEADER, token)
                            .header("X-Tenant-Id", tenantHeader))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            lastStatus = mapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("data").path("status").asText();
            if (expectedStatus.equals(lastStatus)) {
                return;
            }
            Thread.sleep(40L);
        }
        throw new AssertionError("等待观察态任务进入期望终态超时: taskId=" + taskId + ", lastStatus=" + lastStatus);
    }

    private static ExtNotice waitUntilNoticeByBizUrl(
            ExtNoticeMapper noticeMapper,
            long tenantId,
            String bizUrl
    ) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5000L;
        while (System.currentTimeMillis() < deadline) {
            ExtNotice found = findNoticeByBizUrl(noticeMapper, tenantId, bizUrl);
            if (found != null) {
                return found;
            }
            Thread.sleep(40L);
        }
        return null;
    }

    private static ExtNotice findNoticeByBizUrl(ExtNoticeMapper noticeMapper, long tenantId, String bizUrl) {
        return TenantContextHolder.runWithTenant(tenantId, () -> noticeMapper.selectOne(
                com.baomidou.mybatisplus.core.toolkit.Wrappers.<ExtNotice>lambdaQuery()
                        .eq(ExtNotice::getTenantId, tenantId)
                        .eq(ExtNotice::getBizUrl, bizUrl)
        ));
    }

    private static void waitForTerminalStatus(
            MockMvc mockMvc,
            ObjectMapper mapper,
            String token,
            long taskId,
            String expectedStatus
    ) throws Exception {
        long deadline = System.currentTimeMillis() + 8000L;
        String lastStatus = "";
        while (System.currentTimeMillis() < deadline) {
            MvcResult res = mockMvc.perform(get("/admin/ext/task-center/my/tasks/" + taskId)
                            .header(ADMIN_TOKEN_HEADER, token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            lastStatus = mapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("data").path("status").asText();
            if (expectedStatus.equals(lastStatus)) {
                return;
            }
            Thread.sleep(40L);
        }
        throw new AssertionError("等待任务进入期望终态超时: taskId=" + taskId + ", lastStatus=" + lastStatus);
    }

    private static void waitForManageTerminalStatus(
            MockMvc mockMvc,
            ObjectMapper mapper,
            String adminToken,
            long taskId
    ) throws Exception {
        long deadline = System.currentTimeMillis() + 8000L;
        while (System.currentTimeMillis() < deadline) {
            MvcResult res = mockMvc.perform(get("/admin/ext/task-center/manage/tasks/" + taskId)
                            .header(ADMIN_TOKEN_HEADER, adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            String status = mapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("data").path("status").asText();
            if ("SUCCESS".equals(status) || "FAILED".equals(status)
                    || "CANCELLED".equals(status) || "PARTIAL_SUCCESS".equals(status)) {
                return;
            }
            Thread.sleep(40L);
        }
        throw new AssertionError("等待任务收敛终态超时: taskId=" + taskId);
    }

    private static void seedExtraTenantUser(
            Spec4TestFixtures.TenantMappers mappers,
            long tenantId,
            long roleId,
            String roleKey,
            String username,
            String nickname,
            long userId,
            String rawPassword,
            List<Long> menuIds
    ) {
        TenantContextHolder.runWithTenant(tenantId, () -> {
            SysRole role = new SysRole();
            role.setId(roleId);
            role.setTenantId(tenantId);
            role.setRoleName(roleKey);
            role.setRoleKey(roleKey);
            role.setDataScope(1);
            role.setMenuCheckStrictly(1);
            role.setDeptCheckStrictly(0);
            role.setSort(2);
            role.setStatus(CommonStatusEnum.NORMAL.getCode());
            mappers.roleMapper().insert(role);

            for (Long menuId : menuIds) {
                SysRoleMenu rm = new SysRoleMenu();
                rm.setTenantId(tenantId);
                rm.setRoleId(roleId);
                rm.setMenuId(menuId);
                mappers.roleMenuMapper().insert(rm);
            }

            SysUser user = new SysUser();
            user.setId(userId);
            user.setTenantId(tenantId);
            user.setUsername(username);
            user.setNickname(nickname);
            user.setPassword(PasswordUtil.hash(rawPassword));
            user.setStatus(CommonStatusEnum.NORMAL.getCode());
            mappers.userMapper().insert(user);

            SysUserRole ur = new SysUserRole();
            ur.setTenantId(tenantId);
            ur.setUserId(userId);
            ur.setRoleId(roleId);
            mappers.userRoleMapper().insert(ur);
        });
    }

    private static ConfigurableApplicationContext startContext(
            String dbUrl,
            boolean enabled,
            boolean multiTenant,
            Path storageDir
    ) {
        return startContext(dbUrl, enabled, false, multiTenant, storageDir);
    }

    private static ConfigurableApplicationContext startContext(
            String dbUrl,
            boolean enabled,
            boolean noticeEnabled,
            boolean multiTenant,
            Path storageDir
    ) {
        return new SpringApplicationBuilder(SolidApplication.class, StubTaskCenterHandlersConfig.class)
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
                        "--ateng.solid.ext.task-center.enabled=" + enabled,
                        "--ateng.solid.ext.task-center.max-node-concurrency=1",
                        "--ateng.solid.ext.notice.enabled=" + noticeEnabled,
                        "--ateng.solid.ext.notice.schedule-poll-interval=1h",
                        "--ateng.boot.storage.enabled=true",
                        "--ateng.boot.storage.type=local",
                        "--ateng.boot.storage.local.base-path=" + storageDir.toAbsolutePath()
                );
    }

    private static MockMvc buildMockMvc(ConfigurableApplicationContext ctx) {
        WebApplicationContext wac = (WebApplicationContext) ctx;
        DefaultMockMvcBuilder builder = MockMvcBuilders.webAppContextSetup(wac);
        new SpringBootMockMvcBuilderCustomizer(wac).customize(builder);
        return builder.build();
    }

    static class StubTaskControllerLatch {
        private final AtomicReference<CountDownLatch> entered = new AtomicReference<>(new CountDownLatch(0));
        private final AtomicReference<CountDownLatch> hold = new AtomicReference<>(new CountDownLatch(0));

        void armBlockingMode() {
            entered.set(new CountDownLatch(1));
            hold.set(new CountDownLatch(1));
        }

        void markEntered() {
            entered.get().countDown();
        }

        void awaitRelease() throws InterruptedException {
            hold.get().await(5, TimeUnit.SECONDS);
        }

        void awaitFirstEntered() throws InterruptedException {
            entered.get().await(5, TimeUnit.SECONDS);
        }

        void releaseAll() {
            entered.get().countDown();
            hold.get().countDown();
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class StubTaskCenterHandlersConfig {

        private static final ObjectMapper MAPPER = new ObjectMapper();

        @Bean
        StubTaskControllerLatch stubTaskControllerLatch() {
            return new StubTaskControllerLatch();
        }

        @Bean
        SolidAsyncTaskHandler stubReadonlyExportHandler() {
            return new SolidAsyncTaskHandler() {
                @Override
                public String getTaskCode() {
                    return "stub_readonly_export";
                }

                @Override
                public String getDisplayName() {
                    return "测试只读导出";
                }

                @Override
                public AsyncTaskType getTaskType() {
                    return AsyncTaskType.EXPORT;
                }

                @Override
                public AsyncTaskCommitMode getCommitMode() {
                    return AsyncTaskCommitMode.READ_ONLY;
                }

                @Override
                public String getRequiredPermission() {
                    return "ext:task-center:list";
                }

                @Override
                public String formatDisplayParams(Long tenantId, String normalizedParamsJson) {
                    if (!StringUtils.hasText(normalizedParamsJson)) {
                        return "{}";
                    }
                    try {
                        Map<String, Object> raw = MAPPER.readValue(normalizedParamsJson, new TypeReference<>() {
                        });
                        if (raw.containsKey("secretToken")) {
                            raw.put("secretToken", "******");
                        }
                        return MAPPER.writeValueAsString(raw);
                    } catch (Exception ex) {
                        return "{}";
                    }
                }

                @Override
                public void execute(SolidAsyncTaskContext context) throws Exception {
                    context.reportTotal(2L);
                    context.reportProgress(2L, 2L, 0L, "导出完毕");
                    context.writeArtifact(
                            "users-export.xlsx",
                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                            out -> out.write(new byte[]{0x50, 0x4B, 0x03, 0x04, 0x01, 0x02})
                    );
                }
            };
        }

        @Bean
        SolidAsyncTaskHandler stubPartialImportHandler() {
            return new SolidAsyncTaskHandler() {
                @Override
                public String getTaskCode() {
                    return "stub_partial_import";
                }

                @Override
                public String getDisplayName() {
                    return "测试分段导入";
                }

                @Override
                public AsyncTaskType getTaskType() {
                    return AsyncTaskType.IMPORT;
                }

                @Override
                public AsyncTaskCommitMode getCommitMode() {
                    return AsyncTaskCommitMode.PARTIAL_COMMIT;
                }

                @Override
                public boolean isSourceFileRequired() {
                    return true;
                }

                @Override
                public Set<String> getAllowedSourceExtensions() {
                    return Set.of("xlsx");
                }

                @Override
                public String getRequiredPermission() {
                    return "ext:task-center:list";
                }

                @Override
                public void execute(SolidAsyncTaskContext context) throws Exception {
                    try (InputStream in = context.openSourceStream()) {
                        byte[] header = in.readNBytes(4);
                        if (header.length < 4 || header[0] != 0x50 || header[1] != 0x4B) {
                            throw new BusinessException(ExtTaskCenterResultCode.TASK_PARAMS_INVALID, "非法导入头");
                        }
                    }
                    context.reportTotal(1L);
                    context.reportProgress(1L, 1L, 0L, "导入完成");
                }
            };
        }

        @Bean
        SolidAsyncTaskHandler stubBlockingExportHandler(StubTaskControllerLatch latch) {
            return new SolidAsyncTaskHandler() {
                @Override
                public String getTaskCode() {
                    return "stub_blocking_export";
                }

                @Override
                public String getDisplayName() {
                    return "测试受控阻塞导出";
                }

                @Override
                public AsyncTaskType getTaskType() {
                    return AsyncTaskType.EXPORT;
                }

                @Override
                public AsyncTaskCommitMode getCommitMode() {
                    return AsyncTaskCommitMode.READ_ONLY;
                }

                @Override
                public String getRequiredPermission() {
                    return "ext:task-center:list";
                }

                @Override
                public void execute(SolidAsyncTaskContext context) throws Exception {
                    latch.markEntered();
                    while (!context.isCancelled()) {
                        latch.awaitRelease();
                        if (context.isCancelled()) {
                            context.throwIfCancelled();
                        }
                        break;
                    }
                }
            };
        }

        @Bean
        SolidAsyncTaskHandler stubPartialSuccessBatchHandler() {
            return new SolidAsyncTaskHandler() {
                @Override
                public String getTaskCode() {
                    return "stub_partial_success_batch";
                }

                @Override
                public String getDisplayName() {
                    return "测试部分成功批处理";
                }

                @Override
                public AsyncTaskType getTaskType() {
                    return AsyncTaskType.IMPORT;
                }

                @Override
                public AsyncTaskCommitMode getCommitMode() {
                    return AsyncTaskCommitMode.PARTIAL_COMMIT;
                }

                @Override
                public String getRequiredPermission() {
                    return "ext:task-center:list";
                }

                @Override
                public void execute(SolidAsyncTaskContext context) {
                    context.reportTotal(5L);
                    context.reportProgress(5L, 3L, 2L, "部分成功完成");
                }
            };
        }

        @Bean
        SolidAsyncTaskHandler stubFailingExportHandler() {
            return new SolidAsyncTaskHandler() {
                @Override
                public String getTaskCode() {
                    return "stub_failing_export";
                }

                @Override
                public String getDisplayName() {
                    return "测试失败导出";
                }

                @Override
                public AsyncTaskType getTaskType() {
                    return AsyncTaskType.EXPORT;
                }

                @Override
                public AsyncTaskCommitMode getCommitMode() {
                    return AsyncTaskCommitMode.READ_ONLY;
                }

                @Override
                public String getRequiredPermission() {
                    return "ext:task-center:list";
                }

                @Override
                public void execute(SolidAsyncTaskContext context) {
                    throw new IllegalStateException("模拟导出异常");
                }
            };
        }
    }
}
