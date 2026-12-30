package io.github.atengk.solid;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.core.util.PasswordUtil;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.boot.mybatisplus.handler.EncryptTypeHandler;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.event.DomainEventPublisher;
import io.github.atengk.solid.common.event.UserDeletedEvent;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.common.spi.notice.NoticeSendService;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchCategories;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchHit;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchProvider;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchQuery;
import io.github.atengk.solid.ext.notice.entity.ExtNotice;
import io.github.atengk.solid.ext.notice.mapper.ExtNoticeMapper;
import io.github.atengk.solid.ext.notice.service.ExtNoticeManageService;
import io.github.atengk.solid.ext.workflow.api.result.ExtWorkflowResultCode;
import io.github.atengk.solid.ext.workflow.autoconfigure.ExtWorkflowAutoConfiguration;
import io.github.atengk.solid.ext.workflow.entity.ExtWfApprovalPhrase;
import io.github.atengk.solid.ext.workflow.mapper.ExtWfApprovalPhraseMapper;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.autoconfigure.web.servlet.SpringBootMockMvcBuilderCustomizer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 轻量审批工作流扩展（{@code ext-workflow}）默认关闭零装配、H2 MySQL/PostgreSQL 双库独立 Flyway 迁移、
 * 全量 REST 端点鉴权、字符串雪花主键序列化、超管观察态隔离、IDOR 防护、读侧 {@code HIDDEN} 剥离、
 * 管理员监控全量透出及真实 {@code LocalDriver} {@code SERVER_PROXY} 附件全链路集成测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class ExtWorkflowLifecycleAndApiIntegrationTest {

    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";
    private static final String TENANT_HEADER = "X-Tenant-Id";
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
    @DisplayName("默认关闭态下零装配、零建表、零菜单种子且工作流端点返回 404")
    void shouldStayCompletelyAbsentWhenDisabled() throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_workflow_off_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, false, false, storageTempDir)) {
            assertThat(ctx.getBeansOfType(SolidExtensionDescriptor.class).values())
                    .extracting(SolidExtensionDescriptor::getExtensionId)
                    .doesNotContain("workflow");
            assertThat(ctx.getBeansOfType(FlywayModuleRegistration.class))
                    .doesNotContainKey("extWorkflowFlywayRegistration");

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN "
                            + "('ext_wf_process_def', 'ext_wf_instance', 'ext_wf_attachment', 'ext_wf_approval_phrase', 'flyway_schema_history_ext_workflow')",
                    Integer.class
            );
            Integer menuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 59000 AND 59401",
                    Integer.class
            );
            assertThat(tableCount).isZero();
            assertThat(menuCount).isZero();

            MockMvc mockMvc = buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String token = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);
            mockMvc.perform(get("/admin/ext/workflow/definitions/page").header(ADMIN_TOKEN_HEADER, token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(404));
            mockMvc.perform(get("/admin/ext/workflow/tasks/todo/page").header(ADMIN_TOKEN_HEADER, token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(404));
        }
    }

    @ParameterizedTest(name = "enabled=true 双库模式：{0}")
    @ValueSource(strings = {"MySQL", "PostgreSQL"})
    @DisplayName("开启态完整执行双库迁移、REST 全生命周期、观察态拦截、IDOR、HIDDEN 剥离与本地代理附件")
    void shouldExecuteFullWorkflowLifecycleInDualDialects(String mode) throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_workflow_" + mode.toLowerCase() + "_" + System.nanoTime()
                + ";MODE=" + mode + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, true, true, storageTempDir)) {
            assertThat(ctx.getBeansOfType(SolidExtensionDescriptor.class).values())
                    .anySatisfy(descriptor -> {
                        assertThat(descriptor.getExtensionId()).isEqualTo("workflow");
                        assertThat(descriptor.exposeBeforeLogin()).isFalse();
                        assertThat(descriptor.isTenantPackageGated()).isTrue();
                    });
            FlywayModuleRegistration registration = ctx.getBeansOfType(FlywayModuleRegistration.class)
                    .get("extWorkflowFlywayRegistration");
            assertThat(registration).isNotNull();
            assertThat(registration.getOrder()).isEqualTo(ExtWorkflowAutoConfiguration.WORKFLOW_FLYWAY_ORDER);

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN "
                            + "('ext_wf_process_def', 'ext_wf_process_def_version', 'ext_wf_instance', "
                            + "'ext_wf_execution_token', 'ext_wf_task', 'ext_wf_task_history', "
                            + "'ext_wf_cc_record', 'ext_wf_attachment', 'ext_wf_approval_phrase', 'flyway_schema_history_ext_workflow')",
                    Integer.class
            );
            Integer menuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 59000 AND 59401 AND platform_only = 0",
                    Integer.class
            );
            assertThat(tableCount).isEqualTo(10);
            assertThat(menuCount).isEqualTo(7);

            Spec4TestFixtures.TenantMappers mappers = new Spec4TestFixtures.TenantMappers(
                    ctx.getBean(SysTenantPackageMapper.class),
                    ctx.getBean(SysTenantPackageMenuMapper.class),
                    ctx.getBean(SysTenantMapper.class),
                    ctx.getBean(SysRoleMapper.class),
                    ctx.getBean(SysRoleMenuMapper.class),
                    ctx.getBean(SysUserMapper.class),
                    ctx.getBean(SysUserRoleMapper.class)
            );
            List<Long> allMenus = List.of(1000L, 2000L, 59000L, 59100L, 59200L, 59300L, 59301L, 59400L, 59401L);
            Spec4TestFixtures.seedTenantWithUser(
                    mappers,
                    new Spec4TestFixtures.TenantSeed(
                            9901L, "工作流测试套餐", 9910L, "T9910", "工作流测试租户",
                            9920L, "流程设计管理员", "wf_designer", 9930L,
                            "wf_designer_u", "流程设计师", "Ateng@9910", allMenus
                    )
            );
            seedExtraTenantUser(mappers, 9910L, 9921L, "wf_starter", "wf_starter_u", "发起人", 9940L, "Ateng@9910",
                    List.of(59000L, 59100L));
            seedExtraTenantUser(mappers, 9910L, 9922L, "wf_approver", "wf_approver_u", "审批人", 9941L, "Ateng@9910",
                    List.of(59000L, 59200L));
            seedExtraTenantUser(mappers, 9910L, 9923L, "wf_outsider", "wf_outsider_u", "无关人", 9942L, "Ateng@9910",
                    List.of(59000L, 59100L));
            seedExtraTenantUser(mappers, 9910L, 9924L, "wf_monitor", "wf_monitor_u", "监控员", 9943L, "Ateng@9910",
                    List.of(59000L, 59400L, 59401L));

            MockMvc mockMvc = buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String designerToken = Spec4TestFixtures.loginAndGetToken(mockMvc, mapper, "T9910", "wf_designer_u", "Ateng@9910");
            String starterToken = Spec4TestFixtures.loginAndGetToken(mockMvc, mapper, "T9910", "wf_starter_u", "Ateng@9910");
            String approverToken = Spec4TestFixtures.loginAndGetToken(mockMvc, mapper, "T9910", "wf_approver_u", "Ateng@9910");
            String outsiderToken = Spec4TestFixtures.loginAndGetToken(mockMvc, mapper, "T9910", "wf_outsider_u", "Ateng@9910");
            String monitorToken = Spec4TestFixtures.loginAndGetToken(mockMvc, mapper, "T9910", "wf_monitor_u", "Ateng@9910");
            String superAdminToken = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);

            // 1. 发现白名单处理器、预设与统一选人选项
            mockMvc.perform(get("/admin/ext/workflow/service-handlers").header(ADMIN_TOKEN_HEADER, designerToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data[0].handlerKey").value("workflow_amount_risk_tag"));
            mockMvc.perform(get("/admin/ext/workflow/definitions/presets").header(ADMIN_TOKEN_HEADER, designerToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.length()").value(2));
            mockMvc.perform(get("/admin/ext/workflow/recipients/options").header(ADMIN_TOKEN_HEADER, starterToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            // 2. 保存草稿 -> 干跑校验 -> 发布版本 -> 查询不可变版本
            Map<String, Object> draftPayload = buildSampleDraftPayload();
            mockMvc.perform(post("/admin/ext/workflow/definitions/draft")
                            .header(ADMIN_TOKEN_HEADER, designerToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(draftPayload)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            mockMvc.perform(post("/admin/ext/workflow/definitions/validate")
                            .header(ADMIN_TOKEN_HEADER, designerToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(draftPayload)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.valid").value(true));
            mockMvc.perform(post("/admin/ext/workflow/definitions/it_demo_flow/publish")
                            .header(ADMIN_TOKEN_HEADER, designerToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.versionNo").value(1));
            mockMvc.perform(get("/admin/ext/workflow/definitions/it_demo_flow/versions")
                            .header(ADMIN_TOKEN_HEADER, designerToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.length()").value(1));

            // 3. 平台超管跨租户观察态：允许治理查询，禁止发起申请与上传个人草案附件 (120003)
            mockMvc.perform(get("/admin/ext/workflow/definitions/page")
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .header(TENANT_HEADER, "9910"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            mockMvc.perform(get("/admin/ext/workflow/manage/instances/page")
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .header(TENANT_HEADER, "9910"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            mockMvc.perform(post("/admin/ext/workflow/instances/start")
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .header(TENANT_HEADER, "9910")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("processKey", "it_demo_flow"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtWorkflowResultCode.OBSERVATION_PERSONAL_ACTION_FORBIDDEN.getCode()));
            mockMvc.perform(post("/admin/ext/workflow/attachments/upload-init")
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .header(TENANT_HEADER, "9910")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "fileName", "proof.pdf",
                                    "fileSize", 16))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtWorkflowResultCode.OBSERVATION_PERSONAL_ACTION_FORBIDDEN.getCode()));

            // 4. 发起人完成真实 LocalDriver SERVER_PROXY PDF 附件上传
            byte[] pdfBytes = "%PDF-1.4\nworkflow-test-content\n".getBytes(StandardCharsets.UTF_8);
            String initBody = mockMvc.perform(post("/admin/ext/workflow/attachments/upload-init")
                            .header(ADMIN_TOKEN_HEADER, starterToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "fileName", "proof.pdf",
                                    "fileSize", pdfBytes.length))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.uploadMode").value("SERVER_PROXY"))
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            String uploadToken = mapper.readTree(initBody).path("data").path("uploadToken").asText();
            mockMvc.perform(put("/admin/ext/workflow/attachments/upload-parts/" + uploadToken + "/1")
                            .header(ADMIN_TOKEN_HEADER, starterToken)
                            .contentType(MediaType.APPLICATION_OCTET_STREAM)
                            .content(pdfBytes))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            String completeBody = mockMvc.perform(post("/admin/ext/workflow/attachments/upload-complete")
                            .header(ADMIN_TOKEN_HEADER, starterToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("uploadToken", uploadToken))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            JsonNode attNode = mapper.readTree(completeBody).path("data");
            assertThat(attNode.get("fileId").isTextual()).isTrue();
            String fileId = attNode.get("fileId").asText();

            // 5. 发起流程实例并核验 JSON 字符串主键、防 IDOR 与审批视角 HIDDEN 剥离
            mockMvc.perform(get("/admin/ext/workflow/definitions/available")
                            .header(ADMIN_TOKEN_HEADER, starterToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.length()").value(1));
            Map<String, Object> startForm = new LinkedHashMap<>();
            startForm.put("reason", "出差报备");
            startForm.put("secretNote", "TOP_SECRET_NOTE");
            startForm.put("proofFile", List.of(Map.of("fileId", fileId, "fileName", "proof.pdf")));
            String startBody = mockMvc.perform(post("/admin/ext/workflow/instances/start")
                            .header(ADMIN_TOKEN_HEADER, starterToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "processKey", "it_demo_flow",
                                    "title", "出差审批测试单",
                                    "formData", startForm))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            JsonNode instNode = mapper.readTree(startBody).path("data");
            assertThat(instNode.get("id").isTextual()).isTrue();
            String instanceId = instNode.get("id").asText();

            mockMvc.perform(get("/admin/ext/workflow/instances/" + instanceId)
                            .header(ADMIN_TOKEN_HEADER, outsiderToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtWorkflowResultCode.WORKFLOW_INSTANCE_ACCESS_DENIED.getCode()));

            String todoBody = mockMvc.perform(get("/admin/ext/workflow/tasks/todo/page")
                            .header(ADMIN_TOKEN_HEADER, approverToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.total").value(1))
                    .andExpect(jsonPath("$.data.records[0].quickApproveAllowed").value(true))
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            String taskId = mapper.readTree(todoBody).path("data").path("records").get(0).path("id").asText();

            String taskDetailBody = mockMvc.perform(get("/admin/ext/workflow/tasks/" + taskId)
                            .header(ADMIN_TOKEN_HEADER, approverToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            JsonNode taskDetailData = mapper.readTree(taskDetailBody).path("data");
            assertThat(taskDetailData.path("instance").path("formData").has("secretNote")).isFalse();
            assertThat(taskDetailData.path("fieldPermissions").has("secretNote")).isFalse();
            assertThat(taskDetailData.path("instance").path("formData").path("reason").asText()).isEqualTo("出差报备");

            // 6. 监控视角保留完整表单字段，空原因强制终止拦截 120013，合法下载返回短链
            mockMvc.perform(get("/admin/ext/workflow/manage/instances/" + instanceId)
                            .header(ADMIN_TOKEN_HEADER, monitorToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.instance.formData.secretNote").value("TOP_SECRET_NOTE"));
            mockMvc.perform(post("/admin/ext/workflow/manage/instances/" + instanceId + "/terminate")
                            .header(ADMIN_TOKEN_HEADER, monitorToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("reason", "   "))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtWorkflowResultCode.INTERVENE_REASON_REQUIRED.getCode()));
            mockMvc.perform(get("/admin/ext/workflow/attachments/" + fileId + "/download-url")
                            .header(ADMIN_TOKEN_HEADER, approverToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.downloadUrl").isNotEmpty());

            // 7. 审批通过并核验工作台徽标归零
            mockMvc.perform(post("/admin/ext/workflow/tasks/" + taskId + "/approve")
                            .header(ADMIN_TOKEN_HEADER, approverToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("comment", "同意"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.status").value("APPROVED"));
            mockMvc.perform(get("/admin/ext/workflow/tasks/workbench-counts")
                            .header(ADMIN_TOKEN_HEADER, approverToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.todoCount").value(0));
        }
    }

    @ParameterizedTest(name = "Spec 13A 工作流真实通知穿透、批量同意、常用语与检索双库模式：{0}")
    @ValueSource(strings = {"MySQL", "PostgreSQL"})
    @DisplayName("WorkflowNotificationListener 真实穿透 ExtNoticeManageService、独立事务快捷批量同意、常用审批语与全局检索全链路")
    void shouldExecuteRealNoticeBridgeBatchApprovePhrasesAndSearchInDualDialects(String mode) throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_workflow_sync_" + mode.toLowerCase() + "_" + System.nanoTime()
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
            long tenantId = 9960L;
            List<Long> allMenus = List.of(1000L, 2000L, 52000L, 52001L, 59000L, 59100L, 59200L, 59300L, 59301L, 59400L, 59401L);
            Spec4TestFixtures.seedTenantWithUser(
                    mappers,
                    new Spec4TestFixtures.TenantSeed(
                            9961L, "工作流通知联合套餐", tenantId, "T9960", "工作流联调租户",
                            9962L, "流程管理员", "wf_sync_admin", 9963L,
                            "wf_sync_admin_u", "流程管理员", "Ateng@9960", allMenus
                    )
            );
            seedExtraTenantUser(mappers, tenantId, 9964L, "wf_sync_starter", "wf_sync_starter_u", "发起员工", 9965L, "Ateng@9960",
                    List.of(52000L, 52001L, 59000L, 59100L));
            seedExtraTenantUser(mappers, tenantId, 9966L, "wf_sync_approver", "wf_sync_approver_u", "审批主管", 9967L, "Ateng@9960",
                    List.of(52000L, 52001L, 59000L, 59200L));
            seedExtraTenantUser(mappers, tenantId, 9968L, "wf_sync_cc", "wf_sync_cc_u", "抄送同事", 9969L, "Ateng@9960",
                    List.of(52000L, 52001L, 59000L, 59200L));

            MockMvc mockMvc = buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String adminToken = Spec4TestFixtures.loginAndGetToken(mockMvc, mapper, "T9960", "wf_sync_admin_u", "Ateng@9960");
            String starterToken = Spec4TestFixtures.loginAndGetToken(mockMvc, mapper, "T9960", "wf_sync_starter_u", "Ateng@9960");
            String approverToken = Spec4TestFixtures.loginAndGetToken(mockMvc, mapper, "T9960", "wf_sync_approver_u", "Ateng@9960");
            String ccToken = Spec4TestFixtures.loginAndGetToken(mockMvc, mapper, "T9960", "wf_sync_cc_u", "Ateng@9960");
            String superAdminToken = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);

            // 1. 发布三条不同字段权限策略的流程（A 无必填可快批、B 顶层必填不可快批、C 子表父级 READONLY 忽略子列必填可快批）
            saveAndPublishFlow(mockMvc, mapper, adminToken, buildCustomFlowPayload(
                    "flow_quick_ok", "无必填快批流程", "9967",
                    Map.of("reason", "READONLY"), true));
            saveAndPublishFlow(mockMvc, mapper, adminToken, buildCustomFlowPayload(
                    "flow_top_required", "含必填意见流程", "9967",
                    Map.of("reason", "READONLY", "auditMemo", "REQUIRED"), false));
            saveAndPublishFlow(mockMvc, mapper, adminToken, buildCustomFlowPayload(
                    "flow_subform_ro", "子表只读忽略子列必填流程", "9967",
                    Map.of("reason", "READONLY", "items", "READONLY", "items.cost", "REQUIRED"), false));

            // 2. 真实穿透 ExtNoticeManageService 验证：发起(待办+抄送) -> 退回(退回通知) -> 重提 -> 审批办结(结果通知)
            String startBody = mockMvc.perform(post("/admin/ext/workflow/instances/start")
                            .header(ADMIN_TOKEN_HEADER, starterToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "processKey", "flow_quick_ok",
                                    "title", "真通知穿透差旅单",
                                    "formData", Map.of("reason", "客户拜访"),
                                    "ccUserIds", List.of(9969L)
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            long notifyInstId = Long.parseLong(mapper.readTree(startBody).path("data").path("id").asText());

            String firstTodoBody = mockMvc.perform(get("/admin/ext/workflow/tasks/todo/page")
                            .header(ADMIN_TOKEN_HEADER, approverToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.total").value(1))
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            long firstTaskId = Long.parseLong(
                    mapper.readTree(firstTodoBody).path("data").path("records").get(0).path("id").asText());

            ExtNoticeMapper noticeMapper = ctx.getBean(ExtNoticeMapper.class);
            String todoBizUrl = "/ext/workflow/workbench?tab=todo&instanceId=" + notifyInstId + "&taskId=" + firstTaskId;
            String ccBizUrl = "/ext/workflow/workbench?tab=cc&instanceId=" + notifyInstId;
            String startedBizUrl = "/ext/workflow/workbench?tab=started&instanceId=" + notifyInstId;

            assertThat(waitUntilNoticeExists(noticeMapper, tenantId, todoBizUrl, "待办审批")).isNotNull();
            assertThat(waitUntilNoticeExists(noticeMapper, tenantId, ccBizUrl, "流程抄送")).isNotNull();

            // 退回至 START 节点 -> 真实落库退回通知（不再触发 111005 / 111008）
            mockMvc.perform(post("/admin/ext/workflow/tasks/" + firstTaskId + "/return")
                            .header(ADMIN_TOKEN_HEADER, approverToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "targetNodeId", "start",
                                    "comment", "请补齐行程明细"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            assertThat(waitUntilNoticeExists(noticeMapper, tenantId, startedBizUrl, "流程退回")).isNotNull();

            // 发起人重提 -> 审批人同意办结 -> 真实落库流程办结通知
            mockMvc.perform(post("/admin/ext/workflow/instances/" + notifyInstId + "/resubmit")
                            .header(ADMIN_TOKEN_HEADER, starterToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "formData", Map.of("reason", "已补齐客户拜访行程")
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            String resubmitTodoBody = mockMvc.perform(get("/admin/ext/workflow/tasks/todo/page")
                            .header(ADMIN_TOKEN_HEADER, approverToken))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            long resubmitTaskId = Long.parseLong(
                    mapper.readTree(resubmitTodoBody).path("data").path("records").get(0).path("id").asText());
            mockMvc.perform(post("/admin/ext/workflow/tasks/" + resubmitTaskId + "/approve")
                            .header(ADMIN_TOKEN_HEADER, approverToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("comment", "同意"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("APPROVED"));
            assertThat(waitUntilNoticeExists(noticeMapper, tenantId, startedBizUrl, "审批结果")).isNotNull();

            // 3. 发起 A(无必填)、B(含顶层必填)、C(子表只读忽略子列必填) 三条待办，校验 quickApproveAllowed 与独立事务批量同意
            long instA = startSimpleInstance(mockMvc, mapper, starterToken, "flow_quick_ok", "批量同意样本A");
            long instB = startSimpleInstance(mockMvc, mapper, starterToken, "flow_top_required", "批量同意样本B必填");
            long instC = startSimpleInstance(mockMvc, mapper, starterToken, "flow_subform_ro", "批量同意样本C子表只读");

            String batchTodoBody = mockMvc.perform(get("/admin/ext/workflow/tasks/todo/page")
                            .header(ADMIN_TOKEN_HEADER, approverToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.total").value(3))
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            JsonNode todoRecords = mapper.readTree(batchTodoBody).path("data").path("records");
            Map<Long, Long> instToTask = new LinkedHashMap<>();
            Map<Long, Boolean> instToQuick = new LinkedHashMap<>();
            for (JsonNode rec : todoRecords) {
                long iId = Long.parseLong(rec.path("instanceId").asText());
                long tId = Long.parseLong(rec.path("id").asText());
                instToTask.put(iId, tId);
                instToQuick.put(iId, rec.path("quickApproveAllowed").asBoolean());
            }
            assertThat(instToQuick.get(instA)).isTrue();
            assertThat(instToQuick.get(instB)).isFalse();
            assertThat(instToQuick.get(instC)).isTrue();

            // 观察态拦截 120003 & 超 20 条上限拦截 120027
            mockMvc.perform(post("/admin/ext/workflow/tasks/batch-approve")
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .header(TENANT_HEADER, String.valueOf(tenantId))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("taskIds", List.of(instToTask.get(instA))))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtWorkflowResultCode.OBSERVATION_PERSONAL_ACTION_FORBIDDEN.getCode()));
            mockMvc.perform(post("/admin/ext/workflow/tasks/batch-approve")
                            .header(ADMIN_TOKEN_HEADER, approverToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "taskIds", LongStream.rangeClosed(1, 21).boxed().toList()
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtWorkflowResultCode.WORKFLOW_BATCH_APPROVE_LIMIT_EXCEEDED.getCode()));

            // 混合批次 [A, B, C]：B 独立失败返 120026，A 与 C 在各自独立事务内正常通过
            mockMvc.perform(post("/admin/ext/workflow/tasks/batch-approve")
                            .header(ADMIN_TOKEN_HEADER, approverToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "taskIds", List.of(instToTask.get(instA), instToTask.get(instB), instToTask.get(instC)),
                                    "comment", "桌面快捷批量同意"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.totalCount").value(3))
                    .andExpect(jsonPath("$.data.successCount").value(2))
                    .andExpect(jsonPath("$.data.failCount").value(1))
                    .andExpect(jsonPath("$.data.items[0].success").value(true))
                    .andExpect(jsonPath("$.data.items[1].success").value(false))
                    .andExpect(jsonPath("$.data.items[1].code").value(120026))
                    .andExpect(jsonPath("$.data.items[2].success").value(true));

            // 确认 A 与 C 已办结，仅剩 B 仍在待办
            mockMvc.perform(get("/admin/ext/workflow/tasks/todo/page")
                            .header(ADMIN_TOKEN_HEADER, approverToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.total").value(1))
                    .andExpect(jsonPath("$.data.records[0].instanceId").value(String.valueOf(instB)));

            // 4. 个人常用审批语 CRUD、观察态拦截(120003)、越权拦截(120028)、20条上限(120029) 与离职清理
            mockMvc.perform(get("/admin/ext/workflow/phrases")
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .header(TENANT_HEADER, String.valueOf(tenantId)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtWorkflowResultCode.OBSERVATION_PERSONAL_ACTION_FORBIDDEN.getCode()));

            mockMvc.perform(get("/admin/ext/workflow/phrases")
                            .header(ADMIN_TOKEN_HEADER, approverToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.builtInPhrases").isNotEmpty())
                    .andExpect(jsonPath("$.data.customPhrases.length()").value(0));

            String firstPhraseBody = mockMvc.perform(post("/admin/ext/workflow/phrases")
                            .header(ADMIN_TOKEN_HEADER, approverToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("content", "同意，请财务付款", "sort", 1))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            String firstPhraseId = mapper.readTree(firstPhraseBody).path("data").path("id").asText();

            mockMvc.perform(put("/admin/ext/workflow/phrases/" + firstPhraseId)
                            .header(ADMIN_TOKEN_HEADER, approverToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("content", "同意，请加快处理", "sort", 2))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.content").value("同意，请加快处理"));

            // 同租户其他有审批权限的同事不得越权修改或删除（120028）
            mockMvc.perform(delete("/admin/ext/workflow/phrases/" + firstPhraseId)
                            .header(ADMIN_TOKEN_HEADER, ccToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtWorkflowResultCode.WORKFLOW_APPROVAL_PHRASE_NOT_FOUND.getCode()));

            // 填满至 20 条，第 21 条被 120029 拦截
            for (int i = 2; i <= 20; i++) {
                mockMvc.perform(post("/admin/ext/workflow/phrases")
                                .header(ADMIN_TOKEN_HEADER, approverToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(Map.of("content", "自定义短语#" + i, "sort", i))))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(200));
            }
            mockMvc.perform(post("/admin/ext/workflow/phrases")
                            .header(ADMIN_TOKEN_HEADER, approverToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("content", "超限第21条短语"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtWorkflowResultCode.WORKFLOW_APPROVAL_PHRASE_LIMIT_EXCEEDED.getCode()));

            // 5. 全局检索提供者（WORKFLOW）：按 ownerTenantId 命中本人待办与我发起的实例，超管观察态零泄露
            SolidGlobalSearchProvider wfSearchProvider = ctx.getBeansOfType(SolidGlobalSearchProvider.class)
                    .values().stream()
                    .filter(p -> SolidGlobalSearchCategories.WORKFLOW.equals(p.getCategory()))
                    .findFirst()
                    .orElseThrow();
            List<SolidGlobalSearchHit> approverHits = wfSearchProvider.search(new SolidGlobalSearchQuery(
                    tenantId, tenantId, 9967L, Set.of("ext:workflow:approve"), "样本B必填", 5));
            assertThat(approverHits).anySatisfy(hit -> {
                assertThat(hit.id()).isEqualTo("task:" + instToTask.get(instB));
                assertThat(hit.bizUrl()).isEqualTo("/ext/workflow/workbench?tab=todo&instanceId=" + instB + "&taskId=" + instToTask.get(instB));
            });
            List<SolidGlobalSearchHit> starterHits = wfSearchProvider.search(new SolidGlobalSearchQuery(
                    tenantId, tenantId, 9965L, Set.of("ext:workflow:start"), "真通知穿透", 5));
            assertThat(starterHits).anySatisfy(hit -> {
                assertThat(hit.id()).isEqualTo("instance:" + notifyInstId);
                assertThat(hit.bizUrl()).isEqualTo("/ext/workflow/workbench?tab=started&instanceId=" + notifyInstId);
            });
            List<SolidGlobalSearchHit> superObserverHits = wfSearchProvider.search(new SolidGlobalSearchQuery(
                    0L, tenantId, 1L, Set.of("*:*:*"), "样本B必填", 5));
            assertThat(superObserverHits).isEmpty();

            // 6. 员工删除事件自动清理个人常用审批语
            ctx.getBean(DomainEventPublisher.class).publish(UserDeletedEvent.builder()
                    .tenantId(tenantId)
                    .userIds(List.of(9967L))
                    .build());
            ExtWfApprovalPhraseMapper phraseMapper = ctx.getBean(ExtWfApprovalPhraseMapper.class);
            Long remainingPhrases = TenantContextHolder.runWithTenant(tenantId, () ->
                    phraseMapper.selectCount(com.baomidou.mybatisplus.core.toolkit.Wrappers.<ExtWfApprovalPhrase>lambdaQuery()
                            .eq(ExtWfApprovalPhrase::getTenantId, tenantId)
                            .eq(ExtWfApprovalPhrase::getUserId, 9967L))
            );
            assertThat(remainingPhrases).isZero();
        }
    }

    private static void saveAndPublishFlow(
            MockMvc mockMvc,
            ObjectMapper mapper,
            String token,
            Map<String, Object> draftPayload
    ) throws Exception {
        String processKey = String.valueOf(draftPayload.get("processKey"));
        mockMvc.perform(post("/admin/ext/workflow/definitions/draft")
                        .header(ADMIN_TOKEN_HEADER, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(draftPayload)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(post("/admin/ext/workflow/definitions/" + processKey + "/publish")
                        .header(ADMIN_TOKEN_HEADER, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    private static long startSimpleInstance(
            MockMvc mockMvc,
            ObjectMapper mapper,
            String token,
            String processKey,
            String title
    ) throws Exception {
        String body = mockMvc.perform(post("/admin/ext/workflow/instances/start")
                        .header(ADMIN_TOKEN_HEADER, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "processKey", processKey,
                                "title", title,
                                "formData", Map.of(
                                        "reason", "常规审批申请",
                                        "items", List.of(Map.of("cost", 100))
                                )
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return Long.parseLong(mapper.readTree(body).path("data").path("id").asText());
    }

    private static Map<String, Object> buildCustomFlowPayload(
            String processKey,
            String name,
            String assigneeUserId,
            Map<String, String> approveFieldPermissions,
            boolean allowReturn
    ) {
        Map<String, Object> startNode = new LinkedHashMap<>();
        startNode.put("nodeId", "start");
        startNode.put("nodeName", "发起申请");
        startNode.put("nodeType", "START");
        startNode.put("properties", Map.of("allowCc", true));

        Map<String, Object> approveNode = new LinkedHashMap<>();
        approveNode.put("nodeId", "approve_1");
        approveNode.put("nodeName", "主管审批");
        approveNode.put("nodeType", "USER_TASK");
        approveNode.put("signType", "SINGLE");
        approveNode.put("assigneeConfig", Map.of("type", "USERS", "values", List.of(assigneeUserId)));
        approveNode.put("properties", Map.of(
                "allowReturn", allowReturn,
                "returnScope", "START_ONLY",
                "allowReject", true
        ));

        Map<String, Object> endNode = new LinkedHashMap<>();
        endNode.put("nodeId", "end");
        endNode.put("nodeName", "审批通过");
        endNode.put("nodeType", "END");
        endNode.put("endStatus", "APPROVED");

        Map<String, Object> graph = Map.of(
                "nodes", List.of(startNode, approveNode, endNode),
                "edges", List.of(
                        Map.of("edgeId", "e1", "sourceNodeId", "start", "targetNodeId", "approve_1"),
                        Map.of("edgeId", "e2", "sourceNodeId", "approve_1", "targetNodeId", "end")
                )
        );
        Map<String, Object> subformField = new LinkedHashMap<>();
        subformField.put("type", "subform");
        subformField.put("modelKey", "items");
        subformField.put("label", "费用明细");
        subformField.put("children", List.of(
                Map.of("type", "input-number", "modelKey", "cost", "label", "金额")
        ));
        Map<String, Object> formSchema = Map.of(
                "fields", List.of(
                        Map.of("type", "input", "modelKey", "reason", "label", "申请事由"),
                        Map.of("type", "textarea", "modelKey", "auditMemo", "label", "审批意见备注"),
                        subformField
                )
        );
        Map<String, Object> fieldPermissions = Map.of(
                "start", Map.of(
                        "reason", "EDITABLE",
                        "auditMemo", "EDITABLE",
                        "items", "EDITABLE",
                        "items.cost", "EDITABLE"
                ),
                "approve_1", approveFieldPermissions
        );
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("processKey", processKey);
        payload.put("name", name);
        payload.put("category", "GENERAL");
        payload.put("graph", graph);
        payload.put("formSchema", formSchema);
        payload.put("fieldPermissions", fieldPermissions);
        return payload;
    }

    private static ExtNotice waitUntilNoticeExists(
            ExtNoticeMapper noticeMapper,
            long tenantId,
            String bizUrl,
            String titleKeyword
    ) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5000L;
        while (System.currentTimeMillis() < deadline) {
            List<ExtNotice> matched = TenantContextHolder.runWithTenant(tenantId, () -> noticeMapper.selectList(
                    com.baomidou.mybatisplus.core.toolkit.Wrappers.<ExtNotice>lambdaQuery()
                            .eq(ExtNotice::getTenantId, tenantId)
                            .eq(ExtNotice::getBizUrl, bizUrl)
            ));
            if (matched != null) {
                for (ExtNotice item : matched) {
                    if (item.getTitle() != null && item.getTitle().contains(titleKeyword)) {
                        return item;
                    }
                }
            }
            Thread.sleep(40L);
        }
        return null;
    }

    private static Map<String, Object> buildSampleDraftPayload() {
        Map<String, Object> startNode = new LinkedHashMap<>();
        startNode.put("nodeId", "start");
        startNode.put("nodeName", "发起申请");
        startNode.put("nodeType", "START");

        Map<String, Object> approveNode = new LinkedHashMap<>();
        approveNode.put("nodeId", "approve_1");
        approveNode.put("nodeName", "负责人审批");
        approveNode.put("nodeType", "USER_TASK");
        approveNode.put("signType", "SINGLE");
        approveNode.put("assigneeConfig", Map.of("type", "USERS", "values", List.of("9941")));

        Map<String, Object> endNode = new LinkedHashMap<>();
        endNode.put("nodeId", "end");
        endNode.put("nodeName", "审批通过");
        endNode.put("nodeType", "END");
        endNode.put("endStatus", "APPROVED");

        Map<String, Object> graph = Map.of(
                "nodes", List.of(startNode, approveNode, endNode),
                "edges", List.of(
                        Map.of("edgeId", "e1", "sourceNodeId", "start", "targetNodeId", "approve_1"),
                        Map.of("edgeId", "e2", "sourceNodeId", "approve_1", "targetNodeId", "end")
                )
        );
        Map<String, Object> formSchema = Map.of(
                "fields", List.of(
                        Map.of("type", "input", "modelKey", "reason", "label", "申请事由"),
                        Map.of("type", "textarea", "modelKey", "secretNote", "label", "隐私备注"),
                        Map.of("type", "file-upload", "modelKey", "proofFile", "label", "证明附件")
                )
        );
        Map<String, Object> fieldPermissions = Map.of(
                "start", Map.of("reason", "EDITABLE", "secretNote", "EDITABLE", "proofFile", "EDITABLE"),
                "approve_1", Map.of("reason", "READONLY", "secretNote", "HIDDEN", "proofFile", "READONLY")
        );
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("processKey", "it_demo_flow");
        payload.put("name", "端到端测试流程");
        payload.put("category", "GENERAL");
        payload.put("graph", graph);
        payload.put("formSchema", formSchema);
        payload.put("fieldPermissions", fieldPermissions);
        return payload;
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
                        "--ateng.solid.ext.workflow.enabled=" + enabled,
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
}
