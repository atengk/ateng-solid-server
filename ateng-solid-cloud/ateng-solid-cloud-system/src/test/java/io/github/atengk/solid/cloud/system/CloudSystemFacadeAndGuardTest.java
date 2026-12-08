package io.github.atengk.solid.cloud.system;

import cn.dev33.satoken.same.SaSameUtil;
import cn.dev33.satoken.stp.StpLogic;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.boot.satoken.cache.UserRolePermissionLoader;
import io.github.atengk.boot.satoken.model.LoginUser;
import io.github.atengk.boot.satoken.spi.TenantHeaderSwitchValidator;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.boot.storage.model.PresignedDownloadRequest;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.boot.web.audit.OperateLogStorageProvider;
import io.github.atengk.solid.cloud.system.facade.RemoteAuditLogDubboFacade;
import io.github.atengk.solid.cloud.system.facade.RemoteExtensionDubboFacade;
import io.github.atengk.solid.cloud.system.facade.RemotePermissionDubboFacade;
import io.github.atengk.solid.cloud.system.facade.RemoteRecipientDubboFacade;
import io.github.atengk.solid.cloud.system.facade.RemoteSocialBindingDubboFacade;
import io.github.atengk.solid.cloud.system.facade.RemoteTenantDubboFacade;
import io.github.atengk.solid.cloud.system.facade.RemoteUserDubboFacade;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.auth.social.api.result.ExtAuthSocialResultCode;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.enums.LogStatusEnum;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.security.SolidOperateLogStorageProvider;
import io.github.atengk.solid.security.SolidUserRolePermissionLoader;
import io.github.atengk.solid.security.TenantHeaderSwitchValidatorImpl;
import io.github.atengk.solid.system.api.command.OperateAuditCommand;
import io.github.atengk.solid.system.api.dto.AdminAuthUserDTO;
import io.github.atengk.solid.system.api.dto.TenantAuthDTO;
import io.github.atengk.solid.system.api.service.RemoteAuditLogService;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import io.github.atengk.solid.system.api.service.RemoteRecipientService;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import io.github.atengk.solid.system.entity.SysOperLog;
import io.github.atengk.solid.system.entity.SysTenant;
import io.github.atengk.solid.system.entity.SysTenantPackage;
import io.github.atengk.solid.system.entity.SysTenantPackageMenu;
import io.github.atengk.solid.system.mapper.SysOperLogMapper;
import io.github.atengk.solid.system.mapper.SysTenantMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMenuMapper;
import io.github.atengk.solid.system.support.TenantStatusCache;
import org.apache.dubbo.config.spring.ServiceBean;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.request.RequestContextHolder;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code ateng-solid-cloud-system} 离线全上下文集成与守卫测试：
 * 验证全部 {@code @DubboService} 薄门面暴露、共享安全护栏自动装配、{@code Same-Token} 全局零信任防穿透、
 * 本地存储下载放行、租户停用 {@code 101005} / 非法切租户 {@code 100002} 拦截及五档 YAML 配置基线。
 *
 * @author Ateng
 * @since 2026-11-29
 */
