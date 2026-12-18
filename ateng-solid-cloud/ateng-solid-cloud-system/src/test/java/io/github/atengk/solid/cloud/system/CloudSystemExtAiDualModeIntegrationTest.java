package io.github.atengk.solid.cloud.system;

import cn.dev33.satoken.same.SaSameUtil;
import cn.dev33.satoken.stp.StpLogic;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.spi.TenantIgnoreTableProvider;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.satoken.model.LoginUser;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.cloud.system.facade.RemoteExtensionDubboFacade;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.common.spi.ai.SolidAiService;
import io.github.atengk.solid.common.spi.document.SolidDocumentService;
import io.github.atengk.solid.ext.ai.autoconfigure.ExtAiAutoConfiguration;
import io.github.atengk.solid.system.api.dto.ExtensionDescriptorDTO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.web.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证 {@code ateng-solid-cloud-system} 对 {@code ext-ai} 扩展的配置围栏声明一致性、
 * {@code enabled=false} / {@code enabled=true} 双态装配（含仅开 AI 时通过布尔 OR 联动激活共享文档底座）
 * 以及 {@code Same-Token} / 登录态 / 租户透传防线行为。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class CloudSystemExtAiDualModeIntegrationTest {

    private static final String SAME_TOKEN_HEADER = "SA-SAME-TOKEN";
    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @Test
    @DisplayName("Cloud 系统壳 YAML 应当声明 ext-ai 占位符与 apiKey/customHeaders 脱敏排除字段")
    void shouldDeclareExtAiPlaceholdersAndOperateLogExclusions() throws IOException {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        PropertySource<?> base = loadSingleYaml(loader, "base", "application.yml");

        assertThat(base.getProperty("ateng.solid.ext.ai.enabled"))
                .isEqualTo("${SOLID_EXT_AI_ENABLED:false}");
        assertThat(base.getProperty("ateng.solid.ext.ai.vector-store.mode"))
                .isEqualTo("${SOLID_EXT_AI_VECTOR_MODE:db}");
        assertThat(base.getProperty("ateng.solid.ext.ai.upload.mode"))
                .isEqualTo("${SOLID_EXT_AI_UPLOAD_MODE:AUTO}");
        assertThat(base.getProperty("ateng.solid.ext.ai.chat.stream-timeout-seconds"))
                .isEqualTo(300);
        assertThat(base.getProperty("ateng.solid.ext.ai.audit.cleanup-cron"))
                .isEqualTo("0 0 4 * * ?");

        List<String> excludeParams = new ArrayList<>();
        for (int i = 0; i < 256; i++) {
            Object val = base.getProperty("ateng.boot.web.operate-log.default-exclude-params[" + i + "]");
            if (val == null) {
                break;
            }
            excludeParams.add(val.toString());
        }
        assertThat(excludeParams).contains("apiKey", "customHeaders", "customHeadersJson");
    }

    @Test
    @DisplayName("Cloud 系统壳关闭 ext-ai 时保持零装配、零建表、零菜单且共享文档/单集合 Milvus 均为 false")
    void shouldStayAbsentWhenDisabled() {
        String dbUrl = "jdbc:h2:mem:cloud_system_ext_ai_off_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, false)) {
            RemoteExtensionDubboFacade extensionFacade = ctx.getBean(RemoteExtensionDubboFacade.class);
            assertThat(extensionFacade.listSystemExtensions())
                    .extracting(ExtensionDescriptorDTO::getExtensionId)
                    .doesNotContain("ai");
            assertThat(ctx.getBeansOfType(FlywayModuleRegistration.class))
                    .doesNotContainKey("extAiFlywayRegistration");

            for (String beanName : List.of(
                    "aiModelController", "aiPromptController", "aiKbController",
                    "aiKbDocController", "aiAssistantController", "aiSessionController",
                    "aiChatController", "aiQuotaController", "aiAuditController",
                    "aiKbLeaseOrphanScheduler", "aiAuditAndTmpCleanupScheduler"
            )) {
                assertThat(ctx.containsBean(beanName))
                        .as("关闭 ext-ai 时不应装配 Bean: %s", beanName)
                        .isFalse();
            }

            assertThat(ctx.getBean(SolidAiService.class).isEnabled()).isFalse();
            assertThat(ctx.getBean(SolidDocumentService.class).isEnabled()).isFalse();
            assertThat(ctx.getEnvironment().getProperty("ateng.boot.document.enabled", Boolean.class)).isFalse();
            assertThat(ctx.getEnvironment().getProperty("ateng.boot.document.word.spring-el-enabled", Boolean.class))
                    .isFalse();
            assertThat(ctx.getEnvironment().getProperty("ateng.boot.milvus.langchain4j.enabled", Boolean.class))
                    .isFalse();

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN ("
                            + "'ext_ai_model','ext_ai_prompt','ext_ai_kb','ext_ai_kb_doc',"
                            + "'ext_ai_assistant','ext_ai_session','ext_ai_quota_policy',"
                            + "'ext_ai_kb_chunk','ext_ai_message','ext_ai_audit_log',"
                            + "'flyway_schema_history_ext_ai')",
                    Integer.class
            );
            Integer seedMenuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 62000 AND 62503",
                    Integer.class
            );
            assertThat(tableCount).isZero();
            assertThat(seedMenuCount).isZero();
        } finally {
            TenantContextHolder.clear();
        }
    }

    @Test
    @DisplayName("Cloud 系统壳仅启用 ext-ai 时完整装配 10 表/18 菜单/9 控制器、联动共享文档底座与租户透传防线")
    void shouldAssembleFullyWithSharedDocumentBaseSameTokenAndTenantIsolationWhenEnabled() throws Exception {
        String dbUrl = "jdbc:h2:mem:cloud_system_ext_ai_on_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, true)) {
            RemoteExtensionDubboFacade extensionFacade = ctx.getBean(RemoteExtensionDubboFacade.class);
            ExtensionDescriptorDTO descriptor = extensionFacade.listSystemExtensions().stream()
                    .filter(item -> "ai".equals(item.getExtensionId()))
                    .findFirst()
                    .orElse(null);
            assertThat(descriptor).isNotNull();
            assertThat(descriptor.isExposeBeforeLogin()).isFalse();
            assertThat(descriptor.isTenantPackageGated()).isTrue();
            assertThat(descriptor.isMonolithOnlyForFrontend()).isFalse();

            FlywayModuleRegistration registration = ctx.getBeansOfType(FlywayModuleRegistration.class)
                    .get("extAiFlywayRegistration");
            assertThat(registration).isNotNull();
            assertThat(registration.getOrder()).isEqualTo(ExtAiAutoConfiguration.AI_FLYWAY_ORDER);
            assertThat(registration.getOrder()).isEqualTo(220);

            for (String beanName : List.of(
                    "aiModelController", "aiPromptController", "aiKbController",
                    "aiKbDocController", "aiAssistantController", "aiSessionController",
                    "aiChatController", "aiQuotaController", "aiAuditController",
                    "aiKbLeaseOrphanScheduler", "aiAuditAndTmpCleanupScheduler",
                    "aiKbDocumentParserAndSplitter"
            )) {
                assertThat(ctx.containsBean(beanName))
                        .as("开启 ext-ai 时必须装配 Bean: %s", beanName)
                        .isTrue();
            }

            // 仅开 AI、关闭 ext-document 时，共享文档解析底座通过布尔 OR 自动激活且锁死 SpringEL 与单集合 Milvus
            assertThat(ctx.getBean(SolidAiService.class).isEnabled()).isTrue();
            assertThat(ctx.getBean(SolidDocumentService.class).isEnabled()).isFalse();
            assertThat(ctx.getEnvironment().getProperty("ateng.boot.document.enabled", Boolean.class)).isTrue();
            assertThat(ctx.getEnvironment().getProperty("ateng.boot.document.word.spring-el-enabled", Boolean.class))
                    .isFalse();
            assertThat(ctx.getEnvironment().getProperty("ateng.boot.milvus.langchain4j.enabled", Boolean.class))
                    .isFalse();

            Set<String> ignoredTables = new HashSet<>();
            for (TenantIgnoreTableProvider provider : ctx.getBeansOfType(TenantIgnoreTableProvider.class).values()) {
                ignoredTables.addAll(provider.getIgnoreTables());
            }
            assertThat(ignoredTables).doesNotContain(
                    "ext_ai_model", "ext_ai_prompt", "ext_ai_kb", "ext_ai_kb_doc",
                    "ext_ai_assistant", "ext_ai_session", "ext_ai_quota_policy",
                    "ext_ai_kb_chunk", "ext_ai_message", "ext_ai_audit_log"
            );

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN ("
                            + "'ext_ai_model','ext_ai_prompt','ext_ai_kb','ext_ai_kb_doc',"
                            + "'ext_ai_assistant','ext_ai_session','ext_ai_quota_policy',"
                            + "'ext_ai_kb_chunk','ext_ai_message','ext_ai_audit_log',"
                            + "'flyway_schema_history_ext_ai')",
                    Integer.class
            );
            Integer seedMenuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 62000 AND 62503",
                    Integer.class
            );
            assertThat(tableCount).isEqualTo(11);
            assertThat(seedMenuCount).isEqualTo(18);

            // 真实容器 HTTP 验证：Same-Token / 登录态 / 超管租户视角透传与非法切租户拦截
            int port = ((WebServerApplicationContext) ctx).getWebServer().getPort();
            String baseUrl = "http://127.0.0.1:" + port;
            TestRestTemplate restTemplate = new TestRestTemplate();

            assertCode(restTemplate, baseUrl + "/admin/ext/ai/models/page", new HttpHeaders(), 403);

            String sameToken = SaSameUtil.getToken();
            HttpHeaders sameOnlyHeaders = new HttpHeaders();
            sameOnlyHeaders.set(SAME_TOKEN_HEADER, sameToken);
            assertCode(restTemplate, baseUrl + "/admin/ext/ai/models/page", sameOnlyHeaders, 401);

            Long superAdminId = jdbc.queryForObject(
                    "SELECT id FROM sys_user WHERE tenant_id = 0 AND username = 'superadmin' AND deleted = 0",
                    Long.class
            );
            String superToken = mintSuperAdminToken(superAdminId);
            try {
                HttpHeaders authHeaders = new HttpHeaders();
                authHeaders.set(SAME_TOKEN_HEADER, sameToken);
                authHeaders.set(ADMIN_TOKEN_HEADER, superToken);
                authHeaders.set(SolidConstants.TENANT_HEADER_NAME, String.valueOf(SolidConstants.PLATFORM_TENANT_ID));

                assertCode(restTemplate, baseUrl + "/admin/ext/ai/models/page", authHeaders, 200);
                assertCode(restTemplate, baseUrl + "/admin/ext/ai/quotas/policies", authHeaders, 200);

                HttpHeaders invalidTenantHeaders = new HttpHeaders();
                invalidTenantHeaders.set(SAME_TOKEN_HEADER, sameToken);
                invalidTenantHeaders.set(ADMIN_TOKEN_HEADER, superToken);
                invalidTenantHeaders.set(SolidConstants.TENANT_HEADER_NAME, "999999");
                assertCode(
                        restTemplate,
                        baseUrl + "/admin/ext/ai/models/page",
                        invalidTenantHeaders,
                        CommonBizResultCode.INVALID_TENANT_SWITCH.getCode()
                );
            } finally {
                LoginHelper.logoutByTokenValue(SolidConstants.ADMIN_LOGIN_TYPE, superToken);
                TenantContextHolder.clear();
            }
        } finally {
            TenantContextHolder.clear();
        }
    }

    private static void assertCode(
            TestRestTemplate restTemplate,
            String url,
            HttpHeaders headers,
            int expectedCode
    ) throws Exception {
        HttpHeaders effectiveHeaders = new HttpHeaders();
        effectiveHeaders.putAll(headers);
        effectiveHeaders.setAccept(List.of(MediaType.APPLICATION_JSON));
        ResponseEntity<String> response = restTemplate.exchange(
                url,
                HttpMethod.GET,
                new HttpEntity<>(effectiveHeaders),
                String.class
        );
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        JsonNode json = OBJECT_MAPPER.readTree(response.getBody());
        assertThat(json.path("code").asInt()).isEqualTo(expectedCode);
    }

    private static String mintSuperAdminToken(Long userId) {
        StpLogic stpLogic = LoginHelper.getStpLogic(SolidConstants.ADMIN_LOGIN_TYPE);
        String compositeId = LoginHelper.buildCompositeLoginId(
                String.valueOf(SolidConstants.PLATFORM_TENANT_ID),
                String.valueOf(userId)
        );
        String token = stpLogic.createLoginSession(compositeId);
        LoginUser loginUser = LoginUser.builder()
                .userId(String.valueOf(userId))
                .userAccount("superadmin")
                .userName("superadmin")
                .userType(SolidConstants.ADMIN_LOGIN_TYPE)
                .tenantId(String.valueOf(SolidConstants.PLATFORM_TENANT_ID))
                .roles(Set.of(SolidConstants.SUPER_ADMIN_ROLE))
                .permissions(Collections.emptySet())
                .build();
        stpLogic.getSessionByLoginId(compositeId).set("login_user", JsonUtil.toJsonString(loginUser));
        return token;
    }

    private static ConfigurableApplicationContext startContext(String dbUrl, boolean aiEnabled) {
        return new SpringApplicationBuilder(SolidCloudSystemApplication.class)
                .run(
                        "--spring.profiles.active=test",
                        "--server.port=0",
                        "--spring.main.banner-mode=off",
                        "--spring.flyway.enabled=true",
                        "--spring.datasource.url=" + dbUrl,
                        "--ateng.solid.init.enabled=true",
                        "--ateng.solid.init.super-admin-password=Ateng@Test2026",
                        "--ateng.boot.mybatis-plus.crypto.secret-key=0123456789abcdef0123456789abcdef",
                        "--ateng.boot.satoken.same-token.enabled=true",
                        "--ateng.boot.satoken.same-token.global-check=true",
                        "--ateng.solid.tenant.enabled=true",
                        "--ateng.boot.mybatis-plus.tenant.enabled=true",
                        "--ateng.solid.ext.document.enabled=false",
                        "--ateng.solid.ext.ai.enabled=" + aiEnabled
                );
    }

    private static PropertySource<?> loadSingleYaml(YamlPropertySourceLoader loader, String name, String path)
            throws IOException {
        List<PropertySource<?>> sources = loader.load(name, new ClassPathResource(path));
        assertThat(sources).hasSize(1);
        return sources.getFirst();
    }
}
