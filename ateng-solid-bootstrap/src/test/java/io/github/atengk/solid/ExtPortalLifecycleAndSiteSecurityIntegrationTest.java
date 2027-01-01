package io.github.atengk.solid;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.boot.storage.properties.StorageProperties;
import io.github.atengk.boot.web.captcha.template.CaptchaTemplate;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.audit.AuditDiffCommand;
import io.github.atengk.solid.common.spi.audit.AuditDiffService;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.portal.guard.ExtPortalProdFailFastGuard;
import io.github.atengk.solid.ext.portal.properties.SolidExtPortalProperties;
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
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 企业官网与多租户 CMS 内容门户扩展（{@code ext-portal}）T1 垂直切片单体全链路集成测试：
 * 覆盖单开关零装配、H2 MySQL/PostgreSQL 双库 Flyway {@code 300} 12 表与 37 条菜单种子、
 * 默认站 {@code 0} 开箱可访、非平台租户懒初始化、单体登录态防串染、授信代理主机名提取、
 * 实时租户可用性与套餐双门控、主域名防误删原子切换、两级导航树、禁裸 SVG 图片上传、强 {@code ETag}/{@code 304}、
 * 字段级变更审计弱联动及生产启动 Fail-Fast 守卫。
 *
 * @author Ateng
 * @since 2026-12-31
 */
class ExtPortalLifecycleAndSiteSecurityIntegrationTest {

    private static final List<Long> ALL_PORTAL_MENU_IDS = List.of(
            70000L,
            70100L, 70101L, 70102L, 70103L, 70104L,
            70200L, 70201L, 70202L, 70203L, 70204L, 70205L, 70206L,
            70300L, 70301L, 70302L, 70303L, 70304L, 70305L, 70306L,
            70400L, 70401L, 70402L, 70403L, 70404L, 70405L,
            70500L, 70501L, 70502L, 70503L, 70504L,
            70600L, 70601L, 70602L, 70603L, 70604L, 70605L
    );

