package io.github.atengk.solid;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.core.spi.TenantIgnoreTableProvider;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.job.local.lifecycle.LocalJobLifecycleManager;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.job.local.entity.ExtJob;
import io.github.atengk.solid.ext.job.local.entity.ExtJobLog;
import io.github.atengk.solid.ext.job.local.enums.JobRuntimeStateEnum;
import io.github.atengk.solid.ext.job.local.enums.JobSourceEnum;
import io.github.atengk.solid.ext.job.local.mapper.ExtJobLogMapper;
import io.github.atengk.solid.ext.job.local.mapper.ExtJobMapper;
import io.github.atengk.solid.ext.job.local.storage.DbJobLogStorageProvider;
import io.github.atengk.solid.ext.job.local.support.DynamicJobBootstrapLifecycle;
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

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 轻量定时任务扩展（{@code ext-job-local}）单开关零装配、H2 MySQL/PostgreSQL 双库独立 Flyway、
 * 平台归属租户隔离守卫、静态/动态分层治理、异步触发去伪及日志分批清理单体集成测试。
 *
 * @author Ateng
 * @since 2026-12-08
 */
class ExtJobLocalLifecycleAndApiIntegrationTest {

    @AfterEach
    void clearContexts() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
    }

    @Test
    @DisplayName("默认关闭态（enabled=false）下零装配、零线程池、零建表、零菜单种子且接口返回 404")
    void shouldStayCompletelyAbsentWhenDisabled() throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_job_local_off_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, false, false)) {
            assertThat(ctx.getBeansOfType(SolidExtensionDescriptor.class).values())
                    .extracting(SolidExtensionDescriptor::getExtensionId)
                    .doesNotContain("job-local");
            assertThat(ctx.getBeansOfType(FlywayModuleRegistration.class))
                    .doesNotContainKey("extJobLocalFlywayRegistration");
            assertThat(ctx.containsBean("extJobLocalController")).isFalse();
            assertThat(ctx.containsBean("localJobTaskScheduler")).isFalse();
            assertThat(ctx.containsBean("localJobWorkerExecutor")).isFalse();
            assertThat(ctx.containsBean("extJobLocalTriggerExecutor")).isFalse();

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN "
                            + "('ext_job', 'ext_job_log', 'flyway_schema_history_ext_job_local')",
                    Integer.class
            );
            Integer menuSeedCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 53000 AND 53006",
                    Integer.class
            );
            assertThat(tableCount).isZero();
            assertThat(menuSeedCount).isZero();

            MockMvc mockMvc = buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String token = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);
            mockMvc.perform(get("/admin/ext/job-local/page").header("satoken-admin", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(404));
        }
    }

    @ParameterizedTest(name = "enabled=true 双库模式：{0}")
    @ValueSource(strings = {"MySQL", "PostgreSQL"})
    @DisplayName("开启态完成双库独立迁移、平台隔离守卫、静态/动态分层操作、异步防伪触发、单调快照与分批清理")
    void shouldExecuteFullLifecycleAndSecurityInDualDialects(String mode) throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_job_local_" + mode.toLowerCase() + "_" + System.nanoTime()
                + ";MODE=" + mode + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, true, true)) {
            assertThat(ctx.getBeansOfType(SolidExtensionDescriptor.class).values())
                    .extracting(SolidExtensionDescriptor::getExtensionId)
                    .contains("job-local");
            assertThat(ctx.getBeansOfType(FlywayModuleRegistration.class))
                    .containsKey("extJobLocalFlywayRegistration");

            Set<String> ignoredTables = new HashSet<>();
            for (TenantIgnoreTableProvider provider : ctx.getBeansOfType(TenantIgnoreTableProvider.class).values()) {
                ignoredTables.addAll(provider.getIgnoreTables());
            }
            assertThat(ignoredTables).contains("ext_job", "ext_job_log");

            DbJobLogStorageProvider logStorageProvider = ctx.getBean(DbJobLogStorageProvider.class);
            DynamicJobBootstrapLifecycle bootstrapLifecycle = ctx.getBean(DynamicJobBootstrapLifecycle.class);
            assertThat(logStorageProvider.getPhase()).isLessThan(bootstrapLifecycle.getPhase());
            assertThat(bootstrapLifecycle.getPhase()).isLessThan(LocalJobLifecycleManager.LIFECYCLE_PHASE);

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer platformOnlyCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 53000 AND 53006 AND platform_only = 1",
                    Integer.class
            );
            assertThat(platformOnlyCount).isEqualTo(7);

            // 1. 种子普通业务租户，验证菜单隔离及普通租户调接口全返回 403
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
                            9701L, "基础租户套餐", 9710L, "T9710", "演示租户",
                            9720L, "租户管理员", "tenant_admin", 9730L,
                            "tenant_job_admin", "租户运维", "Ateng@9701",
                            List.of(1000L, 1100L)
                    )
            );

            MockMvc mockMvc = buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String tenantToken = Spec4TestFixtures.loginAndGetToken(
                    mockMvc, mapper, "T9710", "tenant_job_admin", "Ateng@9701"
            );
            String superToken = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);

            MvcResult tenantInfo = mockMvc.perform(get("/admin/auth/info").header("satoken-admin", tenantToken))
                    .andExpect(status().isOk())
                    .andReturn();
            assertThat(tenantInfo.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .doesNotContain("/ext/job-local");

            mockMvc.perform(get("/admin/ext/job-local/page").header("satoken-admin", tenantToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(403));

            // 2. 超管即使携带 X-Tenant-Id 观察态头，仍保持平台全局运维视角
            MvcResult pageRes = mockMvc.perform(get("/admin/ext/job-local/page")
                            .header("satoken-admin", superToken)
                            .header("X-Tenant-Id", "9710"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            JsonNode recordsNode = mapper.readTree(pageRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("data").path("records");
            assertThat(recordsNode.isArray()).isTrue();

            long cleanupJobId = findJobIdByName(recordsNode, "extJobLocalLogCleanupJob");
            assertThat(cleanupJobId).isPositive();

            // 3. 静态任务受保护字段拒改（114007）与活跃状态禁删（114006）
            mockMvc.perform(put("/admin/ext/job-local/" + cleanupJobId)
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "triggerType", "CRON",
                                    "cronExpression", "0 30 3 * * ?",
                                    "strategy", "CONCURRENT"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(114007));

            mockMvc.perform(put("/admin/ext/job-local/" + cleanupJobId)
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"triggerType\":\"MANUAL\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(114007));

            mockMvc.perform(put("/admin/ext/job-local/" + cleanupJobId)
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"zone\":\"UTC\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(114007));

            mockMvc.perform(put("/admin/ext/job-local/" + cleanupJobId)
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"clusterLockAutoRenew\":false}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(114007));

            mockMvc.perform(delete("/admin/ext/job-local/" + cleanupJobId)
                            .header("satoken-admin", superToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(114006));

            // 插入一条注解已移除的孤儿静态任务记录，验证呈 UNREGISTERED 并允许软删清理
            ExtJobMapper extJobMapper = ctx.getBean(ExtJobMapper.class);
            ExtJob orphanStatic = buildOrphanJob("orphanStaticJob", JobSourceEnum.STATIC.getCode(), null);
            extJobMapper.insert(orphanStatic);
            mockMvc.perform(delete("/admin/ext/job-local/" + orphanStatic.getId())
                            .header("satoken-admin", superToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            // 4. 动态任务白名单、创建、重名、改名拒绝、更新 reload 与 MISSING_HANDLER 孤儿治理
            mockMvc.perform(get("/admin/ext/job-local/handlers")
                            .header("satoken-admin", superToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data[0].handlerCode").value("solidDemoEchoHandler"));

            mockMvc.perform(post("/admin/ext/job-local")
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "jobName", "badParamJob",
                                    "handlerCode", "solidDemoEchoHandler",
                                    "triggerType", "CRON",
                                    "cronExpression", "0 0 * * * ?",
                                    "defaultParams", "[1,2,3]"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(114005));

            String dynamicCreateBody = mapper.writeValueAsString(Map.ofEntries(
                    Map.entry("jobName", "demoEchoDynamicJob"),
                    Map.entry("handlerCode", "solidDemoEchoHandler"),
                    Map.entry("triggerType", "CRON"),
                    Map.entry("cronExpression", "0 0 4 * * ?"),
                    Map.entry("strategy", "DISCARD"),
                    Map.entry("tenantMode", "PARAM"),
                    Map.entry("status", "RUNNING"),
                    Map.entry("description", "动态演示任务"),
                    Map.entry("defaultParams", "{\"traceId\":\"spoof\",\"baseKey\":\"fromDefault\",\"message\":\"defaultMsg\"}")
            ));
            MvcResult createRes = mockMvc.perform(post("/admin/ext/job-local")
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(dynamicCreateBody))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            long dynamicJobId = Long.parseLong(
                    mapper.readTree(createRes.getResponse().getContentAsString()).path("data").asText()
            );

            mockMvc.perform(post("/admin/ext/job-local")
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(dynamicCreateBody))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(114002));

            mockMvc.perform(put("/admin/ext/job-local/" + dynamicJobId)
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "jobName", "renamedJob",
                                    "handlerCode", "solidDemoEchoHandler",
                                    "triggerType", "CRON",
                                    "cronExpression", "0 0 5 * * ?"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(114012));

            // 暂停动态任务后依然允许异步手动触发
            mockMvc.perform(put("/admin/ext/job-local/" + dynamicJobId + "/status")
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"status\":\"PAUSED\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            mockMvc.perform(post("/admin/ext/job-local/" + dynamicJobId + "/trigger")
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "targetTenantId", 99999999L,
                                    "params", "{\"message\":\"ok\"}"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(114010));

            mockMvc.perform(post("/admin/ext/job-local/" + dynamicJobId + "/trigger")
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "targetTenantId", 9710L,
                                    "params", "{\"traceId\":\"evil-trace\",\"userId\":\"888\",\"tenantId\":\"999\",\"message\":\"manualRun\"}"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.accepted").value(true));

            long logId = waitAndFlushForJobLog(logStorageProvider, mockMvc, mapper, superToken, "demoEchoDynamicJob");
            MvcResult logDetailRes = mockMvc.perform(get("/admin/ext/job-local/logs/" + logId)
                            .header("satoken-admin", superToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            String logDetailJson = logDetailRes.getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertThat(logDetailJson)
                    .contains("tenantId=9710")
                    .contains("manualRun")
                    .contains("baseKey")
                    .doesNotContain("evil-trace");
            JsonNode logDetailData = mapper.readTree(logDetailJson).path("data");
            assertThat(logDetailData.path("executionTenantId").asText()).isEqualTo("9710");
            assertThat(logDetailData.path("nodeId").asText()).isNotBlank();
            String capturedNodeId = logDetailData.path("nodeId").asText();

            mockMvc.perform(get("/admin/ext/job-local/logs/page")
                            .header("satoken-admin", superToken)
                            .param("jobName", "demoEchoDynamicJob")
                            .param("nodeId", capturedNodeId)
                            .param("executionTenantId", "9710"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.total").value(1));

            mockMvc.perform(get("/admin/ext/job-local/logs/page")
                            .header("satoken-admin", superToken)
                            .param("jobName", "demoEchoDynamicJob")
                            .param("executionTenantId", "99999"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.total").value(0));

            // 验证动态任务 zone 与三态 clusterLockAutoRenew 配置与清空及配置态/生效态分离
            mockMvc.perform(put("/admin/ext/job-local/" + dynamicJobId)
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "zone", "Asia/Tokyo",
                                    "clusterLockAutoRenew", false
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            mockMvc.perform(get("/admin/ext/job-local/" + dynamicJobId)
                            .header("satoken-admin", superToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.zone").value("Asia/Tokyo"))
                    .andExpect(jsonPath("$.data.effectiveZone").value("Asia/Tokyo"))
                    .andExpect(jsonPath("$.data.clusterLockAutoRenew").value(false))
                    .andExpect(jsonPath("$.data.effectiveClusterLockAutoRenew").value(false));

            mockMvc.perform(put("/admin/ext/job-local/" + dynamicJobId)
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"zone\":\"\",\"clearClusterLockAutoRenew\":true}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            mockMvc.perform(get("/admin/ext/job-local/" + dynamicJobId)
                            .header("satoken-admin", superToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.zone").doesNotExist())
                    .andExpect(jsonPath("$.data.effectiveZone").isNotEmpty())
                    .andExpect(jsonPath("$.data.clusterLockAutoRenew").doesNotExist())
                    .andExpect(jsonPath("$.data.effectiveClusterLockAutoRenew").value(true));

            // 验证纯手动任务 MANUAL 新建、筛选、禁止启停切换(100001) 与 MANUAL <-> CRON 互转
            MvcResult manualCreateRes = mockMvc.perform(post("/admin/ext/job-local")
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "jobName", "manualDynamicJob",
                                    "handlerCode", "solidDemoEchoHandler",
                                    "triggerType", "MANUAL",
                                    "status", "PAUSED",
                                    "description", "纯手动演示任务"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            long manualJobId = Long.parseLong(
                    mapper.readTree(manualCreateRes.getResponse().getContentAsString()).path("data").asText()
            );

            mockMvc.perform(get("/admin/ext/job-local/" + manualJobId)
                            .header("satoken-admin", superToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.triggerType").value("MANUAL"))
                    .andExpect(jsonPath("$.data.status").value("RUNNING"))
                    .andExpect(jsonPath("$.data.nextExecutionTime").doesNotExist());

            mockMvc.perform(get("/admin/ext/job-local/page")
                            .header("satoken-admin", superToken)
                            .param("triggerType", "MANUAL"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.total").value(1));

            mockMvc.perform(put("/admin/ext/job-local/" + manualJobId + "/status")
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"status\":\"PAUSED\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(100001));

            mockMvc.perform(put("/admin/ext/job-local/" + manualJobId)
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"triggerType\":\"CRON\",\"cronExpression\":\"0 0 6 * * ?\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            mockMvc.perform(put("/admin/ext/job-local/" + manualJobId)
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"triggerType\":\"MANUAL\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            mockMvc.perform(get("/admin/ext/job-local/" + manualJobId)
                            .header("satoken-admin", superToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.triggerType").value("MANUAL"))
                    .andExpect(jsonPath("$.data.cronExpression").doesNotExist());

            // Cron 预演（含时区）与集群运行态自省验证
            mockMvc.perform(get("/admin/ext/job-local/cron-preview")
                            .header("satoken-admin", superToken)
                            .param("cron", "0 0 * * * ?")
                            .param("count", "3")
                            .param("zone", "UTC"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.valid").value(true))
                    .andExpect(jsonPath("$.data.zone").value("UTC"))
                    .andExpect(jsonPath("$.data.nextExecutionTimes.length()").value(3));

            mockMvc.perform(get("/admin/ext/job-local/cron-preview")
                            .header("satoken-admin", superToken)
                            .param("cron", "0 0 * * * ?")
                            .param("zone", "Invalid/Zone"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(114004));

            mockMvc.perform(get("/admin/ext/job-local/cluster-status")
                            .header("satoken-admin", superToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.clusterLockType").value("LOCAL"))
                    .andExpect(jsonPath("$.data.zone").isNotEmpty())
                    .andExpect(jsonPath("$.data.workerMode").value("PLATFORM"))
                    .andExpect(jsonPath("$.data.clusterLockAutoRenew").isBoolean())
                    .andExpect(jsonPath("$.data.registeredJobCount").isNumber());

            // 验证缺失处理器态：MISSING_HANDLER 不删库且禁止启停
            ExtJob missingHandlerJob = buildOrphanJob("missingHandlerDynamicJob", JobSourceEnum.DYNAMIC.getCode(), "missingCode");
            extJobMapper.insert(missingHandlerJob);
            mockMvc.perform(get("/admin/ext/job-local/" + missingHandlerJob.getId())
                            .header("satoken-admin", superToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.runtimeState").value(JobRuntimeStateEnum.MISSING_HANDLER.getCode()));
            mockMvc.perform(put("/admin/ext/job-local/" + missingHandlerJob.getId() + "/status")
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"status\":\"PAUSED\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(114008));

            // 5. 验证历史日志两步分批物理清理
            ExtJobLogMapper logMapper = ctx.getBean(ExtJobLogMapper.class);
            ExtJobLog oldLog = new ExtJobLog();
            oldLog.setJobName("demoEchoDynamicJob");
            oldLog.setTraceId("old-trace-1");
            oldLog.setTriggerType("CRON");
            oldLog.setFireTime(LocalDateTime.now().minusDays(10));
            oldLog.setFinishTime(LocalDateTime.now().minusDays(10));
            oldLog.setDurationMs(5L);
            oldLog.setStatus("SUCCESS");
            oldLog.setRetryCount(0);
            oldLog.setCreateTime(LocalDateTime.now().minusDays(10));
            logMapper.insert(oldLog);

            mockMvc.perform(post("/admin/ext/job-local/logs/clean")
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"retentionDays\":1}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.deletedCount").value(1));

            // 6. 验证触发线程池满队返回 114009（1核心 + 1最大 + 1队列容量）
            String slowTriggerBody = mapper.writeValueAsString(Map.of(
                    "targetTenantId", 9710L,
                    "params", "{\"sleepMs\":1200}"
            ));
            boolean rejectedCaught = false;
            for (int i = 0; i < 6; i++) {
                MvcResult res = mockMvc.perform(post("/admin/ext/job-local/" + dynamicJobId + "/trigger")
                                .header("satoken-admin", superToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(slowTriggerBody))
                        .andExpect(status().isOk())
                        .andReturn();
                int code = mapper.readTree(res.getResponse().getContentAsString()).path("code").asInt();
                if (code == 114009) {
                    rejectedCaught = true;
                    break;
                }
            }
            assertThat(rejectedCaught).isTrue();
        }
    }

    private static ConfigurableApplicationContext startContext(String dbUrl, boolean enabled, boolean multiTenant) {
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
                        "--ateng.solid.ext.job-local.enabled=" + enabled,
                        "--ateng.solid.ext.job-local.demo-handler-enabled=" + enabled,
                        "--ateng.boot.job.local.worker.mode=PLATFORM",
                        "--ateng.boot.job.local.worker.core-pool-size=1",
                        "--ateng.boot.job.local.worker.max-pool-size=1",
                        "--ateng.boot.job.local.worker.queue-capacity=1"
                );
    }

    private static MockMvc buildMockMvc(ConfigurableApplicationContext ctx) {
        WebApplicationContext wac = (WebApplicationContext) ctx;
        DefaultMockMvcBuilder builder = MockMvcBuilders.webAppContextSetup(wac);
        new SpringBootMockMvcBuilderCustomizer(wac).customize(builder);
        return builder.build();
    }

    private static long findJobIdByName(JsonNode records, String jobName) {
        for (JsonNode item : records) {
            if (jobName.equals(item.path("jobName").asText())) {
                return Long.parseLong(item.path("id").asText());
            }
        }
        return -1L;
    }

    private static long waitAndFlushForJobLog(
            DbJobLogStorageProvider storageProvider,
            MockMvc mockMvc,
            ObjectMapper mapper,
            String token,
            String jobName
    ) throws Exception {
        long deadline = System.currentTimeMillis() + 5000L;
        while (System.currentTimeMillis() < deadline) {
            storageProvider.flushPending();
            MvcResult res = mockMvc.perform(get("/admin/ext/job-local/logs/page")
                            .header("satoken-admin", token)
                            .param("jobName", jobName))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode records = mapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("data").path("records");
            if (records.isArray() && !records.isEmpty()) {
                JsonNode first = records.get(0);
                assertThat(first.has("errorStack")).isFalse();
                assertThat(first.has("logs")).isFalse();
                return Long.parseLong(first.path("id").asText());
            }
            Thread.sleep(50L);
        }
        throw new AssertionError("等待定时任务异步日志落盘超时: " + jobName);
    }

    private static ExtJob buildOrphanJob(String jobName, String jobSource, String handlerCode) {
        LocalDateTime now = LocalDateTime.now();
        ExtJob entity = new ExtJob();
        entity.setJobName(jobName);
        entity.setJobSource(jobSource);
        entity.setHandlerCode(handlerCode);
        entity.setTriggerType("CRON");
        entity.setCronExpression("0 0 1 * * ?");
        entity.setStrategy("DISCARD");
        entity.setMaxRetries(0);
        entity.setRetryIntervalMs(1000L);
        entity.setClusterLock(0);
        entity.setClusterLockLeaseMs(300000L);
        entity.setTenantMode("IGNORE");
        entity.setTenantConcurrency(1);
        entity.setStatus("RUNNING");
        entity.setCreateBy("SYSTEM");
        entity.setCreateTime(now);
        entity.setUpdateBy("SYSTEM");
        entity.setUpdateTime(now);
        entity.setDeleted(0L);
        return entity;
    }
}
