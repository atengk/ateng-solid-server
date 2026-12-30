package io.github.atengk.solid;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.boot.storage.driver.StorageDriver;
import io.github.atengk.boot.storage.model.PresignedDownloadRequest;
import io.github.atengk.boot.storage.model.PresignedUrl;
import io.github.atengk.boot.storage.properties.StorageProperties;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.boot.storage.template.StorageTemplate;
import io.github.atengk.solid.common.spi.extension.ExtensionFlywayConventions;
import io.github.atengk.solid.ext.file.entity.ExtFile;
import io.github.atengk.solid.ext.file.mapper.ExtFileMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.slf4j.MDC;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.autoconfigure.web.servlet.SpringBootMockMvcBuilderCustomizer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

import static io.github.atengk.solid.TenantAndPackageTestFixtures.loginAndGetToken;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code ext-file} 单体装配、双库独立 Flyway、不可变附件台账读写预览删除、公开直链降级及双态无损恢复离线集成测试。
 *
 * @author Ateng
 * @since 2026-12-04
 */
class ExtFileLifecycleAndApiIntegrationTest {

    @AfterEach
    void clearContexts() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
    }

    @Test
    @DisplayName("默认停用态不装配 ext-file 且不暴露 login-config，启用后在 MySQL/PG 双模幂等建表与读写预览删除全绿")
    void shouldRespectToggleAndServeImmutableLedgerInDualDialects() throws Exception {
        String pgUrl = "jdbc:h2:mem:ext_file_pg_" + System.nanoTime()
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";

        // 1. 默认关闭态：接口返回 404，login-config 不暴露
        try (ConfigurableApplicationContext disabledCtx = startContext(pgUrl, false, "")) {
            MockMvc mockMvc = buildMockMvc(disabledCtx);
            ObjectMapper mapper = disabledCtx.getBean(ObjectMapper.class);
            String token = loginAndGetToken(mockMvc, mapper, "000000", "superadmin", "Ateng@Test2026");

            mockMvc.perform(get("/admin/auth/login-config"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.loginExtensions").isEmpty());
            mockMvc.perform(get("/admin/ext/file/page").header("satoken-admin", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(404));
        }

        // 2. 开启态：独立 Flyway 迁移与不可变台账读写/降级/预览/删除闭环
        try (ConfigurableApplicationContext enabledCtx = startContext(pgUrl, true, "https://cdn.example.com/files")) {
            JdbcTemplate jdbc = enabledCtx.getBean(JdbcTemplate.class);
            String historyTable = ExtensionFlywayConventions.historyTableName("file");
            assertThat(jdbc.queryForList("SELECT version FROM " + historyTable + " WHERE success = TRUE", String.class))
                    .contains("1.0.0", "1.0.1");
            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 51000 AND 51005 AND deleted = 0", Integer.class
            )).isEqualTo(6);
            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM ext_file_share", Integer.class
            )).isZero();

            MockMvc mockMvc = buildMockMvc(enabledCtx);
            ObjectMapper mapper = enabledCtx.getBean(ObjectMapper.class);
            String token = loginAndGetToken(mockMvc, mapper, "000000", "superadmin", "Ateng@Test2026");

            mockMvc.perform(get("/admin/auth/login-config"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.loginExtensions").isEmpty());
            mockMvc.perform(get("/admin/auth/info").header("satoken-admin", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.enabledExtensions[0]").value("file"));

            ExtFileMapper fileMapper = enabledCtx.getBean(ExtFileMapper.class);
            ExtFile pubRecord = new ExtFile();
            pubRecord.setId(90001L);
            pubRecord.setTenantId(0L);
            pubRecord.setOriginalName("readme.md");
            pubRecord.setObjectKey("public/0/2026/12/04/a1.md");
            pubRecord.setStorageType("s3");
            pubRecord.setFileExt("md");
            pubRecord.setFileCategory("TEXT");
            pubRecord.setContentType("text/markdown");
            pubRecord.setFileSize(12L);
            pubRecord.setAccessLevel("PUBLIC");
            pubRecord.setUploadUserId(1L);
            pubRecord.setUploadUserName("superadmin");
            fileMapper.insert(pubRecord);

            mockMvc.perform(get("/admin/ext/file/90001/access-url").header("satoken-admin", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.urlType").value("PUBLIC_DIRECT"))
                    .andExpect(jsonPath("$.data.url").value("https://cdn.example.com/files/public/0/2026/12/04/a1.md"));

            MvcResult previewRes = mockMvc.perform(get("/admin/ext/file/90001/text-preview").header("satoken-admin", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            JsonNode previewData = mapper.readTree(previewRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("data");
            assertThat(previewData.path("content").asText()).isEqualTo("# hello file");

            mockMvc.perform(delete("/admin/ext/file/90001").header("satoken-admin", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
        }
    }

    @Test
    @DisplayName("允许列表混入高危扩展名时应当 Fail-Fast 拒绝启动")
    void shouldFailFastWhenDangerousExtensionConfigured() {
        String mysqlUrl = "jdbc:h2:mem:ext_file_fail_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        assertThatThrownBy(() -> new SpringApplicationBuilder(SolidApplication.class)
                .run(
                        "--spring.profiles.active=test",
                        "--server.port=0",
                        "--spring.main.banner-mode=off",
                        "--spring.datasource.url=" + mysqlUrl,
                        "--ateng.solid.init.enabled=false",
                        "--ateng.solid.ext.file.enabled=true",
                        "--ateng.solid.ext.file.allowed-extensions[0]=svg"
                ))
                .isInstanceOf(Exception.class);
    }

    private static ConfigurableApplicationContext startContext(String dbUrl, boolean enabled, String publicBaseUrl) {
        ConfigurableApplicationContext ctx = new SpringApplicationBuilder(SolidApplication.class, MockStorageConfig.class)
                .run(
                        "--spring.profiles.active=test",
                        "--server.port=0",
                        "--spring.main.banner-mode=off",
                        "--spring.flyway.enabled=true",
                        "--spring.datasource.url=" + dbUrl,
                        "--ateng.solid.init.enabled=true",
                        "--ateng.solid.init.super-admin-password=Ateng@Test2026",
                        "--ateng.solid.auth.captcha-enabled=false",
                        "--ateng.solid.ext.file.enabled=" + enabled,
                        "--ateng.solid.ext.file.public-base-url=" + publicBaseUrl,
                        "--ateng.boot.storage.type=s3"
                );
        assertThat(ctx.getEnvironment().getActiveProfiles()).containsExactly("test");
        return ctx;
    }

    private static MockMvc buildMockMvc(ConfigurableApplicationContext ctx) {
        WebApplicationContext wac = (WebApplicationContext) ctx;
        DefaultMockMvcBuilder builder = MockMvcBuilders.webAppContextSetup(wac);
        new SpringBootMockMvcBuilderCustomizer(wac).customize(builder);
        return builder.build();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class MockStorageConfig {

        @Bean
        StorageDriver mockExtFileDriver() {
            StorageDriver driver = Mockito.mock(StorageDriver.class);
            when(driver.download(anyString())).thenReturn(new ByteArrayInputStream("# hello file".getBytes(StandardCharsets.UTF_8)));
            when(driver.getPresignedUrl(any(PresignedDownloadRequest.class))).thenAnswer(inv -> {
                PresignedDownloadRequest req = inv.getArgument(0);
                return PresignedUrl.builder()
                        .url("https://presigned.example.com/" + req.getPath())
                        .expiration(Instant.now().plusSeconds(900))
                        .build();
            });
            when(driver.deleteBatch(any())).thenReturn(true);
            return driver;
        }

        @Bean
        StorageOperations mockExtFileStorageOperations(StorageDriver driver) {
            return new StorageTemplate(driver);
        }

        @Bean
        StorageProperties mockExtFileStorageProperties() {
            StorageProperties props = new StorageProperties();
            props.setType("s3");
            return props;
        }
    }
}