    @AfterEach
    void clearContexts() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
    }

    @Test
    @DisplayName("默认关闭态（enabled=false）下零装配、零建表、零菜单种子且公开与管理接口均返回 404")
    void shouldStayCompletelyAbsentWhenDisabled() throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_portal_off_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, false, false, false)) {
            assertThat(ctx.getBeansOfType(SolidExtensionDescriptor.class).values())
                    .extracting(SolidExtensionDescriptor::getExtensionId)
                    .doesNotContain("portal");
            assertThat(ctx.getBeansOfType(FlywayModuleRegistration.class))
                    .doesNotContainKey("extPortalFlywayRegistration");
            assertThat(ctx.containsBean("portalSiteAdminController")).isFalse();
            assertThat(ctx.containsBean("portalMediaAdminController")).isFalse();
            assertThat(ctx.containsBean("portalPublicBootstrapController")).isFalse();

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN "
                            + "('ext_portal_site', 'ext_portal_site_domain', 'ext_portal_entry', 'flyway_schema_history_ext_portal')",
                    Integer.class
            );
            Integer menuSeedCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 70000 AND 70999",
                    Integer.class
            );
            assertThat(tableCount).isZero();
            assertThat(menuSeedCount).isZero();

            MockMvc mockMvc = Spec4TestFixtures.buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String token = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);
            mockMvc.perform(get("/admin/ext/portal/site").header("satoken-admin", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(404));
            // 关闭态下未注册 @Anonymous 映射：匿名访问由 Sa-Token 全局守卫返回 401，持有效管理员会话访问返回 404
            mockMvc.perform(get("/portal/bootstrap"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(401));
            mockMvc.perform(get("/portal/bootstrap").header("satoken-admin", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(404));
        }
    }

    @ParameterizedTest(name = "enabled=true 双库模式：{0}")
    @ValueSource(strings = {"MySQL", "PostgreSQL"})
    @DisplayName("开启态完成双库 12 表迁移、37 条种子、站点/域名/导航管理、禁裸 SVG 与强 ETag/304 引导闭环")
    void shouldExecuteSiteDomainNavAndBootstrapLifecycleInDualDialects(String mode) throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_portal_" + mode.toLowerCase() + "_" + System.nanoTime()
                + ";MODE=" + mode + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, true, false, true)) {
            // 1. 验证扩展描述符（套餐门控）与 12 表 + 37 条全量非平台独占菜单种子
            SolidExtensionDescriptor descriptor = ctx.getBeansOfType(SolidExtensionDescriptor.class).values().stream()
                    .filter(item -> "portal".equals(item.getExtensionId()))
                    .findFirst()
                    .orElseThrow();
            assertThat(descriptor.isTenantPackageGated()).isTrue();
            assertThat(descriptor.exposeBeforeLogin()).isFalse();

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN ("
                            + "'ext_portal_site','ext_portal_site_i18n','ext_portal_site_domain','ext_portal_nav',"
                            + "'ext_portal_page_block','ext_portal_page_block_i18n','ext_portal_category',"
                            + "'ext_portal_entry','ext_portal_entry_i18n','ext_portal_download',"
                            + "'ext_portal_lead','ext_portal_lead_log')",
                    Integer.class
            );
            Integer menuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 70000 AND 70605 AND platform_only = 0",
                    Integer.class
            );
            assertThat(tableCount).isEqualTo(12);
            assertThat(menuCount).isEqualTo(37);

            MockMvc mockMvc = Spec4TestFixtures.buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String token = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);
            RecordingAuditDiffService auditRecorder = ctx.getBean(RecordingAuditDiffService.class);

            // 2. 单租户零配置直接访问 /portal/bootstrap 返回 200、强 ETag，带 If-None-Match 命中返回 304
            MvcResult bootRes = mockMvc.perform(get("/portal/bootstrap"))
                    .andExpect(status().isOk())
                    .andExpect(header().exists(HttpHeaders.ETAG))
                    .andExpect(header().string(HttpHeaders.VARY, org.hamcrest.Matchers.containsString("X-Portal-Host")))
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.siteCode").value("000000"))
                    .andExpect(jsonPath("$.data.currentLocale").value("zh-CN"))
                    .andReturn();
            String firstEtag = bootRes.getResponse().getHeader(HttpHeaders.ETAG);
            assertThat(firstEtag).isNotBlank();

            mockMvc.perform(get("/portal/bootstrap").header(HttpHeaders.IF_NONE_MATCH, firstEtag))
                    .andExpect(status().isNotModified());

            // 3. 更新站点配置并校验 AuditDiff 弱联动、站点版本号递增与 ETag 立即变化
            Map<String, Object> siteUpdate = Map.of(
                    "status", 1,
                    "defaultLocale", "zh-CN",
                    "enabledLocales", List.of("zh-CN", "en-US"),
                    "themePrimaryColor", "#2563EB",
                    "defaultColorMode", "light",
                    "icpNumber", "蜀ICP备2026001234号-1",
                    "icpUrl", "https://beian.miit.gov.cn",
                    "translations", List.of(
                            Map.of("localeCode", "zh-CN", "siteName", "Ateng Solid 官网"),
                            Map.of("localeCode", "en-US", "siteName", "Ateng Solid Portal")
                    )
            );
            mockMvc.perform(put("/admin/ext/portal/site")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(siteUpdate)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.siteVersion").value(2));
            assertThat(auditRecorder.recordedBizTypes()).contains("PORTAL_SITE");

            MvcResult bootAfterUpdate = mockMvc.perform(get("/portal/bootstrap").param("locale", "en-US"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.siteName").value("Ateng Solid Portal"))
                    .andReturn();
            assertThat(bootAfterUpdate.getResponse().getHeader(HttpHeaders.ETAG)).isNotEqualTo(firstEtag);

            // 4. 域名绑定、主域名切换与存在他域禁删主域名不变量（131006）
            MvcResult dom1Res = mockMvc.perform(post("/admin/ext/portal/domains")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("domain", "www.solid-demo.test"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.primary").value(true))
                    .andReturn();
            String dom1Id = mapper.readTree(dom1Res.getResponse().getContentAsString()).path("data").path("id").asText();

            MvcResult dom2Res = mockMvc.perform(post("/admin/ext/portal/domains")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("domain", "portal.solid-demo.test"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.primary").value(false))
                    .andReturn();
            String dom2Id = mapper.readTree(dom2Res.getResponse().getContentAsString()).path("data").path("id").asText();

            // 存在第二条域名时直接删除当前主域名必须返回 131006
            mockMvc.perform(delete("/admin/ext/portal/domains/" + dom1Id).header("satoken-admin", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131006));

            // 切换第二条为主域名后再删第一条成功，且权威主域名同步更新
            mockMvc.perform(put("/admin/ext/portal/domains/" + dom2Id + "/primary").header("satoken-admin", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.primary").value(true));
            mockMvc.perform(delete("/admin/ext/portal/domains/" + dom1Id).header("satoken-admin", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            assertThat(auditRecorder.recordedBizTypes()).contains("PORTAL_DOMAIN");

            // 5. 导航两级树、非法 javascript: 拦截（131022）、含子节点禁删（131023）
            mockMvc.perform(post("/admin/ext/portal/navs")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "position", "HEADER",
                                    "titleI18n", Map.of("zh-CN", "恶意脚本"),
                                    "linkType", "EXTERNAL",
                                    "linkUrl", "javascript:alert(1)"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131022));

            MvcResult parentNavRes = mockMvc.perform(post("/admin/ext/portal/navs")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "position", "HEADER",
                                    "titleI18n", Map.of("zh-CN", "产品中心", "en-US", "Products"),
                                    "linkType", "GROUP",
                                    "sort", 10
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            String parentNavId = mapper.readTree(parentNavRes.getResponse().getContentAsString()).path("data").path("id").asText();

            MvcResult childNavRes = mockMvc.perform(post("/admin/ext/portal/navs")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "position", "HEADER",
                                    "parentId", Long.parseLong(parentNavId),
                                    "titleI18n", Map.of("zh-CN", "统一内核"),
                                    "linkType", "INTERNAL",
                                    "linkUrl", "/products/kernel",
                                    "sort", 1
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            String childNavId = mapper.readTree(childNavRes.getResponse().getContentAsString()).path("data").path("id").asText();

            // 超 2 级与含子节点删父均被拦截返回 131023
            mockMvc.perform(post("/admin/ext/portal/navs")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "position", "HEADER",
                                    "parentId", Long.parseLong(childNavId),
                                    "titleI18n", Map.of("zh-CN", "三级非法"),
                                    "linkType", "INTERNAL",
                                    "linkUrl", "/products/level3"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131023));
            mockMvc.perform(delete("/admin/ext/portal/navs/" + parentNavId).header("satoken-admin", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131023));

            // 6. 公开图片上传严禁裸 SVG（131020）
            MockMultipartFile svgFile = new MockMultipartFile(
                    "file",
                    "xss.svg",
                    "image/svg+xml",
                    "<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>".getBytes(StandardCharsets.UTF_8)
            );
            mockMvc.perform(multipart("/admin/ext/portal/media/upload")
                            .file(svgFile)
                            .param("folder", "site")
                            .header("satoken-admin", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131020));
        }
    }

    @Test
    @DisplayName("多租户模式下验证懒初始化、单体登录态零串染、授信代理优先级、实时停用与套餐摘除双门控及未知域名 404")
    void shouldEnforceMultiTenantIsolationAndDualRealTimeGuards() throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_portal_mt_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, true, true, false)) {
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
                    9001L, "含门户套餐", 1001L, "yunsheng", "云杉工业云",
                    9101L, "租户管理员", "tenant_admin", 9201L, "ysadmin", "云杉管理员", "Ateng@Test2026",
                    ALL_PORTAL_MENU_IDS
            ));

            MockMvc mockMvc = Spec4TestFixtures.buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String superToken = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);
            String tenantAToken = Spec4TestFixtures.loginAndGetToken(mockMvc, mapper, "yunsheng", "ysadmin", "Ateng@Test2026");

            // 1. 租户 A 首次访问后台站点配置自动懒初始化独立站点，并绑定独立域名
            mockMvc.perform(get("/admin/ext/portal/site").header("satoken-admin", tenantAToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.tenantId").value("1001"))
                    .andExpect(jsonPath("$.data.siteCode").value("yunsheng"));

            mockMvc.perform(post("/admin/ext/portal/domains")
                            .header("satoken-admin", tenantAToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("domain", "portal.yunsheng.test"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            // 2. 携带平台超管 satoken-admin 访问租户 A 域名时，绝不被管理员登录态串染至租户 0
            mockMvc.perform(get("/portal/bootstrap")
                            .header("satoken-admin", superToken)
                            .header("X-Portal-Host", "portal.yunsheng.test"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.siteCode").value("yunsheng"))
                    .andExpect(jsonPath("$.data.primaryDomain").value("portal.yunsheng.test"));

            // 3. 非授信公网直连（非回环 IP）伪造 X-Portal-Host 必须被物理忽略，仅信原生 Host 返回未知域名 131001
            mockMvc.perform(get("/portal/bootstrap")
                            .with(req -> {
                                req.setRemoteAddr("203.0.113.5");
                                return req;
                            })
                            .header("Host", "unknown.outside.test")
                            .header("X-Portal-Host", "portal.yunsheng.test"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131001));

            // 4. 显式传入站点未启用的语种返回 131004
            mockMvc.perform(get("/portal/bootstrap")
                            .header("X-Portal-Host", "portal.yunsheng.test")
                            .param("locale", "ja-JP"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131004));

            // 5. 摘除租户 A 套餐内的 portal 菜单后实时返回 131003（绝不回落平台默认站 0）
            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            jdbc.update("DELETE FROM sys_tenant_package_menu WHERE package_id = 9001 AND menu_id BETWEEN 70000 AND 70999");
            mockMvc.perform(get("/portal/bootstrap").header("X-Portal-Host", "portal.yunsheng.test"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131003));

            // 恢复套餐后停用租户 A 并驱逐状态缓存，实时拦截返回 131003
            jdbc.update("INSERT INTO sys_tenant_package_menu (id, package_id, menu_id) VALUES (900170100, 9001, 70100)");
            SysTenantMapper tenantMapper = ctx.getBean(SysTenantMapper.class);
            SysTenant disabledTenant = tenantMapper.selectById(1001L);
            disabledTenant.setStatus(CommonStatusEnum.DISABLED.getCode());
            tenantMapper.updateById(disabledTenant);
            ctx.getBean(TenantStatusCache.class).evict(1001L);

            mockMvc.perform(get("/portal/bootstrap").header("X-Portal-Host", "portal.yunsheng.test"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(131003));
        }
    }

    @Test
    @DisplayName("ExtPortalProdFailFastGuard 生产环境准确拦截 4 类违规配置")
    void shouldEnforceProdFailFastGuardRules() {
        MockEnvironment prodEnv = new MockEnvironment().withProperty("spring.profiles.active", "prod");
        prodEnv.setActiveProfiles("prod");
        DefaultListableBeanFactory emptyFactory = new DefaultListableBeanFactory();

        SolidTenantProperties multiTenant = new SolidTenantProperties();
        multiTenant.setEnabled(true);
        StorageProperties localStorage = new StorageProperties();
        localStorage.setType("local");
        CaptchaTemplate mockCaptcha = mock(CaptchaTemplate.class);

        // 1. 禁止 allow-local-test-domains=true
        SolidExtPortalProperties props1 = new SolidExtPortalProperties();
        props1.setEnabled(true);
        props1.setAllowLocalTestDomains(true);
        ExtPortalProdFailFastGuard guard1 = new ExtPortalProdFailFastGuard(
                props1, prodEnv, emptyFactory, providerOf(null), providerOf(localStorage), providerOf(mockCaptcha)
        );
        assertThatThrownBy(guard1::validate).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("allow-local-test-domains");

        // 2. 多租户开启但缺少 StringRedisTemplate
        SolidExtPortalProperties props2 = new SolidExtPortalProperties();
        props2.setEnabled(true);
        ExtPortalProdFailFastGuard guard2 = new ExtPortalProdFailFastGuard(
                props2, prodEnv, emptyFactory, providerOf(multiTenant), providerOf(localStorage), providerOf(mockCaptcha)
        );
        assertThatThrownBy(guard2::validate).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("StringRedisTemplate");

        // 3. public-base-url 与 local 存储并存或非 HTTPS
        SolidExtPortalProperties props3 = new SolidExtPortalProperties();
        props3.setEnabled(true);
        props3.setPublicBaseUrl("https://cdn.example.com");
        ExtPortalProdFailFastGuard guard3 = new ExtPortalProdFailFastGuard(
                props3, prodEnv, emptyFactory, providerOf(null), providerOf(localStorage), providerOf(mockCaptcha)
        );
        assertThatThrownBy(guard3::validate).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("local");

        // 4. 开启留资验证码但缺少 CaptchaTemplate
        SolidExtPortalProperties props4 = new SolidExtPortalProperties();
        props4.setEnabled(true);
        ExtPortalProdFailFastGuard guard4 = new ExtPortalProdFailFastGuard(
                props4, prodEnv, emptyFactory, providerOf(null), providerOf(localStorage), providerOf(null)
        );
        assertThatThrownBy(guard4::validate).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("CaptchaTemplate");

        // 5. 合规单租户生产配置通过
        ExtPortalProdFailFastGuard validGuard = new ExtPortalProdFailFastGuard(
                props4, prodEnv, emptyFactory, providerOf(null), providerOf(localStorage), providerOf(mockCaptcha)
        );
        assertThatCode(validGuard::validate).doesNotThrowAnyException();
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T instance) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(instance);
        return provider;
    }

    private static ConfigurableApplicationContext startContext(
            String dbUrl,
            boolean portalEnabled,
            boolean tenantEnabled,
            boolean withAuditRecorder
    ) {
        SpringApplicationBuilder builder = new SpringApplicationBuilder(SolidApplication.class);
        if (withAuditRecorder) {
            builder.sources(AuditRecorderConfig.class);
        }
        return builder
                .run(
                        "--spring.profiles.active=test",
                        "--server.port=0",
                        "--spring.main.banner-mode=off",
                        "--spring.datasource.url=" + dbUrl,
                        "--ateng.solid.init.super-admin-password=Ateng@Test2026",
                        "--ateng.solid.auth.captcha-enabled=false",
                        "--ateng.solid.tenant.enabled=" + tenantEnabled,
                        "--ateng.boot.mybatis-plus.tenant.enabled=" + tenantEnabled,
                        "--ateng.solid.ext.portal.enabled=" + portalEnabled,
                        "--ateng.solid.ext.portal.allow-site-code-fallback=true",
                        "--ateng.solid.ext.portal.allow-local-test-domains=true"
                );
    }

    @Configuration(proxyBeanMethods = false)
    static class AuditRecorderConfig {

        @Bean
        @Primary
        RecordingAuditDiffService recordingAuditDiffService() {
            return new RecordingAuditDiffService();
        }
    }

    static class RecordingAuditDiffService implements AuditDiffService {

        private final List<String> bizTypes = new CopyOnWriteArrayList<>();

        @Override
        public boolean isEnabled() {
            return true;
        }

        @Override
        public void record(AuditDiffCommand command) {
            if (command != null && command.bizType() != null) {
                bizTypes.add(command.bizType());
            }
        }

        @Override
        public void recordObjectDiff(
                String bizType,
                String bizName,
                String bizId,
                String bizLabel,
                OperateTypeEnum operateType,
                Object before,
                Object after,
                Map<String, Object> extra
        ) {
            if (bizType != null) {
                bizTypes.add(bizType);
            }
        }

        List<String> recordedBizTypes() {
            return bizTypes;
        }
    }
}
