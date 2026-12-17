package io.github.atengk.solid;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.excel.enums.HeaderValidationStrategy;
import io.github.atengk.boot.excel.model.ExcelReadResult;
import io.github.atengk.boot.excel.util.ExcelUtil;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.i18n.enums.ExtI18nResultCode;
import io.github.atengk.solid.ext.i18n.excel.I18nMessageExcelRow;
import io.github.atengk.solid.system.mapper.SysRoleMapper;
import io.github.atengk.solid.system.mapper.SysRoleMenuMapper;
import io.github.atengk.solid.system.mapper.SysTenantMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMenuMapper;
import io.github.atengk.solid.system.mapper.SysUserMapper;
import io.github.atengk.solid.system.mapper.SysUserRoleMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code ext-i18n} 词条双视角治理与 JSON/Excel 原子导入导出 12 端点端到端集成测试
 * （覆盖 H2 MySQL 与 PostgreSQL 双模式、跨租户观察态、行内补译/还原基线及标红批注反馈鉴权）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class ExtI18nMessageGovernanceAndTransferIntegrationTest {

    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";
    private static final List<Long> ALL_I18N_MENUS = List.of(
            64000L, 64001L, 64002L, 64003L, 64004L, 64005L, 64006L, 64007L, 64008L, 64009L
    );

    @AfterEach
    void clearContexts() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
    }

    @ParameterizedTest(name = "mode={0}")
    @ValueSource(strings = {"MySQL", "PostgreSQL"})
    @DisplayName("MySQL 与 PostgreSQL 双模式下验证词条治理与导入导出全部 12 个端点")
    void shouldVerifyAll12MessageGovernanceAndTransferEndpoints(String dbMode) throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_i18n_msg_" + dbMode.toLowerCase() + "_" + System.nanoTime()
                + ";MODE=" + dbMode + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl)) {
            MockMvc mockMvc = MockMvcBuilders.webAppContextSetup((WebApplicationContext) ctx).build();
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);

            // 1. 登录超管并初始化业务租户 200 与 201
            String superAdminToken = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);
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
                    200L, "多语言套餐A", 200L, "i18ncorp", "多语言企业A",
                    2001L, "租户管理员A", "i18n_admin_a",
                    2001L, "i18nuser", "多语言用户A", "Ateng@I18n2026", ALL_I18N_MENUS
            ));
            Spec4TestFixtures.seedTenantWithUser(mappers, new Spec4TestFixtures.TenantSeed(
                    201L, "多语言套餐B", 201L, "i18ncorp2", "多语言企业B",
                    2002L, "租户管理员B", "i18n_admin_b",
                    2002L, "i18nuser2", "多语言用户B", "Ateng@I18n2026", ALL_I18N_MENUS
            ));
            String tenant200Token = Spec4TestFixtures.loginAndGetToken(mockMvc, mapper, "i18ncorp", "i18nuser", "Ateng@I18n2026");
            String tenant201Token = Spec4TestFixtures.loginAndGetToken(mockMvc, mapper, "i18ncorp2", "i18nuser2", "Ateng@I18n2026");

            // 2. 平台视角增删改查、键格式/分类前缀/重复键防线，及缺失摘要筛查与行内补译
            mockMvc.perform(post("/admin/ext/i18n/messages")
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "localeCode", "zh-CN",
                                    "category", "UI",
                                    "messageKey", "__proto__.pollute",
                                    "messageValue", "Bad"
                            ))))
                    .andExpect(jsonPath("$.code").value(ExtI18nResultCode.INVALID_MESSAGE_KEY.getCode()));

            mockMvc.perform(post("/admin/ext/i18n/messages")
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "localeCode", "zh-CN",
                                    "category", "UI",
                                    "messageKey", "error.forbiddenPrefix",
                                    "messageValue", "Bad"
                            ))))
                    .andExpect(jsonPath("$.code").value(ExtI18nResultCode.CATEGORY_PREFIX_MISMATCH.getCode()));

            mockMvc.perform(post("/admin/ext/i18n/messages")
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "localeCode", "en-US",
                                    "category", "UI",
                                    "messageKey", "ui.login.title",
                                    "messageValue", "Duplicate"
                            ))))
                    .andExpect(jsonPath("$.code").value(ExtI18nResultCode.MESSAGE_ALREADY_EXISTS.getCode()));

            long zhCustomUiId = createMessageAndGetId(mockMvc, mapper, superAdminToken,
                    "zh-CN", "UI", "ui.custom.welcome", "欢迎使用");
            createMessageAndGetId(mockMvc, mapper, superAdminToken,
                    "zh-CN", "ERROR", "error.999001", "自定义业务异常");

            // 更新并查询单条详情 GET /{id} + PUT /{id}
            mockMvc.perform(put("/admin/ext/i18n/messages/{id}", zhCustomUiId)
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "messageValue", "欢迎使用多语言中心",
                                    "status", 0,
                                    "remark", "基线修订"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            mockMvc.perform(get("/admin/ext/i18n/messages/{id}", zhCustomUiId)
                            .header(ADMIN_TOKEN_HEADER, superAdminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.messageKey").value("ui.custom.welcome"))
                    .andExpect(jsonPath("$.data.messageValue").value("欢迎使用多语言中心"));

            // 缺失摘要统计 GET /missing-summary 与缺失分页 GET /page?missingOnly=true
            MvcResult summaryBefore = mockMvc.perform(get("/admin/ext/i18n/messages/missing-summary")
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .param("targetLocale", "en-US")
                            .param("baseLocale", "zh-CN"))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode summaryBeforeNode = mapper.readTree(summaryBefore.getResponse().getContentAsString()).path("data");
            long missingBefore = summaryBeforeNode.path("totalMissing").asLong();
            long uiMissingBefore = summaryBeforeNode.path("byCategory").path("UI").asLong();
            assertThat(missingBefore).isGreaterThanOrEqualTo(2L);
            assertThat(uiMissingBefore).isGreaterThanOrEqualTo(1L);
            assertThat(summaryBeforeNode.path("byCategory").path("ERROR").asLong()).isGreaterThanOrEqualTo(1L);

            mockMvc.perform(get("/admin/ext/i18n/messages/page")
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .param("targetLocale", "en-US")
                            .param("baseLocale", "zh-CN")
                            .param("missingOnly", "true")
                            .param("keyword", "ui.custom.welcome"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.records.length()").value(1))
                    .andExpect(jsonPath("$.data.records[0].source").value("PLATFORM"))
                    .andExpect(jsonPath("$.data.records[0].missing").value(true))
                    .andExpect(jsonPath("$.data.records[0].baselineValue").value("欢迎使用多语言中心"));

            // 平台行内补译 ui.custom.welcome 后缺失数递减
            mockMvc.perform(put("/admin/ext/i18n/messages/upsert")
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "localeCode", "en-US",
                                    "category", "UI",
                                    "messageKey", "ui.custom.welcome",
                                    "messageValue", "Welcome to i18n"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            mockMvc.perform(get("/admin/ext/i18n/messages/missing-summary")
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .param("targetLocale", "en-US")
                            .param("baseLocale", "zh-CN"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.totalMissing").value(missingBefore - 1))
                    .andExpect(jsonPath("$.data.byCategory.UI").value(uiMissingBefore - 1));

            // 3. 普通租户 200 与超管观察态（X-Tenant-Id: 200）严禁改/删平台基线（125012）
            mockMvc.perform(put("/admin/ext/i18n/messages/{id}", 64500L)
                            .header(ADMIN_TOKEN_HEADER, tenant200Token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("messageValue", "Hack"))))
                    .andExpect(jsonPath("$.code").value(ExtI18nResultCode.PLATFORM_MESSAGE_PROTECTED.getCode()));

            mockMvc.perform(delete("/admin/ext/i18n/messages/{ids}", "64500")
                            .header(ADMIN_TOKEN_HEADER, tenant200Token))
                    .andExpect(jsonPath("$.code").value(ExtI18nResultCode.PLATFORM_MESSAGE_PROTECTED.getCode()));

            mockMvc.perform(put("/admin/ext/i18n/messages/{id}", 64500L)
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .header(SolidConstants.TENANT_HEADER_NAME, "200")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("messageValue", "Observing Hack"))))
                    .andExpect(jsonPath("$.code").value(ExtI18nResultCode.PLATFORM_MESSAGE_PROTECTED.getCode()));

            mockMvc.perform(delete("/admin/ext/i18n/messages/{ids}", "64500")
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .header(SolidConstants.TENANT_HEADER_NAME, "200"))
                    .andExpect(jsonPath("$.code").value(ExtI18nResultCode.PLATFORM_MESSAGE_PROTECTED.getCode()));

            // 4. 租户覆写 -> 幂等 Upsert -> 物理删还原基线 -> 再次覆写零冲突 -> TENANT_ONLY 全闭环
            long overrideId1 = upsertAndGetId(mockMvc, mapper, tenant200Token,
                    "en-US", "UI", "ui.login.title", "Corp 200 Sign In");
            long overrideIdAgain = upsertAndGetId(mockMvc, mapper, tenant200Token,
                    "en-US", "UI", "ui.login.title", "Corp 200 Login V2");
            assertThat(overrideIdAgain).isEqualTo(overrideId1);

            mockMvc.perform(get("/admin/ext/i18n/messages/page")
                            .header(ADMIN_TOKEN_HEADER, tenant200Token)
                            .param("targetLocale", "en-US")
                            .param("baseLocale", "zh-CN")
                            .param("source", "OVERRIDE")
                            .param("keyword", "ui.login.title"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.records.length()").value(1))
                    .andExpect(jsonPath("$.data.records[0].source").value("OVERRIDE"))
                    .andExpect(jsonPath("$.data.records[0].platformValue").value("Sign In"))
                    .andExpect(jsonPath("$.data.records[0].overrideValue").value("Corp 200 Login V2"))
                    .andExpect(jsonPath("$.data.records[0].effectiveValue").value("Corp 200 Login V2"))
                    .andExpect(jsonPath("$.data.records[0].canRestoreBaseline").value(true));

            // 验证公开 UI 语包即时生效且租户 201 不受污染
            mockMvc.perform(get("/public/ext/i18n/bundle")
                            .header(ADMIN_TOKEN_HEADER, tenant200Token)
                            .param("lang", "en-US"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.messages['ui.login.title']").value("Corp 200 Login V2"));
            mockMvc.perform(get("/public/ext/i18n/bundle")
                            .header(ADMIN_TOKEN_HEADER, tenant201Token)
                            .param("lang", "en-US"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.messages['ui.login.title']").value("Sign In"));

            // 物理删除还原平台基线
            mockMvc.perform(delete("/admin/ext/i18n/messages/{ids}", String.valueOf(overrideId1))
                            .header(ADMIN_TOKEN_HEADER, tenant200Token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            mockMvc.perform(get("/admin/ext/i18n/messages/page")
                            .header(ADMIN_TOKEN_HEADER, tenant200Token)
                            .param("targetLocale", "en-US")
                            .param("baseLocale", "zh-CN")
                            .param("keyword", "ui.login.title"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.records[0].source").value("PLATFORM"))
                    .andExpect(jsonPath("$.data.records[0].effectiveValue").value("Sign In"))
                    .andExpect(jsonPath("$.data.records[0].canRestoreBaseline").value(false));

            // 还原后再次覆写零唯一索引冲突
            long overrideId2 = upsertAndGetId(mockMvc, mapper, tenant200Token,
                    "en-US", "UI", "ui.login.title", "Corp 200 Login V3");
            assertThat(overrideId2).isNotEqualTo(overrideId1);

            // TENANT_ONLY 专属词条不可标记还原基线，可直接物理删除
            long tenantOnlyId = createMessageAndGetId(mockMvc, mapper, tenant200Token,
                    "en-US", "UI", "ui.corp.badge", "VIP Tenant");
            mockMvc.perform(get("/admin/ext/i18n/messages/page")
                            .header(ADMIN_TOKEN_HEADER, tenant200Token)
                            .param("targetLocale", "en-US")
                            .param("baseLocale", "zh-CN")
                            .param("source", "TENANT_ONLY")
                            .param("keyword", "ui.corp.badge"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.records.length()").value(1))
                    .andExpect(jsonPath("$.data.records[0].source").value("TENANT_ONLY"))
                    .andExpect(jsonPath("$.data.records[0].canRestoreBaseline").value(false));
            mockMvc.perform(delete("/admin/ext/i18n/messages/{ids}", String.valueOf(tenantOnlyId))
                            .header(ADMIN_TOKEN_HEADER, tenant200Token))
                    .andExpect(status().isOk());

            // 5. POST /import/json（application/json 原子拒错 + multipart .json SKIP）与 GET /export/json
            mockMvc.perform(post("/admin/ext/i18n/messages/import/json")
                            .header(ADMIN_TOKEN_HEADER, tenant200Token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "localeCode", "en-US",
                                    "category", "UI",
                                    "conflictStrategy", "OVERWRITE",
                                    "rawJson", "{\"ui.atomic.shouldNotSave\":\"No\",\"ui.badNum\":123,\"__proto__\":{\"p\":\"x\"}}"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.successCount").value(0))
                    .andExpect(jsonPath("$.data.failCount").value(2));

            mockMvc.perform(get("/admin/ext/i18n/messages/page")
                            .header(ADMIN_TOKEN_HEADER, tenant200Token)
                            .param("targetLocale", "en-US")
                            .param("baseLocale", "zh-CN")
                            .param("keyword", "ui.atomic.shouldNotSave"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.records.length()").value(0));

            mockMvc.perform(post("/admin/ext/i18n/messages/import/json")
                            .header(ADMIN_TOKEN_HEADER, tenant200Token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "localeCode", "en-US",
                                    "category", "UI",
                                    "conflictStrategy", "OVERWRITE",
                                    "payload", Map.of("ui", Map.of("portal", Map.of("banner", "Cloud Workspace", "footer", "Powered")))
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.successCount").value(2))
                    .andExpect(jsonPath("$.data.createdCount").value(2))
                    .andExpect(jsonPath("$.data.failCount").value(0));

            MockMultipartFile jsonFile = new MockMultipartFile(
                    "file",
                    "en-us-patch.json",
                    MediaType.APPLICATION_JSON_VALUE,
                    "{\"ui.portal.banner\":\"Ignored\",\"ui.portal.subbanner\":\"Extra\"}".getBytes(StandardCharsets.UTF_8)
            );
            mockMvc.perform(multipart("/admin/ext/i18n/messages/import/json")
                            .file(jsonFile)
                            .param("localeCode", "en-US")
                            .param("category", "UI")
                            .param("conflictStrategy", "SKIP")
                            .header(ADMIN_TOKEN_HEADER, tenant200Token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.totalCount").value(2))
                    .andExpect(jsonPath("$.data.createdCount").value(1))
                    .andExpect(jsonPath("$.data.skippedCount").value(1))
                    .andExpect(jsonPath("$.data.failCount").value(0));

            MvcResult exportNestedRes = mockMvc.perform(get("/admin/ext/i18n/messages/export/json")
                            .header(ADMIN_TOKEN_HEADER, tenant200Token)
                            .param("localeCode", "en-US")
                            .param("category", "UI")
                            .param("format", "NESTED")
                            .param("scope", "OVERRIDE_ONLY"))
                    .andExpect(status().isOk())
                    .andReturn();
            assertThat(exportNestedRes.getResponse().getContentType()).contains("application/json");
            String jsonDisposition = exportNestedRes.getResponse().getHeader(HttpHeaders.CONTENT_DISPOSITION);
            assertThat(jsonDisposition).contains(".json").doesNotContain(".xlsx");
            JsonNode nestedExport = mapper.readTree(exportNestedRes.getResponse().getContentAsByteArray());
            assertThat(nestedExport.path("ui").path("login").path("title").asText()).isEqualTo("Corp 200 Login V3");
            assertThat(nestedExport.path("ui").path("portal").path("banner").asText()).isEqualTo("Cloud Workspace");
            assertThat(nestedExport.path("ui").path("login").has("subtitle")).isFalse();

            MvcResult exportFlatRes = mockMvc.perform(get("/admin/ext/i18n/messages/export/json")
                            .header(ADMIN_TOKEN_HEADER, tenant200Token)
                            .param("localeCode", "en-US")
                            .param("category", "UI")
                            .param("format", "FLAT")
                            .param("scope", "EFFECTIVE"))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode flatExport = mapper.readTree(exportFlatRes.getResponse().getContentAsByteArray());
            assertThat(flatExport.path("ui.login.title").asText()).isEqualTo("Corp 200 Login V3");
            assertThat(flatExport.path("ui.login.subtitle").asText()).isEqualTo("Enterprise Multi-Tenant Admin Console");

            // 6. GET /export/excel（ALL 与 MISSING_TEMPLATE）、POST /import/excel 与 GET /import/feedback/{token}
            MvcResult exportAllExcelRes = mockMvc.perform(get("/admin/ext/i18n/messages/export/excel")
                            .header(ADMIN_TOKEN_HEADER, tenant200Token)
                            .param("targetLocale", "en-US")
                            .param("baseLocale", "zh-CN")
                            .param("category", "UI")
                            .param("mode", "ALL"))
                    .andExpect(status().isOk())
                    .andReturn();
            assertThat(exportAllExcelRes.getResponse().getHeader(HttpHeaders.CONTENT_DISPOSITION)).contains(".xlsx");
            ExcelReadResult<I18nMessageExcelRow> exportedAll = ExcelUtil.readWithResult(
                    new ByteArrayInputStream(exportAllExcelRes.getResponse().getContentAsByteArray()),
                    I18nMessageExcelRow.class,
                    HeaderValidationStrategy.LOOSE,
                    500,
                    5000
            );
            assertThat(exportedAll.getData()).anySatisfy(row -> {
                assertThat(row.getMessageKey()).isEqualTo("ui.login.title");
                assertThat(row.getMessageValue()).isEqualTo("Corp 200 Login V3");
            });

            MvcResult exportMissingExcelRes = mockMvc.perform(get("/admin/ext/i18n/messages/export/excel")
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .param("targetLocale", "en-US")
                            .param("baseLocale", "zh-CN")
                            .param("mode", "MISSING_TEMPLATE")
                            .param("keyword", "error.999001"))
                    .andExpect(status().isOk())
                    .andReturn();
            ExcelReadResult<I18nMessageExcelRow> missingTemplate = ExcelUtil.readWithResult(
                    new ByteArrayInputStream(exportMissingExcelRes.getResponse().getContentAsByteArray()),
                    I18nMessageExcelRow.class,
                    HeaderValidationStrategy.LOOSE,
                    500,
                    5000
            );
            assertThat(missingTemplate.getData()).singleElement().satisfies(row -> {
                assertThat(row.getMessageKey()).isEqualTo("error.999001");
                assertThat(row.getBaselineValue()).isEqualTo("自定义业务异常");
                assertThat(row.getMessageValue()).isNullOrEmpty();
            });

            // 含错误行的 Excel 上传：零入库并返回 feedbackToken -> 本人 200 下载 / 跨租户 403 / 不存在 404
            byte[] badExcelBytes = writeExcelBytes(List.of(
                    I18nMessageExcelRow.builder()
                            .localeCode("en-US")
                            .category("UI")
                            .messageKey("ui.excel.rollbackTest")
                            .messageValue("Should Not Persist")
                            .statusLabel("正常")
                            .build(),
                    I18nMessageExcelRow.builder()
                            .localeCode("en-US")
                            .category("UI")
                            .messageKey("error.wrongNamespace")
                            .messageValue("Invalid Prefix")
                            .statusLabel("正常")
                            .build()
            ));
            MvcResult badExcelImportRes = mockMvc.perform(multipart("/admin/ext/i18n/messages/import/excel")
                            .file(new MockMultipartFile("file", "bad-batch.xlsx",
                                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", badExcelBytes))
                            .param("conflictStrategy", "OVERWRITE")
                            .header(ADMIN_TOKEN_HEADER, tenant200Token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.totalCount").value(2))
                    .andExpect(jsonPath("$.data.successCount").value(0))
                    .andExpect(jsonPath("$.data.failCount").value(1))
                    .andExpect(jsonPath("$.data.feedbackToken").isNotEmpty())
                    .andReturn();
            String feedbackToken = mapper.readTree(badExcelImportRes.getResponse().getContentAsString())
                    .path("data").path("feedbackToken").asText();

            mockMvc.perform(get("/admin/ext/i18n/messages/page")
                            .header(ADMIN_TOKEN_HEADER, tenant200Token)
                            .param("targetLocale", "en-US")
                            .param("baseLocale", "zh-CN")
                            .param("keyword", "ui.excel.rollbackTest"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.records.length()").value(0));

            MvcResult feedbackDownloadRes = mockMvc.perform(get("/admin/ext/i18n/messages/import/feedback/{token}", feedbackToken)
                            .header(ADMIN_TOKEN_HEADER, tenant200Token))
                    .andExpect(status().isOk())
                    .andReturn();
            assertThat(feedbackDownloadRes.getResponse().getHeader(HttpHeaders.CONTENT_DISPOSITION)).contains(".xlsx");
            ExcelReadResult<I18nMessageExcelRow> feedbackParsed = ExcelUtil.readWithResult(
                    new ByteArrayInputStream(feedbackDownloadRes.getResponse().getContentAsByteArray()),
                    I18nMessageExcelRow.class,
                    HeaderValidationStrategy.LOOSE,
                    500,
                    5000
            );
            assertThat(feedbackParsed.getData()).hasSize(2);

            mockMvc.perform(get("/admin/ext/i18n/messages/import/feedback/{token}", feedbackToken)
                            .header(ADMIN_TOKEN_HEADER, tenant201Token))
                    .andExpect(jsonPath("$.code").value(CommonResultCode.FORBIDDEN.getCode()));

            mockMvc.perform(get("/admin/ext/i18n/messages/import/feedback/{token}", "0123456789abcdef0123456789abcdef")
                            .header(ADMIN_TOKEN_HEADER, tenant200Token))
                    .andExpect(jsonPath("$.code").value(CommonResultCode.NOT_FOUND.getCode()));

            // 合法 Excel 整批导入并验证双视角合并视图可见
            byte[] goodExcelBytes = writeExcelBytes(List.of(
                    I18nMessageExcelRow.builder()
                            .localeCode("en-US")
                            .category("UI")
                            .messageKey("ui.excel.imported")
                            .messageValue("Excel Imported Text")
                            .statusLabel("正常")
                            .remark("from excel")
                            .build(),
                    I18nMessageExcelRow.builder()
                            .localeCode("en-US")
                            .category("ERROR")
                            .messageKey("error.999001")
                            .messageValue("Custom Biz Error 999001")
                            .statusLabel("正常")
                            .build()
            ));
            mockMvc.perform(multipart("/admin/ext/i18n/messages/import/excel")
                            .file(new MockMultipartFile("file", "good-batch.xlsx",
                                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", goodExcelBytes))
                            .param("conflictStrategy", "OVERWRITE")
                            .header(ADMIN_TOKEN_HEADER, tenant200Token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.totalCount").value(2))
                    .andExpect(jsonPath("$.data.successCount").value(2))
                    .andExpect(jsonPath("$.data.createdCount").value(2))
                    .andExpect(jsonPath("$.data.failCount").value(0));

            mockMvc.perform(get("/admin/ext/i18n/messages/page")
                            .header(ADMIN_TOKEN_HEADER, tenant200Token)
                            .param("targetLocale", "en-US")
                            .param("baseLocale", "zh-CN")
                            .param("keyword", "ui.excel.imported"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.records.length()").value(1))
                    .andExpect(jsonPath("$.data.records[0].effectiveValue").value("Excel Imported Text"));
        }
    }

    private static long createMessageAndGetId(
            MockMvc mockMvc,
            ObjectMapper mapper,
            String token,
            String localeCode,
            String category,
            String messageKey,
            String messageValue
    ) throws Exception {
        MvcResult res = mockMvc.perform(post("/admin/ext/i18n/messages")
                        .header(ADMIN_TOKEN_HEADER, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "localeCode", localeCode,
                                "category", category,
                                "messageKey", messageKey,
                                "messageValue", messageValue
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        return mapper.readTree(res.getResponse().getContentAsString()).path("data").asLong();
    }

    private static long upsertAndGetId(
            MockMvc mockMvc,
            ObjectMapper mapper,
            String token,
            String localeCode,
            String category,
            String messageKey,
            String messageValue
    ) throws Exception {
        MvcResult res = mockMvc.perform(put("/admin/ext/i18n/messages/upsert")
                        .header(ADMIN_TOKEN_HEADER, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "localeCode", localeCode,
                                "category", category,
                                "messageKey", messageKey,
                                "messageValue", messageValue
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        return mapper.readTree(res.getResponse().getContentAsString()).path("data").asLong();
    }

    private static byte[] writeExcelBytes(List<I18nMessageExcelRow> rows) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ExcelUtil.export(out, "词条导入", rows, I18nMessageExcelRow.class);
        return out.toByteArray();
    }

    private static ConfigurableApplicationContext startContext(String dbUrl) {
        return new SpringApplicationBuilder(SolidApplication.class)
                .profiles("test")
                .properties(
                        "server.port=0",
                        "spring.datasource.url=" + dbUrl,
                        "spring.datasource.driver-class-name=org.h2.Driver",
                        "spring.datasource.username=sa",
                        "spring.datasource.password=",
                        "spring.flyway.enabled=true",
                        "ateng.solid.init.enabled=true",
                        "ateng.solid.init.super-admin-password=Ateng@Test2026",
                        "ateng.solid.auth.captcha-enabled=false",
                        "ateng.solid.tenant.enabled=true",
                        "ateng.boot.mybatis-plus.tenant.enabled=true",
                        "ateng.solid.ext.i18n.enabled=true"
                )
                .run();
    }
}