@SpringBootTest(
        classes = SolidCloudSystemApplication.class,
        properties = {
                "ateng.solid.init.enabled=true",
                "ateng.solid.tenant.enabled=true",
                "ateng.boot.mybatis-plus.tenant.enabled=true",
                "ateng.boot.satoken.same-token.enabled=true",
                "ateng.boot.satoken.same-token.global-check=true",
                "ateng.boot.storage.enabled=true",
                "ateng.boot.storage.type=local",
                "ateng.boot.storage.local.secret-key=ateng-solid-test-local-storage-secret-32b",
                "ateng.boot.storage.local.domain=",
                "spring.datasource.url=jdbc:h2:mem:cloud_system_guard_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"
        }
)
@ActiveProfiles("test")
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CloudSystemFacadeAndGuardTest {

    private static final String SAME_TOKEN_HEADER = "SA-SAME-TOKEN";
    private static final long PACKAGE_ID = 71001L;
    private static final long TENANT_ACTIVE_ID = 72001L;
    private static final long TENANT_DISABLED_ID = 72002L;

    private static final byte[] VALID_PNG_BYTES = new byte[]{
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
            0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01
    };

    private static Path localStorageTempDir;

    @DynamicPropertySource
    static void registerLocalStoragePath(DynamicPropertyRegistry registry) {
        registry.add("ateng.boot.storage.local.base-path", () -> ensureLocalStorageTempDir().toAbsolutePath().toString());
    }

    private static synchronized Path ensureLocalStorageTempDir() {
        if (localStorageTempDir == null) {
            try {
                localStorageTempDir = Files.createTempDirectory("cloud-system-local-storage-");
            } catch (IOException ex) {
                throw new IllegalStateException("创建本地存储临时目录失败", ex);
            }
        }
        return localStorageTempDir;
    }

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ApplicationContext applicationContext;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private TenantStatusCache tenantStatusCache;
    @Autowired
    private StorageOperations storageOperations;

    @Autowired
    private RemoteUserService remoteUserService;
    @Autowired
    private RemoteTenantService remoteTenantService;
    @Autowired
    private RemotePermissionService remotePermissionService;
    @Autowired
    private RemoteAuditLogService remoteAuditLogService;
    @Autowired
    private RemoteExtensionService remoteExtensionService;
    @Autowired
    private RemoteRecipientService remoteRecipientService;

    @Autowired
    private UserRolePermissionLoader userRolePermissionLoader;
    @Autowired
    private TenantHeaderSwitchValidator tenantHeaderSwitchValidator;
    @Autowired
    private OperateLogStorageProvider operateLogStorageProvider;

    @Autowired
    private SysTenantPackageMapper sysTenantPackageMapper;
    @Autowired
    private SysTenantPackageMenuMapper sysTenantPackageMenuMapper;
    @Autowired
    private SysTenantMapper sysTenantMapper;
    @Autowired
    private SysOperLogMapper sysOperLogMapper;

    private Long superAdminUserId;

    @BeforeAll
    void setUpFixtures() {
        superAdminUserId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE tenant_id = 0 AND username = 'superadmin' AND deleted = 0",
                Long.class
        );

        SysTenantPackage pkg = new SysTenantPackage();
        pkg.setId(PACKAGE_ID);
        pkg.setPackageName("系统壳测试套餐");
        pkg.setMenuCheckStrictly(1);
        pkg.setStatus(CommonStatusEnum.NORMAL.getCode());
        sysTenantPackageMapper.insert(pkg);

        SysTenantPackageMenu pm = new SysTenantPackageMenu();
        pm.setPackageId(PACKAGE_ID);
        pm.setMenuId(1000L);
        sysTenantPackageMenuMapper.insert(pm);

        insertTenant(TENANT_ACTIVE_ID, "CS72001", "系统壳测试租户A", CommonStatusEnum.NORMAL.getCode());
        insertTenant(TENANT_DISABLED_ID, "CS72002", "系统壳停用租户B", CommonStatusEnum.DISABLED.getCode());
    }

    @AfterEach
    void clearContexts() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
        RequestContextHolder.resetRequestAttributes();
    }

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

    private void insertTenant(Long id, String code, String name, Integer status) {
        SysTenant tenant = new SysTenant();
        tenant.setId(id);
        tenant.setTenantCode(code);
        tenant.setTenantName(name);
        tenant.setPackageId(PACKAGE_ID);
        tenant.setAccountCount(-1);
        tenant.setStatus(status);
        sysTenantMapper.insert(tenant);
    }

    @Test
    @DisplayName("应当注册 7 个 DubboService 门面并由共享安全护栏接管 SPI，全链路透传 H2 数据")
    void shouldExposeSevenDubboFacadesAndWireSharedSecurityGuardrails() {
        RemoteUserDubboFacade remoteUserDubboFacade = applicationContext.getBean(RemoteUserDubboFacade.class);
        RemoteTenantDubboFacade remoteTenantDubboFacade = applicationContext.getBean(RemoteTenantDubboFacade.class);
        RemotePermissionDubboFacade remotePermissionDubboFacade =
                applicationContext.getBean(RemotePermissionDubboFacade.class);
        RemoteAuditLogDubboFacade remoteAuditLogDubboFacade =
                applicationContext.getBean(RemoteAuditLogDubboFacade.class);
        RemoteExtensionDubboFacade remoteExtensionDubboFacade =
                applicationContext.getBean(RemoteExtensionDubboFacade.class);
        RemoteRecipientDubboFacade remoteRecipientDubboFacade =
                applicationContext.getBean(RemoteRecipientDubboFacade.class);
        RemoteSocialBindingDubboFacade remoteSocialBindingDubboFacade =
                applicationContext.getBean(RemoteSocialBindingDubboFacade.class);

        assertServiceBeansExposed(
                remoteUserDubboFacade,
                remoteTenantDubboFacade,
                remotePermissionDubboFacade,
                remoteAuditLogDubboFacade,
                remoteExtensionDubboFacade,
                remoteRecipientDubboFacade,
                remoteSocialBindingDubboFacade
        );
        assertSharedSecuritySpiWired();
        assertDubboFacadesRoundTripAgainstH2(
                remoteUserDubboFacade,
                remoteTenantDubboFacade,
                remotePermissionDubboFacade,
                remoteAuditLogDubboFacade,
                remoteExtensionDubboFacade,
                remoteRecipientDubboFacade
        );
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                        remoteSocialBindingDubboFacade.findByIdentity(0L, "github", "", "u-1"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtAuthSocialResultCode.SOCIAL_EXTENSION_DISABLED.getCode());
    }

    private void assertServiceBeansExposed(Object... expectedFacades) {
        var serviceBeans = applicationContext.getBeansOfType(ServiceBean.class).values();
        assertThat(serviceBeans).hasSize(7);
        assertThat(serviceBeans)
                .extracting(ServiceBean::getRef)
                .containsExactlyInAnyOrder(expectedFacades);

        assertThat(remoteUserService).isNotInstanceOf(RemoteUserDubboFacade.class);
        assertThat(remoteTenantService).isNotInstanceOf(RemoteTenantDubboFacade.class);
        assertThat(remotePermissionService).isNotInstanceOf(RemotePermissionDubboFacade.class);
        assertThat(remoteAuditLogService).isNotInstanceOf(RemoteAuditLogDubboFacade.class);
        assertThat(remoteExtensionService).isNotInstanceOf(RemoteExtensionDubboFacade.class);
        assertThat(remoteRecipientService).isNotInstanceOf(RemoteRecipientDubboFacade.class);
    }

    private void assertSharedSecuritySpiWired() {
        assertThat(userRolePermissionLoader).isInstanceOf(SolidUserRolePermissionLoader.class);
        assertThat(tenantHeaderSwitchValidator).isInstanceOf(TenantHeaderSwitchValidatorImpl.class);
        assertThat(operateLogStorageProvider).isInstanceOf(SolidOperateLogStorageProvider.class);
    }

    private void assertDubboFacadesRoundTripAgainstH2(
            RemoteUserDubboFacade userFacade,
            RemoteTenantDubboFacade tenantFacade,
            RemotePermissionDubboFacade permissionFacade,
            RemoteAuditLogDubboFacade auditLogFacade,
            RemoteExtensionDubboFacade extensionFacade,
            RemoteRecipientDubboFacade recipientFacade
    ) {
        TenantAuthDTO platform = tenantFacade.getTenantByCode(SolidConstants.PLATFORM_TENANT_CODE);
        assertThat(platform).isNotNull();
        assertThat(platform.getTenantId()).isZero();

        AdminAuthUserDTO superAdmin = userFacade.getAuthUserByUsername(
                SolidConstants.PLATFORM_TENANT_ID, "superadmin");
        assertThat(superAdmin).isNotNull();
        assertThat(superAdmin.getUserId()).isEqualTo(superAdminUserId);

        assertThat(permissionFacade.getRoleKeysByUserId(
                SolidConstants.PLATFORM_TENANT_ID, superAdminUserId))
                .containsExactly(SolidConstants.SUPER_ADMIN_ROLE);

        String traceId = "cloud-sys-op-" + UUID.randomUUID();
        auditLogFacade.recordOperateLog(OperateAuditCommand.builder()
                .eventId("evt-cs-" + UUID.randomUUID())
                .traceId(traceId)
                .tenantId(SolidConstants.PLATFORM_TENANT_ID)
                .userId(superAdminUserId)
                .module("系统壳门面验证")
                .operateType(OperateTypeEnum.OTHER.getCode())
                .status(LogStatusEnum.SUCCESS.getCode())
                .operateTime(LocalDateTime.now().withNano(0))
                .build());

        List<SysOperLog> logs = TenantContextHolder.runWithTenant(SolidConstants.PLATFORM_TENANT_ID, () ->
                sysOperLogMapper.selectList(Wrappers.<SysOperLog>lambdaQuery().eq(SysOperLog::getTraceId, traceId)));
        assertThat(logs).hasSize(1);
        assertThat(logs.getFirst().getUserName()).isEqualTo("superadmin");

        assertThat(extensionFacade.listSystemExtensions()).isEmpty();
        assertThat(extensionFacade.resolveTenantGrantedExtensions(
                SolidConstants.PLATFORM_TENANT_ID, List.of("notice")))
                .containsExactly("notice");
        assertThat(extensionFacade.resolveTenantGrantedExtensions(TENANT_ACTIVE_ID, List.of("notice"))).isEmpty();

        assertThat(recipientFacade.listActiveRoleOptions(SolidConstants.PLATFORM_TENANT_ID))
                .anySatisfy(role -> assertThat(role.getRoleKey()).isEqualTo(SolidConstants.SUPER_ADMIN_ROLE));
        assertThat(recipientFacade.listUsersByIds(SolidConstants.PLATFORM_TENANT_ID, List.of(superAdminUserId)))
                .singleElement()
                .satisfies(user -> assertThat(user.getUsername()).isEqualTo("superadmin"));
    }

    @Test
    @DisplayName("应当通过 B27 SameTokenGlobalFilter 拦截无凭证直连，放行合法 SameToken 的本地预签名下载与 readiness")
    void shouldEnforceSameTokenAndAllowPresignedLocalDownloadWithSameToken() throws Exception {
        // 1. 无 SA-SAME-TOKEN 直击系统接口 -> HTTP 200 + code 403
        mockMvc.perform(get("/admin/system/enums/commonStatus"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));

        // 2. 携带合法 SA-SAME-TOKEN 但无登录态 -> 穿透 B27 后由 Sa-Token 返回 401
        String sameToken = SaSameUtil.getToken();
        mockMvc.perform(get("/admin/system/enums/commonStatus")
                        .header(SAME_TOKEN_HEADER, sameToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));

        // 3. 本地存储预签名直链：无 SA-SAME-TOKEN 被拦截 403，携带 SA-SAME-TOKEN 免登录放行返回文件字节
        String objectPath = "avatar/0/1/cloud-sys-test.png";
        storageOperations.upload(objectPath, new ByteArrayInputStream(VALID_PNG_BYTES),
                "image/png", VALID_PNG_BYTES.length);
        String presignedUrl = storageOperations.getPresignedUrl(
                PresignedDownloadRequest.builder()
                        .path(objectPath)
                        .responseContentDisposition("inline")
                        .build()
        ).getUrl();
        URI parsedUri = URI.create(presignedUrl);
        String downloadPathAndQuery = parsedUri.getRawPath() + "?" + parsedUri.getRawQuery();
        assertThat(downloadPathAndQuery).startsWith("/storage/local/download?");

        mockMvc.perform(get(downloadPathAndQuery))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));

        mockMvc.perform(get(downloadPathAndQuery)
                        .header(SAME_TOKEN_HEADER, sameToken))
                .andExpect(status().isOk())
                .andExpect(content().bytes(VALID_PNG_BYTES));

        // 4. /actuator/health/readiness 默认豁免 Same-Token 且包含 readinessState 与 dynamicDatasource
        mockMvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components.readinessState.status").value("UP"))
                .andExpect(jsonPath("$.components.dynamicDatasource.status").value("UP"));
    }

    @Test
    @DisplayName("普通租户停用后直击 /admin/system/** 应当被共享安全护栏注销并返回 101005，超管非法切租户返回 100002 且不断线")
    void shouldKickoutUnavailableOrdinaryTenantWith101005AndRejectInvalidSwitchWith100002() throws Exception {
        String sameToken = SaSameUtil.getToken();
        String ordinaryToken = mintAdminToken(TENANT_ACTIVE_ID, 79001L, "tenant72001", Set.of("tenant_admin"));
        String superToken = mintAdminToken(
                SolidConstants.PLATFORM_TENANT_ID, superAdminUserId, "superadmin", Set.of(SolidConstants.SUPER_ADMIN_ROLE)
        );
        try {
            assertOrdinaryTenantKickoutAfterDisable(sameToken, ordinaryToken);
            assertSuperAdminInvalidSwitchRejectedWithoutKickout(sameToken, superToken);
        } finally {
            LoginHelper.logoutByTokenValue(SolidConstants.ADMIN_LOGIN_TYPE, ordinaryToken);
            LoginHelper.logoutByTokenValue(SolidConstants.ADMIN_LOGIN_TYPE, superToken);
        }
    }

    private void assertOrdinaryTenantKickoutAfterDisable(String sameToken, String ordinaryToken) throws Exception {
        // 1. 正常普通租户访问系统接口 -> 200
        mockMvc.perform(get("/admin/system/enums/commonStatus")
                        .header(SAME_TOKEN_HEADER, sameToken)
                        .header("satoken-admin", ordinaryToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        // 2. 停用普通租户并驱逐状态缓存 -> TenantAvailabilityInterceptor 注销会话并返回 101005
        jdbcTemplate.update("UPDATE sys_tenant SET status = 1 WHERE id = ?", TENANT_ACTIVE_ID);
        tenantStatusCache.evict(TENANT_ACTIVE_ID);
        try {
            mockMvc.perform(get("/admin/system/enums/commonStatus")
                            .header(SAME_TOKEN_HEADER, sameToken)
                            .header("satoken-admin", ordinaryToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(SolidConstants.TENANT_UNAVAILABLE_CODE));

            // 恢复租户后旧 Token 已被注销，返回 401
            jdbcTemplate.update("UPDATE sys_tenant SET status = 0 WHERE id = ?", TENANT_ACTIVE_ID);
            tenantStatusCache.evict(TENANT_ACTIVE_ID);
            mockMvc.perform(get("/admin/system/enums/commonStatus")
                            .header(SAME_TOKEN_HEADER, sameToken)
                            .header("satoken-admin", ordinaryToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(401));
        } finally {
            jdbcTemplate.update("UPDATE sys_tenant SET status = 0 WHERE id = ?", TENANT_ACTIVE_ID);
            tenantStatusCache.evict(TENANT_ACTIVE_ID);
        }
    }

    private void assertSuperAdminInvalidSwitchRejectedWithoutKickout(String sameToken, String superToken)
            throws Exception {
        // 超管非法切换停用租户 -> 100002，自身 0 号会话仍然有效
        mockMvc.perform(get("/admin/system/enums/commonStatus")
                        .header(SAME_TOKEN_HEADER, sameToken)
                        .header("satoken-admin", superToken)
                        .header(SolidConstants.TENANT_HEADER_NAME, String.valueOf(TENANT_DISABLED_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(CommonBizResultCode.INVALID_TENANT_SWITCH.getCode()));

        mockMvc.perform(get("/admin/system/enums/commonStatus")
                        .header(SAME_TOKEN_HEADER, sameToken)
                        .header("satoken-admin", superToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    @Test
    @DisplayName("五档 YAML 配置应当严格对齐停机预算 <=20s、零本地泄露、CORS 关闭、SameToken 与双端口隔离基线")
    void shouldMatchFiveProfileYamlBaselineAndShutdownBudget() throws IOException {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        assertBaseYamlBaseline(loadSingleYaml(loader, "base", "application.yml"));
        assertDevYamlBaseline(loadSingleYaml(loader, "dev", "application-dev.yml"));
        assertProdYamlBaseline(loadSingleYaml(loader, "prod", "application-prod.yml"));
        assertTestAndExampleYamlBaseline(
                loadSingleYaml(loader, "test", "application-test.yml"),
                loadSingleYaml(loader, "example", "application-local.example.yml")
        );
    }

    private static void assertBaseYamlBaseline(PropertySource<?> base) {
        assertThat(base.getProperty("spring.config.import")).isNull();
        assertThat(base.getProperty("spring.application.name")).isEqualTo("ateng-solid-cloud-system");
        assertThat(base.getProperty("server.port")).isEqualTo("${SOLID_SYSTEM_PORT:28102}");
        assertThat(base.getProperty("spring.flyway.locations[0]"))
                .isEqualTo("classpath:db/migration/system/{vendor}");
        assertThat(base.getProperty("spring.flyway.locations[1]"))
                .isNull();
        assertThat(base.getProperty("spring.flyway.table")).isEqualTo("${SOLID_FLYWAY_TABLE:flyway_schema_history}");
        assertThat(base.getProperty("spring.lifecycle.timeout-per-shutdown-phase")).isEqualTo("25s");
        assertThat(base.getProperty("ateng.cloud.nacos.drain-timeout")).isEqualTo("5s");
        assertThat(base.getProperty("ateng.boot.web.shutdown.drain-timeout")).isEqualTo("5s");
        assertThat(base.getProperty("ateng.cloud.dubbo.application.shut-wait")).isEqualTo("10s");
        assertThat(base.getProperty("ateng.boot.async.await-termination")).isEqualTo("15s");
        assertThat(base.getProperty("ateng.boot.async.pools.password-hash.await-termination")).isEqualTo("15s");
        assertThat(base.getProperty("dubbo.application.qos-enable")).isEqualTo(false);
        assertThat(base.getProperty("dubbo.application.register-mode")).isEqualTo("interface");
        assertThat(base.getProperty("dubbo.application.protocol")).isEqualTo("tri");
        assertThat(base.getProperty("dubbo.registry.group")).isEqualTo("${SOLID_NACOS_GROUP:DEFAULT_GROUP}");
        assertThat(base.getProperty("dubbo.registry.register-mode")).isEqualTo("interface");
        assertThat(base.getProperty("dubbo.registry.username")).isEqualTo("${SOLID_NACOS_USERNAME:}");
        assertThat(base.getProperty("dubbo.registry.password")).isEqualTo("${SOLID_NACOS_PASSWORD:}");
        assertThat(base.getProperty("dubbo.registry.parameters.username")).isNull();
        assertThat(base.getProperty("dubbo.registry.parameters.password")).isNull();
        assertThat(base.getProperty("dubbo.registry.use-as-config-center")).isEqualTo(false);
        assertThat(base.getProperty("dubbo.registry.use-as-metadata-center")).isEqualTo(false);
        assertThat(base.getProperty("dubbo.protocol.name")).isEqualTo("tri");
        assertThat(base.getProperty("dubbo.protocol.port")).isEqualTo("${SOLID_DUBBO_PORT:30102}");
        assertThat(base.getProperty("dubbo.protocol.serialization")).isEqualTo("fastjson2");
        assertThat(base.getProperty("ateng.boot.web.cors.enabled")).isEqualTo(false);
        assertThat(base.getProperty("ateng.boot.web.enum.endpoint-enabled")).isEqualTo(false);
        assertThat(base.getProperty("ateng.boot.satoken.super-admin-roles[0]"))
                .isEqualTo(SolidConstants.SUPER_ADMIN_ROLE);
        assertThat(base.getProperty("ateng.boot.satoken.super-admin-roles[1]")).isNull();
        assertThat(base.getProperty("ateng.boot.satoken.same-token.enabled")).isEqualTo(true);
        assertThat(base.getProperty("ateng.boot.satoken.same-token.global-check"))
                .isEqualTo("${SOLID_SAME_TOKEN_GLOBAL_CHECK:true}");
        assertThat(base.getProperty("ateng.boot.storage.s3.presign-endpoint"))
                .isEqualTo("${SOLID_S3_PRESIGN_ENDPOINT:}");
        assertThat(base.getProperty("ateng.cloud.dubbo.same-token.enabled")).isEqualTo(true);
        assertThat(base.getProperty("ateng.cloud.dubbo.same-token.check")).isEqualTo(true);
        assertThat(base.getProperty("ateng.cloud.dubbo.exception.translate-consumer-rpc-exception")).isEqualTo(true);
        assertThat(base.getProperty("management.endpoint.health.group.readiness.include"))
                .isEqualTo("readinessState,dynamicDatasource,redis");
    }

    private static void assertDevYamlBaseline(PropertySource<?> dev) {
        assertThat(dev.getProperty("spring.config.import[0]"))
                .isEqualTo("optional:file:./ateng-solid-cloud/application-cloud-local.yml");
        assertThat(dev.getProperty("spring.config.import[1]"))
                .isEqualTo("optional:file:../application-cloud-local.yml");
        assertThat(dev.getProperty("spring.config.import[2]"))
                .isEqualTo("optional:classpath:application-local.yml");
        assertThat(dev.getProperty("spring.config.import[3]"))
                .isEqualTo("optional:nacos:ateng-solid-common.yaml?group=${SOLID_NACOS_GROUP:DEFAULT_GROUP}");
        assertThat(dev.getProperty("spring.config.import[4]"))
                .isEqualTo("optional:nacos:${spring.application.name}.yaml?group=${SOLID_NACOS_GROUP:DEFAULT_GROUP}");
        assertThat(dev.getProperty("ateng.boot.web.cors.enabled")).isEqualTo(false);
        assertThat(dev.getProperty("management.endpoints.web.exposure.include"))
                .isEqualTo("health,info,prometheus,nacosService");
    }

    private static void assertProdYamlBaseline(PropertySource<?> prod) {
        assertThat(prod.getProperty("spring.cloud.nacos.server-addr")).isEqualTo("${SOLID_NACOS_SERVER}");
        assertThat(prod.getProperty("spring.datasource.driver-class-name")).isEqualTo("${SOLID_DB_DRIVER:}");
        assertThat(prod.getProperty("spring.datasource.url")).isEqualTo("${SOLID_DB_URL}");
        assertThat(prod.getProperty("spring.datasource.username")).isEqualTo("${SOLID_DB_USERNAME}");
        assertThat(prod.getProperty("spring.datasource.password")).isEqualTo("${SOLID_DB_PASSWORD}");
        assertThat(prod.getProperty("spring.data.redis.host")).isEqualTo("${SOLID_REDIS_HOST}");
        assertThat(prod.getProperty("spring.data.redis.password")).isEqualTo("${SOLID_REDIS_PASSWORD}");
        assertThat(prod.getProperty("ateng.boot.mybatis-plus.crypto.secret-key"))
                .isEqualTo("${SOLID_CRYPTO_SECRET_KEY}");
        assertThat(prod.getProperty("ateng.boot.satoken.token.active-timeout"))
                .isEqualTo("${SOLID_SATOKEN_ACTIVE_TIMEOUT:30m}");
        assertThat(prod.getProperty("ateng.boot.mybatis-plus.tenant.enabled"))
                .isEqualTo("${SOLID_TENANT_ENABLED:false}");
        assertThat(prod.getProperty("ateng.solid.tenant.enabled")).isEqualTo("${SOLID_TENANT_ENABLED:false}");
        assertThat(prod.getProperty("ateng.boot.storage.s3.endpoint")).isEqualTo("${SOLID_S3_ENDPOINT}");
        assertThat(prod.getProperty("ateng.boot.storage.s3.presign-endpoint"))
                .isEqualTo("${SOLID_S3_PRESIGN_ENDPOINT:}");
        assertThat(prod.getProperty("ateng.boot.storage.s3.bucket")).isEqualTo("${SOLID_S3_BUCKET}");
        assertThat(prod.getProperty("ateng.boot.storage.s3.access-key")).isEqualTo("${SOLID_S3_ACCESS_KEY}");
        assertThat(prod.getProperty("ateng.boot.storage.s3.secret-key")).isEqualTo("${SOLID_S3_SECRET_KEY}");
        assertThat(prod.getProperty("ateng.boot.storage.s3.region")).isEqualTo("${SOLID_S3_REGION:us-east-1}");
        assertThat(prod.getProperty("ateng.boot.storage.s3.domain")).isEqualTo("${SOLID_S3_DOMAIN:}");
        assertThat(prod.getProperty("ateng.boot.storage.local.base-path"))
                .isEqualTo("${SOLID_STORAGE_LOCAL_PATH:/opt/app/data/storage}");
        assertThat(prod.getProperty("ateng.cloud.nacos.network.fail-on-loopback"))
                .isEqualTo("${SOLID_NACOS_FAIL_ON_LOOPBACK:true}");
        assertThat(prod.getProperty("management.server.port")).isEqualTo("${SOLID_SYSTEM_MANAGEMENT_PORT:29102}");
        assertThat(prod.getProperty("management.server.address")).isEqualTo("${SOLID_MANAGEMENT_ADDRESS:127.0.0.1}");
        assertThat(prod.getProperty("management.endpoints.web.exposure.include"))
                .isEqualTo("${SOLID_ACTUATOR_EXPOSURE_INCLUDE:health,info,prometheus,preStop,nacosService}");
        assertThat(prod.getProperty("management.endpoint.health.show-details"))
                .isEqualTo("${SOLID_ACTUATOR_SHOW_DETAILS:never}");
        assertThat(prod.getProperty("ateng.boot.observability.security.stealth-mode")).isEqualTo(true);
        assertThat(prod.getProperty("ateng.boot.web.cors.enabled")).isEqualTo(false);
    }

    private static void assertTestAndExampleYamlBaseline(PropertySource<?> testYaml, PropertySource<?> example) {
        assertThat(testYaml.getProperty("spring.config.import")).isNull();
        assertThat(testYaml.getProperty("ateng.boot.flyway.vendor.resolve-h2-compatibility-mode")).isEqualTo(true);
        assertThat(testYaml.getProperty("spring.cloud.nacos.discovery.enabled")).isEqualTo(false);
        assertThat(testYaml.getProperty("spring.cloud.nacos.config.enabled")).isEqualTo(false);
        assertThat(testYaml.getProperty("dubbo.registry.address")).isEqualTo("N/A");
        assertThat(testYaml.getProperty("dubbo.protocol.port")).isEqualTo(-1);
        assertThat(testYaml.getProperty("ateng.boot.satoken.same-token.enabled")).isEqualTo(false);
        assertThat(testYaml.getProperty("ateng.boot.satoken.same-token.global-check")).isEqualTo(false);
        assertThat(testYaml.getProperty("ateng.cloud.dubbo.same-token.enabled")).isEqualTo(false);

        assertThat(example.getProperty("spring.cloud.nacos.server-addr"))
                .isEqualTo("${SOLID_NACOS_SERVER:127.0.0.1:8848}");
        assertThat(example.getProperty("spring.datasource.driver-class-name")).isEqualTo("${SOLID_DB_DRIVER:}");
        assertThat(String.valueOf(example.getProperty("spring.datasource.url")))
                .startsWith("${SOLID_DB_URL:jdbc:mysql://YOUR_DB_HOST:3306/ateng_solid?");
        assertThat(example.getProperty("spring.datasource.username"))
                .isEqualTo("${SOLID_DB_USERNAME:YOUR_DB_USERNAME}");
    }

    private static PropertySource<?> loadSingleYaml(YamlPropertySourceLoader loader, String name, String path)
            throws IOException {
        List<PropertySource<?>> sources = loader.load(name, new ClassPathResource(path));
        assertThat(sources).hasSize(1);
        return sources.getFirst();
    }

    private static String mintAdminToken(Long tenantId, Long userId, String username, Set<String> roles) {
        StpLogic stpLogic = LoginHelper.getStpLogic(SolidConstants.ADMIN_LOGIN_TYPE);
        String compositeId = LoginHelper.buildCompositeLoginId(String.valueOf(tenantId), String.valueOf(userId));
        String token = stpLogic.createLoginSession(compositeId);
        LoginUser loginUser = LoginUser.builder()
                .userId(String.valueOf(userId))
                .userAccount(username)
                .userName(username)
                .userType(SolidConstants.ADMIN_LOGIN_TYPE)
                .tenantId(String.valueOf(tenantId))
                .roles(roles)
                .permissions(Collections.emptySet())
                .build();
        stpLogic.getSessionByLoginId(compositeId).set("login_user", JsonUtil.toJsonString(loginUser));
        return token;
    }
}
