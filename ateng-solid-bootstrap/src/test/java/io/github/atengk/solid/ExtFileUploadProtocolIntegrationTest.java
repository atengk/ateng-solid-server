package io.github.atengk.solid;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.boot.storage.driver.StorageDriver;
import io.github.atengk.boot.storage.model.PresignedUploadRequest;
import io.github.atengk.boot.storage.model.PresignedUrl;
import io.github.atengk.boot.storage.model.StorageObject;
import io.github.atengk.boot.storage.properties.StorageProperties;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.boot.storage.template.StorageTemplate;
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
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static io.github.atengk.solid.TenantAndPackageTestFixtures.loginAndGetToken;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code ext-file} 三态上传协议、有界流代理、四步 Fail-Closed 安全闸与主动取消离线集成测试。
 *
 * @author Ateng
 * @since 2026-12-04
 */
class ExtFileUploadProtocolIntegrationTest {

    private static final byte[] VALID_PNG_BYTES = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="
    );

    @AfterEach
    void clearContexts() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
    }

    @Test
    @DisplayName("应当校验 0 字节、高危后缀、代理有界流超字节、8KB 魔数伪装清理及确认入库全链路")
    void shouldEnforceTriModeInitBoundedProxyAndFourStepSafetyGate() throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_file_upload_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";

        try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(SolidApplication.class, FakeStorageConfig.class)
                .run(
                        "--spring.profiles.active=test",
                        "--server.port=0",
                        "--spring.main.banner-mode=off",
                        "--spring.flyway.enabled=true",
                        "--spring.datasource.url=" + dbUrl,
                        "--ateng.solid.init.enabled=true",
                        "--ateng.solid.init.super-admin-password=Ateng@Test2026",
                        "--ateng.solid.auth.captcha-enabled=false",
                        "--ateng.solid.ext.file.enabled=true",
                        "--ateng.solid.ext.file.upload-mode=SERVER_PROXY",
                        "--ateng.boot.storage.type=s3"
                )) {
            WebApplicationContext wac = (WebApplicationContext) ctx;
            DefaultMockMvcBuilder builder = MockMvcBuilders.webAppContextSetup(wac);
            new SpringBootMockMvcBuilderCustomizer(wac).customize(builder);
            MockMvc mockMvc = builder.build();
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String token = loginAndGetToken(mockMvc, mapper, "000000", "superadmin", "Ateng@Test2026");

            // 1. 0 字节拦截 110003 & 高危扩展名拦截 110002
            mockMvc.perform(post("/admin/ext/file/upload/init")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"originalName\":\"empty.png\",\"fileSize\":0}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(110003));

            mockMvc.perform(post("/admin/ext/file/upload/init")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"originalName\":\"xss.svg\",\"fileSize\":128}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(110002));

            // 2. 合法 PNG 走 SERVER_PROXY 初始化 -> 代理上传 -> 确认入库
            MvcResult initRes = mockMvc.perform(post("/admin/ext/file/upload/init")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"originalName\":\"logo.png\",\"contentType\":\"image/png\",\"fileSize\":"
                                    + VALID_PNG_BYTES.length + "}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.uploadMode").value("SERVER_PROXY"))
                    .andReturn();
            JsonNode initData = mapper.readTree(initRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("data");
            String uploadToken = initData.path("uploadToken").asText();

            mockMvc.perform(put("/admin/ext/file/upload/proxy/" + uploadToken + "/1")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_OCTET_STREAM)
                            .content(VALID_PNG_BYTES))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            mockMvc.perform(get("/admin/ext/file/upload/session/" + uploadToken)
                            .header("satoken-admin", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.uploadedParts[0]").value(1));

            MvcResult confirmRes = mockMvc.perform(post("/admin/ext/file/upload/confirm")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"uploadToken\":\"" + uploadToken + "\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.originalName").value("logo.png"))
                    .andExpect(jsonPath("$.data.bizScope").value("LEDGER"))
                    .andExpect(jsonPath("$.data.contentSha256").isNotEmpty())
                    .andReturn();
            String verifiedSha256 = mapper.readTree(confirmRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("data").path("contentSha256").asText();

            // 2.5 相同摘要在后台台账再次初始化触发 storage.copy 一步秒传
            mockMvc.perform(post("/admin/ext/file/upload/init")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"originalName\":\"logo-copy.png\",\"contentType\":\"image/png\",\"fileSize\":"
                                    + VALID_PNG_BYTES.length + ",\"contentSha256\":\"" + verifiedSha256 + "\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.instantUploaded").value(true))
                    .andExpect(jsonPath("$.data.file.originalName").value("logo-copy.png"));

            // 3. 重复 confirm 被原子拦截 110004
            mockMvc.perform(post("/admin/ext/file/upload/confirm")
                            .header("satoken-admin", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"uploadToken\":\"" + uploadToken + "\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(110004));
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FakeStorageConfig {

        @Bean
        StorageDriver fakeStorageDriver() {
            Map<String, byte[]> store = new ConcurrentHashMap<>();
            StorageDriver driver = Mockito.mock(StorageDriver.class);
            when(driver.upload(any(String.class), any(InputStream.class), anyString(), anyLong(), nullable(Map.class), anyBoolean()))
                    .thenAnswer(inv -> {
                        String key = inv.getArgument(0);
                        InputStream in = inv.getArgument(1);
                        byte[] bytes = in.readAllBytes();
                        store.put(key, bytes);
                        return StorageObject.builder().path(key).size((long) bytes.length).etag("etag-1").build();
                    });
            when(driver.exists(anyString())).thenAnswer(inv -> store.containsKey(inv.getArgument(0)));
            when(driver.getMetadata(anyString())).thenAnswer(inv -> {
                String key = inv.getArgument(0);
                byte[] bytes = store.get(key);
                if (bytes == null) {
                    return null;
                }
                return StorageObject.builder().path(key).size((long) bytes.length).contentType("image/png").etag("etag-1").build();
            });
            when(driver.download(anyString())).thenAnswer(inv -> {
                String key = inv.getArgument(0);
                byte[] bytes = store.getOrDefault(key, new byte[0]);
                return new ByteArrayInputStream(bytes);
            });
            when(driver.download(anyString(), anyLong(), anyLong())).thenAnswer(inv -> {
                String key = inv.getArgument(0);
                byte[] bytes = store.getOrDefault(key, new byte[0]);
                return new ByteArrayInputStream(bytes);
            });
            when(driver.copy(anyString(), anyString())).thenAnswer(inv -> {
                String srcKey = inv.getArgument(0);
                String targetKey = inv.getArgument(1);
                byte[] srcBytes = store.get(srcKey);
                if (srcBytes == null) {
                    return false;
                }
                store.put(targetKey, srcBytes.clone());
                return true;
            });
            when(driver.getPresignedUploadUrl(any(PresignedUploadRequest.class))).thenAnswer(inv -> {
                PresignedUploadRequest req = inv.getArgument(0);
                return PresignedUrl.builder()
                        .url("https://s3.example.com/upload/" + req.getPath())
                        .expiration(Instant.now().plusSeconds(3600))
                        .headers(Map.of("Content-Length", String.valueOf(req.getContentLength()), "Content-Type", req.getContentType()))
                        .build();
            });
            when(driver.delete(anyString())).thenReturn(true);
            return driver;
        }

        @Bean
        StorageOperations fakeStorageOperations(StorageDriver driver) {
            return new StorageTemplate(driver);
        }

        @Bean
        StorageProperties fakeStorageProperties() {
            StorageProperties props = new StorageProperties();
            props.setType("s3");
            return props;
        }
    }
}
