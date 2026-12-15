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
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.workflow.api.result.ExtWorkflowResultCode;
import io.github.atengk.solid.ext.workflow.autoconfigure.ExtWorkflowAutoConfiguration;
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

import static org.assertj.core.api.Assertions.assertThat;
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
                            + "('ext_wf_process_def', 'ext_wf_instance', 'ext_wf_attachment', 'flyway_schema_history_ext_workflow')",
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
                            + "'ext_wf_cc_record', 'ext_wf_attachment', 'flyway_schema_history_ext_workflow')",
                    Integer.class
            );
            Integer menuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 59000 AND 59401 AND platform_only = 0",
                    Integer.class
            );
            assertThat(tableCount).isEqualTo(9);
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
