package io.github.atengk.solid.cloud.system;

import cn.dev33.satoken.same.SaSameUtil;
import cn.dev33.satoken.stp.StpLogic;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.boot.satoken.model.LoginUser;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.cloud.system.facade.RemoteExtensionDubboFacade;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.system.api.dto.ExtensionDescriptorDTO;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 验证 {@code ateng-solid-cloud-system} 在开启 {@code ateng.solid.ext.file.enabled=true} 时，
 * 对称装配 {@code ext-file} 模块、执行独立 Flyway 迁移、通过 {@link RemoteExtensionDubboFacade} 返回 {@code "file"} 扩展元数据，
 * 并保持 {@code /admin/ext/file/**} 受 {@code Same-Token} 与登录态双重零信任防线保护。
 *
 * @author Ateng
 * @since 2026-12-04
 */
@SpringBootTest(
        classes = SolidCloudSystemApplication.class,
        properties = {
                "ateng.solid.init.enabled=true",
                "ateng.solid.ext.file.enabled=true",
                "ateng.boot.satoken.same-token.enabled=true",
                "ateng.boot.satoken.same-token.global-check=true",
                "ateng.boot.storage.enabled=true",
                "ateng.boot.storage.type=local",
                "ateng.boot.storage.local.secret-key=ateng-solid-test-local-storage-secret-32b",
                "ateng.boot.storage.local.domain=",
                "spring.datasource.url=jdbc:h2:mem:cloud_system_ext_file_on;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"
        }
)
@ActiveProfiles("test")
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CloudSystemExtFileEnabledIntegrationTest {

    private static final String SAME_TOKEN_HEADER = "SA-SAME-TOKEN";
    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";

    private static Path localStorageTempDir;

    @DynamicPropertySource
    static void registerLocalStoragePath(DynamicPropertyRegistry registry) {
        registry.add("ateng.boot.storage.local.base-path", () -> ensureLocalStorageTempDir().toAbsolutePath().toString());
    }

    private static synchronized Path ensureLocalStorageTempDir() {
        if (localStorageTempDir == null) {
            try {
                localStorageTempDir = Files.createTempDirectory("cloud-system-ext-file-storage-");
            } catch (IOException ex) {
                throw new IllegalStateException("创建本地存储临时目录失败", ex);
            }
        }
        return localStorageTempDir;
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ApplicationContext applicationContext;

    @AfterAll
    void cleanupLocalStorageTempDir() throws IOException {
        if (localStorageTempDir == null || !Files.exists(localStorageTempDir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(localStorageTempDir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    path.toFile().deleteOnExit();
                }
            });
        }
    }

    @Test
    @DisplayName("开启 ext-file 时 Cloud 系统壳应当导出 file 扩展描述符、迁移独立台账表并受 Same-Token 防护")
    void shouldExposeExtFileDescriptorAndProtectedEndpointsInCloudSystem() throws Exception {
        RemoteExtensionDubboFacade remoteExtensionDubboFacade =
                applicationContext.getBean(RemoteExtensionDubboFacade.class);
        List<ExtensionDescriptorDTO> systemExtensions = remoteExtensionDubboFacade.listSystemExtensions();
        assertThat(systemExtensions)
                .anySatisfy(descriptor -> {
                    assertThat(descriptor.getExtensionId()).isEqualTo("file");
                    assertThat(descriptor.isExposeBeforeLogin()).isFalse();
                    assertThat(descriptor.isTenantPackageGated()).isTrue();
                    assertThat(descriptor.isMonolithOnlyForFrontend()).isFalse();
                });

        Integer seedMenuCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 51000 AND 51005",
                Integer.class
        );
        assertThat(seedMenuCount).isEqualTo(6);

        Integer ledgerCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ext_file", Integer.class);
        assertThat(ledgerCount).isZero();
        Integer shareCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ext_file_share", Integer.class);
        assertThat(shareCount).isZero();

        // 无 SA-SAME-TOKEN 拒绝穿透
        mockMvc.perform(get("/admin/ext/file/page"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));

        // 仅携带 SA-SAME-TOKEN 但未登录返回 401
        String sameToken = SaSameUtil.getToken();
        mockMvc.perform(get("/admin/ext/file/page")
                        .header(SAME_TOKEN_HEADER, sameToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));

        Long superAdminId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE tenant_id = 0 AND username = 'superadmin' AND deleted = 0",
                Long.class
        );
        String adminToken = mintSuperAdminToken(superAdminId);
        try {
            mockMvc.perform(get("/admin/ext/file/page")
                            .header(SAME_TOKEN_HEADER, sameToken)
                            .header(ADMIN_TOKEN_HEADER, adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
        } finally {
            LoginHelper.logoutByTokenValue(SolidConstants.ADMIN_LOGIN_TYPE, adminToken);
        }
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
}
