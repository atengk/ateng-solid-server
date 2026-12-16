package io.github.atengk.solid;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.boot.mybatisplus.handler.EncryptTypeHandler;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.ext.taskcenter.enums.ExtTaskCenterResultCode;
import io.github.atengk.solid.system.entity.SysDept;
import io.github.atengk.solid.system.entity.SysTenant;
import io.github.atengk.solid.system.entity.SysUser;
import io.github.atengk.solid.system.mapper.SysDeptMapper;
import io.github.atengk.solid.system.mapper.SysRoleMapper;
import io.github.atengk.solid.system.mapper.SysRoleMenuMapper;
import io.github.atengk.solid.system.mapper.SysTenantMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMenuMapper;
import io.github.atengk.solid.system.mapper.SysUserMapper;
import io.github.atengk.solid.system.mapper.SysUserRoleMapper;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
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

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 工单 {@code #241} 全链路端到端集成测试：验证零跨扩展依赖的 {@code sys_user_export} 与
 * {@code sys_user_import} 在启用 {@code ext-task-center} 与真实 {@code LocalDriver} 下：
 * ① 平台超管切观察租户导出时 {@code B65} + {@code @DataScope} 正确导出目标租户脱敏用户（不查空）；
 * ② 空文件零写库拒止、混合成功/失败多批 {@code PARTIAL_COMMIT}、生成无批注流式《纠错清单.xlsx》与预览 PII 掩码；
 * ③ 租户配额中途截断与禁重跑 {@code 119008} 闭环。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class SysUserAsyncTaskIntegrationTest {

    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";
    private static final String TENANT_HEADER = "X-Tenant-Id";
    private static final String TEST_CRYPTO_KEY = "ateng-solid-test-deterministic-key-32b";
    private static final List<String> IMPORT_HEADERS = List.of(
            "用户账号", "用户昵称", "归属部门", "岗位编码", "角色编码", "手机号码", "电子邮箱", "性别", "状态"
    );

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
    @DisplayName("super_admin 切观察租户导出应透传 B65 导出真实用户；大导入完成空表拦截、PARTIAL_COMMIT、纠错清单与配额截断")
    void shouldVerifySuperAdminObservedTenantExportAndPartialCommitImportEndToEnd() throws Exception {
        String dbUrl = "jdbc:h2:mem:sys_user_async_task_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, storageTempDir)) {
            Spec4TestFixtures.TenantMappers mappers = new Spec4TestFixtures.TenantMappers(
                    ctx.getBean(SysTenantPackageMapper.class),
                    ctx.getBean(SysTenantPackageMenuMapper.class),
                    ctx.getBean(SysTenantMapper.class),
                    ctx.getBean(SysRoleMapper.class),
                    ctx.getBean(SysRoleMenuMapper.class),
                    ctx.getBean(SysUserMapper.class),
                    ctx.getBean(SysUserRoleMapper.class)
            );
            // 创建观察租户 9950 并持 1 名用户与部门“研发一部”
            Spec4TestFixtures.seedTenantWithUser(
                    mappers,
                    new Spec4TestFixtures.TenantSeed(
                            9951L, "用户任务演示套餐", 9950L, "T9950", "目标观察租户",
                            9952L, "租户管理员", "t_mgr_9950", 9953L,
                            "observed_u1", "观察用户一", "Ateng@9950",
                            List.of(1000L, 1100L, 1101L, 1105L, 1106L, 2000L, 58000L, 58001L, 58002L)
                    )
            );
            SysDeptMapper deptMapper = ctx.getBean(SysDeptMapper.class);
            TenantContextHolder.runWithTenant(9950L, () -> {
                SysDept dept = new SysDept();
                dept.setId(9955L);
                dept.setTenantId(9950L);
                dept.setParentId(0L);
                dept.setAncestors("0");
                dept.setDeptName("研发一部");
                dept.setSort(1);
                dept.setStatus(CommonStatusEnum.NORMAL.getCode());
                deptMapper.insert(dept);
            });

            MockMvc mockMvc = buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            StorageOperations storage = ctx.getBean(StorageOperations.class);
            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);

            // 1. 平台超管登录，并切 X-Tenant-Id = 9950 发起 sys_user_export，验证 B65 + @DataScope 导出真实用户
            String superAdminToken = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);
            String exportRes = mockMvc.perform(post("/admin/ext/task-center/my/tasks")
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .header(TENANT_HEADER, "9950")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "taskCode", "sys_user_export",
                                    "params", Map.of("phone", "13800138000", "deptId", 9955L)
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            long exportTaskId = Long.parseLong(mapper.readTree(exportRes).path("data").path("taskId").asText());

            JsonNode exportDetail = waitForTerminalStatus(mockMvc, mapper, superAdminToken, "9950", exportTaskId);
            assertThat(exportDetail.path("status").asText()).isEqualTo("SUCCESS");
            assertThat(exportDetail.path("paramsDisplay").path("deptName").asText()).isEqualTo("研发一部");
            assertThat(exportDetail.path("paramsDisplay").toString()).doesNotContain("13800138000");

            // 再提交一次不带 deptId 过滤的全量观察租户导出，确认 B65 透传后可导出 observed_u1（绝不查空）
            String fullExportRes = mockMvc.perform(post("/admin/ext/task-center/my/tasks")
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .header(TENANT_HEADER, "9950")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("taskCode", "sys_user_export"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            long fullExportTaskId = Long.parseLong(mapper.readTree(fullExportRes).path("data").path("taskId").asText());

            JsonNode fullExportDetail = waitForTerminalStatus(
                    mockMvc, mapper, superAdminToken, "9950", fullExportTaskId
            );
            assertThat(fullExportDetail.path("status").asText()).isEqualTo("SUCCESS");
            assertThat(fullExportDetail.path("successCount").asLong()).isGreaterThanOrEqualTo(1L);

            String artifactKey = jdbc.queryForObject(
                    "SELECT artifact_object_key FROM ext_async_task WHERE id = ?", String.class, fullExportTaskId
            );
            try (InputStream in = storage.download(artifactKey);
                 Workbook wb = WorkbookFactory.create(in)) {
                Sheet sheet = wb.getSheetAt(0);
                assertThat(sheet.getRow(1).getCell(1).getStringCellValue()).isEqualTo("observed_u1");
            }

            // 2. 租户管理员登录，上传空数据 .xlsx -> 0 写库失败
            String tenantAdminToken = Spec4TestFixtures.loginAndGetToken(
                    mockMvc, mapper, "T9950", "observed_u1", "Ateng@9950"
            );
            byte[] emptyRowsExcel = buildImportWorkbook(List.of());
            long emptyTaskId = uploadAndSubmitImport(
                    mockMvc, mapper, tenantAdminToken, "empty_users.xlsx", emptyRowsExcel
            );
            JsonNode emptyDetail = waitForTerminalStatus(
                    mockMvc, mapper, tenantAdminToken, "9950", emptyTaskId
            );
            assertThat(emptyDetail.path("status").asText()).isEqualTo("FAILED");

            // 3. 混合合法与非法多行上传 -> PARTIAL_SUCCESS、写库成功、下载解析流式纠错清单（0批注）、写库重跑返回 119008
            byte[] mixedExcel = buildImportWorkbook(List.of(
                    List.of("u_imp_ok1", "导一", "研发一部", "", "", "13800138111", "ok1@example.com", "男", "正常"),
                    List.of("u_bad_tel", "坏号", "研发一部", "", "", "bad_phone_999", "badmail", "男", "正常"),
                    List.of("u_imp_ok2", "导二", "研发一部", "", "", "13800138222", "ok2@example.com", "女", "停用")
            ));
            long mixedTaskId = uploadAndSubmitImport(
                    mockMvc, mapper, tenantAdminToken, "mixed_users.xlsx", mixedExcel
            );
            JsonNode mixedDetail = waitForTerminalStatus(
                    mockMvc, mapper, tenantAdminToken, "9950", mixedTaskId
            );
            assertThat(mixedDetail.path("status").asText()).isEqualTo("PARTIAL_SUCCESS");
            assertThat(mixedDetail.path("successCount").asLong()).isEqualTo(2L);
            assertThat(mixedDetail.path("failCount").asLong()).isEqualTo(1L);
            assertThat(mixedDetail.path("canRerun").asBoolean()).isFalse();
            assertThat(mixedDetail.path("resultSummary").toString()).doesNotContain("bad_phone_999");

            String errorArtifactKey = jdbc.queryForObject(
                    "SELECT artifact_object_key FROM ext_async_task WHERE id = ?", String.class, mixedTaskId
            );
            try (InputStream errIn = storage.download(errorArtifactKey);
                 Workbook errWb = WorkbookFactory.create(errIn)) {
                Sheet errSheet = errWb.getSheetAt(0);
                assertThat(errSheet.getCellComments().keySet().stream()
                        .filter(addr -> addr.getRow() > 0)
                        .toList()).isEmpty();
                assertThat(errSheet.getLastRowNum()).isEqualTo(1);
            }

            // 写库导入严禁重跑
            mockMvc.perform(post("/admin/ext/task-center/my/tasks/" + mixedTaskId + "/rerun")
                            .header(ADMIN_TOKEN_HEADER, tenantAdminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtTaskCenterResultCode.TASK_RERUN_FORBIDDEN.getCode()));

            // 4. 租户配额中途不足截断验证：当前 3 人，设上限 5（仅剩 2 名额），导入 4 人 -> 截断前 2 人落库，余 2 人报“租户账号配额已满”
            SysTenantMapper tenantMapper = ctx.getBean(SysTenantMapper.class);
            tenantMapper.update(null, Wrappers.<SysTenant>lambdaUpdate()
                    .eq(SysTenant::getId, 9950L)
                    .set(SysTenant::getAccountCount, 5));

            byte[] quotaExcel = buildImportWorkbook(List.of(
                    List.of("u_q_1", "配额一", "研发一部", "", "", "13800138301", "", "男", "正常"),
                    List.of("u_q_2", "配额二", "研发一部", "", "", "13800138302", "", "男", "正常"),
                    List.of("u_q_3", "配额三", "研发一部", "", "", "13800138303", "", "男", "正常"),
                    List.of("u_q_4", "配额四", "研发一部", "", "", "13800138304", "", "男", "正常")
            ));
            long quotaTaskId = uploadAndSubmitImport(
                    mockMvc, mapper, tenantAdminToken, "quota_users.xlsx", quotaExcel
            );
            JsonNode quotaDetail = waitForTerminalStatus(
                    mockMvc, mapper, tenantAdminToken, "9950", quotaTaskId
            );
            assertThat(quotaDetail.path("status").asText()).isEqualTo("PARTIAL_SUCCESS");
            assertThat(quotaDetail.path("successCount").asLong()).isEqualTo(2L);
            assertThat(quotaDetail.path("failCount").asLong()).isEqualTo(2L);
            assertThat(quotaDetail.path("resultSummary").toString()).contains("租户账号配额已满");
        }
    }

    private static long uploadAndSubmitImport(
            MockMvc mockMvc,
            ObjectMapper mapper,
            String token,
            String filename,
            byte[] fileBytes
    ) throws Exception {
        String initRes = mockMvc.perform(post("/admin/ext/task-center/my/upload/init")
                        .header(ADMIN_TOKEN_HEADER, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "taskCode", "sys_user_import",
                                "originalName", filename,
                                "fileSize", fileBytes.length
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String uploadToken = mapper.readTree(initRes).path("data").path("uploadToken").asText();

        mockMvc.perform(put("/admin/ext/task-center/my/upload/proxy/" + uploadToken + "/1")
                        .header(ADMIN_TOKEN_HEADER, token)
                        .contentType(MediaType.APPLICATION_OCTET_STREAM)
                        .content(fileBytes))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        String createRes = mockMvc.perform(post("/admin/ext/task-center/my/tasks")
                        .header(ADMIN_TOKEN_HEADER, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "taskCode", "sys_user_import",
                                "uploadToken", uploadToken
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return Long.parseLong(mapper.readTree(createRes).path("data").path("taskId").asText());
    }

    private static JsonNode waitForTerminalStatus(
            MockMvc mockMvc,
            ObjectMapper mapper,
            String token,
            String tenantHeader,
            long taskId
    ) throws Exception {
        long deadline = System.currentTimeMillis() + 10_000L;
        String lastStatus = "";
        while (System.currentTimeMillis() < deadline) {
            MvcResult res = mockMvc.perform(get("/admin/ext/task-center/my/tasks/" + taskId)
                            .header(ADMIN_TOKEN_HEADER, token)
                            .header(TENANT_HEADER, tenantHeader))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            JsonNode data = mapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data");
            lastStatus = data.path("status").asText();
            if ("SUCCESS".equals(lastStatus)
                    || "PARTIAL_SUCCESS".equals(lastStatus)
                    || "FAILED".equals(lastStatus)
                    || "CANCELLED".equals(lastStatus)) {
                return data;
            }
            Thread.sleep(50L);
        }
        throw new AssertionError("等待任务终态超时: taskId=" + taskId + ", lastStatus=" + lastStatus);
    }

    private static byte[] buildImportWorkbook(List<List<String>> rows) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("用户导入");
            Row headRow = sheet.createRow(0);
            for (int c = 0; c < IMPORT_HEADERS.size(); c++) {
                headRow.createCell(c).setCellValue(IMPORT_HEADERS.get(c));
            }
            for (int r = 0; r < rows.size(); r++) {
                Row dataRow = sheet.createRow(r + 1);
                List<String> values = rows.get(r);
                for (int c = 0; c < values.size(); c++) {
                    dataRow.createCell(c).setCellValue(values.get(c));
                }
            }
            wb.write(out);
            return out.toByteArray();
        }
    }

    private static ConfigurableApplicationContext startContext(String dbUrl, Path storageDir) {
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
                        "--ateng.solid.ext.task-center.enabled=true",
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
