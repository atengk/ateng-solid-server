package io.github.atengk.solid;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.spi.TenantIgnoreTableProvider;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.web.handler.GlobalExceptionHandler;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.common.spi.i18n.NoopSolidI18nTranslator;
import io.github.atengk.solid.common.spi.i18n.SolidI18nTranslator;
import io.github.atengk.solid.ext.i18n.entity.ExtI18nMessage;
import io.github.atengk.solid.ext.i18n.enums.ExtI18nResultCode;
import io.github.atengk.solid.ext.i18n.mapper.ExtI18nMessageMapper;
import io.github.atengk.solid.system.entity.SysTenant;
import io.github.atengk.solid.system.mapper.SysRoleMapper;
import io.github.atengk.solid.system.mapper.SysRoleMenuMapper;
import io.github.atengk.solid.system.mapper.SysTenantMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMenuMapper;
import io.github.atengk.solid.system.mapper.SysUserMapper;
import io.github.atengk.solid.system.mapper.SysUserRoleMapper;
import io.github.atengk.solid.system.support.TenantStatusCache;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code ext-i18n} 默认关闭零装配、H2 MySQL/PostgreSQL 双库 Flyway {@code 240} 迁移与基线种子、
 * 语种 7 端点治理、公开强 {@code ETag}/{@code 304} 协议及读侧翻译/缓存零污染端到端集成测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class ExtI18nLifecycleAndPublicProtocolIntegrationTest {

    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";
    private static final String HEADER_X_LOCALE = "X-Locale";
    private static final String HEADER_X_I18N_LOCALE = "X-I18n-Locale";
    private static final String EXPECTED_VARY = "Accept-Language, X-Locale, satoken-admin, X-Tenant-Id";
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

    @Test
    @DisplayName("默认关闭态下零建表、零菜单种子、默认 Noop 翻译口且公开/管理端点不可达")
    void shouldStayInactiveWhenDisabled() throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_i18n_off_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, false, false)) {
            assertThat(ctx.getBeansOfType(SolidExtensionDescriptor.class).values())
                    .extracting(SolidExtensionDescriptor::getExtensionId)
                    .doesNotContain("i18n");
            assertThat(ctx.getBeansOfType(FlywayModuleRegistration.class))
                    .doesNotContainKey("extI18nFlywayRegistration");
            assertThat(ctx.getBean(SolidI18nTranslator.class)).isInstanceOf(NoopSolidI18nTranslator.class);

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN "
                            + "('ext_i18n_language','ext_i18n_message','flyway_schema_history_ext_i18n')",
                    Integer.class
            );
            Integer menuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 64000 AND 64009",
                    Integer.class
            );
            assertThat(tableCount).isZero();
            assertThat(menuCount).isZero();

            MockMvc mockMvc = Spec4TestFixtures.buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            mockMvc.perform(get("/public/ext/i18n/languages"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(401));
            String token = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);
            mockMvc.perform(get("/public/ext/i18n/languages").header(ADMIN_TOKEN_HEADER, token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(404));
            mockMvc.perform(get("/admin/auth/login-config"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.loginExtensions[?(@.extensionId == 'i18n')]").isEmpty());
        }
    }

    @ParameterizedTest(name = "enabled=true 双库模式：{0}")
    @ValueSource(strings = {"MySQL", "PostgreSQL"})
    @DisplayName("启用态双库 Flyway 240 迁移、语种 7 端点、公开强 ETag/304 及读侧动态翻译全闭环")
    void shouldMigrateAndVerifyFullProtocolAcrossDualDialects(String mode) throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_i18n_" + mode + "_" + System.nanoTime()
                + ";MODE=" + mode + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, true, true)) {
            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            MockMvc mockMvc = Spec4TestFixtures.buildMockMvc(ctx);

            // 1. 核验双库迁移表无 deleted 列、租户忽略表注册及确定性种子
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN "
                            + "('ext_i18n_language','ext_i18n_message','flyway_schema_history_ext_i18n')",
                    Integer.class
            );
            Integer deletedCols = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE LOWER(TABLE_NAME) IN "
                            + "('ext_i18n_language','ext_i18n_message') AND LOWER(COLUMN_NAME) = 'deleted'",
                    Integer.class
            );
            Integer menuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 64000 AND 64009",
                    Integer.class
            );
            Integer langManagePlatformOnly = jdbc.queryForObject(
                    "SELECT platform_only FROM sys_menu WHERE id = 64002",
                    Integer.class
            );
            Integer seedMessageCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM ext_i18n_message WHERE tenant_id = 0",
                    Integer.class
            );
            assertThat(tableCount).isEqualTo(3);
            assertThat(deletedCols).isZero();
            assertThat(menuCount).isEqualTo(10);
            assertThat(langManagePlatformOnly).isEqualTo(1);
            assertThat(seedMessageCount).isGreaterThanOrEqualTo(130);

            Set<String> ignoredTables = new HashSet<>();
            for (TenantIgnoreTableProvider provider : ctx.getBeansOfType(TenantIgnoreTableProvider.class).values()) {
                ignoredTables.addAll(provider.getIgnoreTables());
            }
            assertThat(ignoredTables).contains("ext_i18n_language").doesNotContain("ext_i18n_message");

            // 2. 登录超管并初始化业务租户 200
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
                    200L, "多语言套餐", 200L, "i18ncorp", "多语言企业",
                    2001L, "租户管理员", "i18n_admin",
                    2001L, "i18nuser", "多语言用户", "Ateng@I18n2026", ALL_I18N_MENUS
            ));
            String tenantToken = Spec4TestFixtures.loginAndGetToken(mockMvc, mapper, "i18ncorp", "i18nuser", "Ateng@I18n2026");

            // 3. 语种 7 端点生命周期与平台排他写权保护
            mockMvc.perform(get("/admin/ext/i18n/languages")
                            .header(ADMIN_TOKEN_HEADER, superAdminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.length()").value(2));

            MvcResult createRes = mockMvc.perform(post("/admin/ext/i18n/languages")
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "localeCode", "ja_jp",
                                    "displayName", "日本語",
                                    "englishName", "Japanese",
                                    "sort", 3
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            long jaId = mapper.readTree(createRes.getResponse().getContentAsString()).path("data").asLong();

            mockMvc.perform(put("/admin/ext/i18n/languages/{id}", jaId)
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "displayName", "日本語（JP）",
                                    "englishName", "Japanese",
                                    "sort", 4
                            ))))
                    .andExpect(status().isOk());

            mockMvc.perform(put("/admin/ext/i18n/languages/{id}/status", jaId)
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("status", 1))))
                    .andExpect(status().isOk());

            mockMvc.perform(put("/admin/ext/i18n/languages/{id}/default", jaId)
                            .header(ADMIN_TOKEN_HEADER, superAdminToken))
                    .andExpect(jsonPath("$.code").value(ExtI18nResultCode.DISABLED_LANGUAGE_CANNOT_BE_DEFAULT.getCode()));

            mockMvc.perform(put("/admin/ext/i18n/languages/{id}/status", 64101L)
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("status", 1))))
                    .andExpect(jsonPath("$.code").value(ExtI18nResultCode.DEFAULT_LANGUAGE_PROTECTED.getCode()));

            mockMvc.perform(delete("/admin/ext/i18n/languages/{id}", 64102L)
                            .header(ADMIN_TOKEN_HEADER, superAdminToken))
                    .andExpect(jsonPath("$.code").value(ExtI18nResultCode.LANGUAGE_IN_USE.getCode()));

            // 跨租户观察态拦截语种写操作
            mockMvc.perform(post("/admin/ext/i18n/languages")
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .header(SolidConstants.TENANT_HEADER_NAME, "200")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("localeCode", "ko-KR", "displayName", "한국어"))))
                    .andExpect(jsonPath("$.code").value(ExtI18nResultCode.PLATFORM_LANGUAGE_ONLY.getCode()));

            // 无引用物理删除后同名重建零冲突
            mockMvc.perform(delete("/admin/ext/i18n/languages/{id}", jaId)
                            .header(ADMIN_TOKEN_HEADER, superAdminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            mockMvc.perform(post("/admin/ext/i18n/languages")
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("localeCode", "ja-JP", "displayName", "日本語"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            // 4. 公开 2 端点回退协商、匿名防伪造头、仅下发 UI、强 ETag/304 与响应头
            mockMvc.perform(get("/public/ext/i18n/languages").param("lang", "en-GB"))
                    .andExpect(status().isOk())
                    .andExpect(header().string(HEADER_X_I18N_LOCALE, "en-US"))
                    .andExpect(jsonPath("$.data.resolvedLocale").value("en-US"));

            MvcResult anonBundleRes = mockMvc.perform(get("/public/ext/i18n/bundle")
                            .param("lang", "en-US")
                            .header(SolidConstants.TENANT_HEADER_NAME, "200"))
                    .andExpect(status().isOk())
                    .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "private, no-cache"))
                    .andExpect(header().string(HttpHeaders.VARY, EXPECTED_VARY))
                    .andExpect(header().string(HEADER_X_I18N_LOCALE, "en-US"))
                    .andExpect(jsonPath("$.data.tenantId").value(0))
                    .andExpect(jsonPath("$.data.messages['ui.login.title']").value("Sign In"))
                    .andExpect(jsonPath("$.data.messages['error.400']").doesNotExist())
                    .andExpect(jsonPath("$.data.messages['menu.1000.title']").doesNotExist())
                    .andExpect(jsonPath("$.data.messages['dict.sys_user_gender.0']").doesNotExist())
                    .andExpect(jsonPath("$.data.messages['enum.CommonStatusEnum.NORMAL']").doesNotExist())
                    .andReturn();
            String platformEtag = anonBundleRes.getResponse().getHeader(HttpHeaders.ETAG);
            assertThat(platformEtag).startsWith("\"v1-").endsWith("\"");

            mockMvc.perform(get("/public/ext/i18n/bundle")
                            .param("lang", "en-US")
                            .header(HttpHeaders.IF_NONE_MATCH, platformEtag))
                    .andExpect(status().isNotModified())
                    .andExpect(header().string(HttpHeaders.ETAG, platformEtag))
                    .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "private, no-cache"))
                    .andExpect(header().string(HttpHeaders.VARY, EXPECTED_VARY))
                    .andExpect(header().string(HEADER_X_I18N_LOCALE, "en-US"));

            // 写入租户 200 UI 覆写，验证登录态合并、观察态预览与停用租户退回基线 0
            ExtI18nMessageMapper messageMapper = ctx.getBean(ExtI18nMessageMapper.class);
            ExtI18nMessage overrideMsg = new ExtI18nMessage();
            overrideMsg.setTenantId(200L);
            overrideMsg.setLocaleCode("en-US");
            overrideMsg.setCategory("UI");
            overrideMsg.setMessageKey("ui.login.title");
            overrideMsg.setMessageValue("Acme Sign In");
            overrideMsg.setStatus(CommonStatusEnum.NORMAL.getCode());
            TenantContextHolder.runWithTenant(200L, () -> messageMapper.insert(overrideMsg));

            mockMvc.perform(get("/public/ext/i18n/bundle")
                            .param("lang", "en-US")
                            .header(ADMIN_TOKEN_HEADER, tenantToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.tenantId").value(200))
                    .andExpect(jsonPath("$.data.messages['ui.login.title']").value("Acme Sign In"));

            mockMvc.perform(get("/public/ext/i18n/bundle")
                            .param("lang", "en-US")
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .header(SolidConstants.TENANT_HEADER_NAME, "200"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.tenantId").value(200))
                    .andExpect(jsonPath("$.data.messages['ui.login.title']").value("Acme Sign In"));

            SysTenantMapper tenantMapper = ctx.getBean(SysTenantMapper.class);
            SysTenant tenant = tenantMapper.selectById(200L);
            tenant.setStatus(CommonStatusEnum.DISABLED.getCode());
            tenantMapper.updateById(tenant);
            ctx.getBean(TenantStatusCache.class).evict(200L);
            mockMvc.perform(get("/public/ext/i18n/bundle")
                            .param("lang", "en-US")
                            .header(ADMIN_TOKEN_HEADER, tenantToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.tenantId").value(0))
                    .andExpect(jsonPath("$.data.messages['ui.login.title']").value("Sign In"));

            // 5. 端到端验真：英文菜单、字典零污染缓存、枚举热刷新与错码动态翻译保留显式自定义文案
            mockMvc.perform(get("/admin/auth/routes")
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .header(HEADER_X_LOCALE, "en-US"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data[0].title").value("Organization & Access"));

            mockMvc.perform(get("/admin/system/dict/data/type/sys_user_gender")
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .header(HEADER_X_LOCALE, "en-US"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data[0].dictLabel").value("Male"));
            mockMvc.perform(get("/admin/system/dict/data/type/sys_user_gender")
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .header(HEADER_X_LOCALE, "zh-CN"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data[0].dictLabel").value("男"));

            jdbc.update("UPDATE ext_i18n_message SET message_value = 'Active' WHERE id = 64330");
            mockMvc.perform(post("/admin/ext/i18n/cache/refresh")
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .param("localeCode", "en-US"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            MvcResult enumRes = mockMvc.perform(get("/admin/system/enums/commonStatus")
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .header(HEADER_X_LOCALE, "en-US"))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode enumOptions = mapper.readTree(enumRes.getResponse().getContentAsString()).path("data");
            assertThat(enumOptions.toString()).contains("Active");

            mockMvc.perform(get("/admin/ext/i18n/languages/{id}", 999999L)
                            .header(ADMIN_TOKEN_HEADER, superAdminToken)
                            .header(HEADER_X_LOCALE, "en-US"))
                    .andExpect(jsonPath("$.code").value(ExtI18nResultCode.LANGUAGE_NOT_FOUND.getCode()))
                    .andExpect(jsonPath("$.msg").value("Target language does not exist"));

            GlobalExceptionHandler exceptionHandler = ctx.getBean(GlobalExceptionHandler.class);
            BusinessException customEx = new BusinessException(CommonResultCode.BAD_REQUEST, "动态自定义文案-9527");
            assertThat(customEx.isCustomMessage()).isTrue();
            Locale previousLocale = LocaleContextHolder.getLocale();
            try {
                LocaleContextHolder.setLocale(Locale.US);
                assertThat(exceptionHandler.handleBusinessException(customEx).getMsg()).isEqualTo("动态自定义文案-9527");
                assertThat(exceptionHandler.handleBusinessException(new BusinessException(ExtI18nResultCode.LANGUAGE_NOT_FOUND)).getMsg())
                        .isEqualTo("Target language does not exist");
            } finally {
                LocaleContextHolder.setLocale(previousLocale);
            }
        }
    }

    private static ConfigurableApplicationContext startContext(String dbUrl, boolean i18nEnabled, boolean tenantEnabled) {
        return new SpringApplicationBuilder(SolidApplication.class)
                .run(
                        "--spring.profiles.active=test",
                        "--server.port=0",
                        "--spring.main.banner-mode=off",
                        "--spring.datasource.url=" + dbUrl,
                        "--spring.datasource.driver-class-name=org.h2.Driver",
                        "--spring.datasource.username=sa",
                        "--spring.datasource.password=",
                        "--spring.flyway.enabled=true",
                        "--ateng.solid.init.enabled=true",
                        "--ateng.solid.init.super-admin-password=Ateng@Test2026",
                        "--ateng.solid.auth.captcha-enabled=false",
                        "--ateng.solid.tenant.enabled=" + tenantEnabled,
                        "--ateng.boot.mybatis-plus.tenant.enabled=" + tenantEnabled,
                        "--ateng.solid.ext.i18n.enabled=" + i18nEnabled
                );
    }
}
