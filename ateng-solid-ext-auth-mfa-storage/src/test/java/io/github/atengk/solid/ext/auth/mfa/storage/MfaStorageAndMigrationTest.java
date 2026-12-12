package io.github.atengk.solid.ext.auth.mfa.storage;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.util.PasswordUtil;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.mfa.enums.MfaReplayFailurePolicy;
import io.github.atengk.boot.mfa.enums.TotpAlgorithm;
import io.github.atengk.boot.mfa.exception.MfaResultCode;
import io.github.atengk.boot.mfa.properties.MfaProperties;
import io.github.atengk.boot.mfa.replay.InMemoryMfaReplayGuard;
import io.github.atengk.boot.mfa.replay.MfaReplayGuard;
import io.github.atengk.boot.mfa.replay.RedisMfaReplayGuard;
import io.github.atengk.boot.mfa.template.MfaTemplate;
import io.github.atengk.boot.mybatisplus.handler.EncryptTypeHandler;
import io.github.atengk.boot.mybatisplus.handler.StrictEncryptTypeHandler;
import io.github.atengk.boot.mybatisplus.properties.MybatisPlusProperties;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.event.UserDeletedEvent;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.ext.auth.mfa.api.command.CompleteForcedMfaSetupCommand;
import io.github.atengk.solid.ext.auth.mfa.api.command.VerifyRecoveryCodeCommand;
import io.github.atengk.solid.ext.auth.mfa.api.command.VerifyTotpCommand;
import io.github.atengk.solid.ext.auth.mfa.api.dto.CompleteForcedMfaSetupResultDTO;
import io.github.atengk.solid.ext.auth.mfa.api.dto.MfaUserStatusDTO;
import io.github.atengk.solid.ext.auth.mfa.api.dto.MfaVerifyOutcomeDTO;
import io.github.atengk.solid.ext.auth.mfa.api.enums.MfaEnforcePolicy;
import io.github.atengk.solid.ext.auth.mfa.api.enums.MfaVerifyFailureCode;
import io.github.atengk.solid.ext.auth.mfa.api.properties.SolidExtAuthMfaProperties;
import io.github.atengk.solid.ext.auth.mfa.api.result.ExtAuthMfaResultCode;
import io.github.atengk.solid.ext.auth.mfa.storage.autoconfigure.ExtAuthMfaStorageAutoConfiguration;
import io.github.atengk.solid.ext.auth.mfa.storage.entity.ExtUserMfa;
import io.github.atengk.solid.ext.auth.mfa.storage.entity.ExtUserMfaRecovery;
import io.github.atengk.solid.ext.auth.mfa.storage.guard.ExtAuthMfaStorageProdFailFastGuard;
import io.github.atengk.solid.ext.auth.mfa.storage.listener.MfaUserDeletedListener;
import io.github.atengk.solid.ext.auth.mfa.storage.mapper.ExtUserMfaMapper;
import io.github.atengk.solid.ext.auth.mfa.storage.mapper.ExtUserMfaRecoveryMapper;
import io.github.atengk.solid.ext.auth.mfa.storage.request.MfaAdminPageQuery;
import io.github.atengk.solid.ext.auth.mfa.storage.request.MfaBindConfirmRequest;
import io.github.atengk.solid.ext.auth.mfa.storage.request.MfaSelfVerifyRequest;
import io.github.atengk.solid.ext.auth.mfa.storage.service.MfaAdminService;
import io.github.atengk.solid.ext.auth.mfa.storage.service.MfaCredentialStorageService;
import io.github.atengk.solid.ext.auth.mfa.storage.service.MfaPersonalService;
import io.github.atengk.solid.ext.auth.mfa.storage.support.MfaBindSessionStore;
import io.github.atengk.solid.ext.auth.mfa.storage.support.MfaSensitiveOpLimiter;
import io.github.atengk.solid.ext.auth.mfa.storage.support.MfaStorageAccessSupport;
import io.github.atengk.solid.ext.auth.mfa.storage.vo.MfaAdminRecordVO;
import io.github.atengk.solid.ext.auth.mfa.storage.vo.MfaBindInitVO;
import io.github.atengk.solid.ext.auth.mfa.storage.vo.MfaRecoveryCodesVO;
import io.github.atengk.solid.ext.auth.mfa.storage.vo.PersonalMfaStatusVO;
import io.github.atengk.solid.system.api.dto.AdminAuthUserDTO;
import io.github.atengk.solid.system.api.dto.TenantAuthDTO;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import io.github.atengk.solid.system.api.service.RemoteRecipientService;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.env.MockEnvironment;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@code ext-auth-mfa-storage} 双库 Flyway 迁移、{@link StrictEncryptTypeHandler} 严格解密守卫、
 * CAS 并发防双花、个人中心越权/强制策略防线、管理台强退与 {@code prod} 守卫单元测试。
 *
 * @author Ateng
 * @since 2026-12-11
 */
@ExtendWith(MockitoExtension.class)
class MfaStorageAndMigrationTest {

    @Mock
    private ExtUserMfaMapper extUserMfaMapper;

    @Mock
    private ExtUserMfaRecoveryMapper extUserMfaRecoveryMapper;

    @Mock
    private RemoteUserService remoteUserService;

    @Mock
    private RemotePermissionService remotePermissionService;

    @Mock
    private RemoteRecipientService remoteRecipientService;

    @Mock
    private RemoteTenantService remoteTenantService;

    private MfaTemplate mfaTemplate;
    private SolidExtAuthMfaProperties mfaProperties;
    private MfaCredentialStorageService credentialStorageService;

    @BeforeAll
    static void initMybatisTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, ExtUserMfa.class);
        TableInfoHelper.initTableInfo(assistant, ExtUserMfaRecovery.class);
    }

    @BeforeEach
    void setUp() {
        mfaTemplate = new MfaTemplate();
        mfaProperties = new SolidExtAuthMfaProperties();
        mfaProperties.setEnabled(true);
        credentialStorageService = new MfaCredentialStorageService(
                extUserMfaMapper,
                extUserMfaRecoveryMapper,
                mfaTemplate
        );
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
        EncryptTypeHandler.setGlobalSecretKey(null);
    }

    @Test
    @DisplayName("MySQL 与 PostgreSQL 双库 Flyway 迁移脚本应在 H2 双模下建表成功并幂等写入 54000~54002 菜单种子")
    void shouldMigrateMysqlAndPostgresqlSchemasAndSeedMenusIdempotently() {
        ExtAuthMfaStorageAutoConfiguration autoConfiguration = new ExtAuthMfaStorageAutoConfiguration();
        var descriptor = autoConfiguration.extAuthMfaDescriptor();
        assertThat(descriptor.getExtensionId()).isEqualTo("auth-mfa");
        assertThat(descriptor.exposeBeforeLogin()).isFalse();
        assertThat(descriptor.isMonolithOnlyForFrontend()).isFalse();
        assertThat(descriptor.isTenantPackageGated()).isFalse();

        FlywayModuleRegistration registration = autoConfiguration.extAuthMfaFlywayRegistration();
        assertThat(registration.getName()).isEqualTo("ext_auth_mfa");
        assertThat(registration.getTable()).isEqualTo("flyway_schema_history_ext_auth_mfa");
        assertThat(registration.getOrder()).isEqualTo(140);

        verifyFlywayDialect(
                "jdbc:h2:mem:ext_auth_mfa_mysql;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "classpath:db/migration/ext_auth_mfa/mysql",
                registration.getTable()
        );
        verifyFlywayDialect(
                "jdbc:h2:mem:ext_auth_mfa_pg;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "classpath:db/migration/ext_auth_mfa/postgresql",
                registration.getTable()
        );
    }

    private void verifyFlywayDialect(String jdbcUrl, String location, String historyTable) {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(jdbcUrl, "sa", "");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS sys_menu (
                    id BIGINT NOT NULL PRIMARY KEY,
                    parent_id BIGINT NOT NULL,
                    menu_type VARCHAR(1) NOT NULL,
                    title VARCHAR(64) NOT NULL,
                    name VARCHAR(64),
                    path VARCHAR(255),
                    component VARCHAR(255),
                    redirect VARCHAR(255),
                    perms VARCHAR(100),
                    icon VARCHAR(100),
                    sort INT NOT NULL,
                    visible INT NOT NULL,
                    status INT NOT NULL,
                    keep_alive INT NOT NULL,
                    is_external INT NOT NULL,
                    platform_only INT NOT NULL,
                    create_by VARCHAR(64) NOT NULL,
                    create_time TIMESTAMP NOT NULL,
                    update_by VARCHAR(64) NOT NULL,
                    update_time TIMESTAMP NOT NULL,
                    deleted BIGINT NOT NULL DEFAULT 0
                )
                """);

        Flyway flyway = Flyway.configure()
                .dataSource(dataSource)
                .locations(location)
                .table(historyTable)
                .baselineOnMigrate(true)
                .baselineVersion("0")
                .load();
        flyway.migrate();

        Integer tableCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables WHERE LOWER(table_name) IN ('ext_user_mfa', 'ext_user_mfa_recovery')",
                Integer.class
        );
        assertThat(tableCount).isEqualTo(2);

        List<Long> menuIds = jdbc.queryForList(
                "SELECT id FROM sys_menu WHERE id BETWEEN 54000 AND 54002 ORDER BY id",
                Long.class
        );
        assertThat(menuIds).containsExactly(54000L, 54001L, 54002L);
        String listPerms = jdbc.queryForObject("SELECT perms FROM sys_menu WHERE id = 54001", String.class);
        String resetPerms = jdbc.queryForObject("SELECT perms FROM sys_menu WHERE id = 54002", String.class);
        assertThat(listPerms).isEqualTo("ext:auth-mfa:list");
        assertThat(resetPerms).isEqualTo("ext:auth-mfa:reset");
    }

    @Test
    @DisplayName("StrictEncryptTypeHandler 在密钥错配导致解密失败时应当快速抛出 IllegalStateException")
    void shouldFailFastWhenStrictEncryptDecryptionKeyMismatches() {
        EncryptTypeHandler.setGlobalSecretKey("Key-Alpha-32-Byte-Secret-Value!!");
        String cipher = EncryptTypeHandler.encrypt("JBSWY3DPEHPK3PXP");

        EncryptTypeHandler.setGlobalSecretKey("Key-Beta-32-Byte-Secret-Value!!!");
        assertThatThrownBy(() -> EncryptTypeHandler.decrypt(cipher, true))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("verifyTotp / verifyAndConsumeRecoveryCode / completeForcedSetup 应遵循 CAS 防双花与状态映射")
    void shouldEnforceTotpVerificationRecoveryCasAndDuplicateConstraint() {
        String secret = mfaTemplate.generateSecret();
        ExtUserMfa stored = new ExtUserMfa();
        stored.setId(9001L);
        stored.setTenantId(0L);
        stored.setUserId(101L);
        stored.setTotpSecret(secret);
        stored.setTotpAlgorithm(TotpAlgorithm.SHA1.getCode());
        stored.setTotpDigits(6);
        stored.setTotpPeriod(30);
        stored.setBoundTime(LocalDateTime.now().minusDays(1));

        when(extUserMfaMapper.selectOne(any())).thenReturn(stored);
        when(extUserMfaRecoveryMapper.selectCount(any())).thenReturn(8L);

        MfaUserStatusDTO status = credentialStorageService.getStatus(0L, 101L);
        assertThat(status.isEnabled()).isTrue();
        assertThat(status.getRemainingRecoveryCodes()).isEqualTo(8);

        String validCode = mfaTemplate.generateTotpCode(secret, Instant.now());
        MfaVerifyOutcomeDTO okOutcome = credentialStorageService.verifyTotp(
                VerifyTotpCommand.builder().tenantId(0L).userId(101L).code(validCode).build()
        );
        assertThat(okOutcome.isVerified()).isTrue();
        assertThat(okOutcome.getFailureCode()).isEqualTo(MfaVerifyFailureCode.NONE);
        verify(extUserMfaMapper).update(isNull(), any());

        MfaVerifyOutcomeDTO replayOutcome = credentialStorageService.verifyTotp(
                VerifyTotpCommand.builder().tenantId(0L).userId(101L).code(validCode).build()
        );
        assertThat(replayOutcome.isVerified()).isFalse();
        assertThat(replayOutcome.getFailureCode()).isEqualTo(MfaVerifyFailureCode.TOTP_REPLAYED);

        // Fail-Closed 防重放不可用时返回 REPLAY_GUARD_UNAVAILABLE
        MfaTemplate brokenTemplate = mock(MfaTemplate.class);
        when(brokenTemplate.verifyTotp(any(), any(), any(), any(), any()))
                .thenThrow(new BusinessException(MfaResultCode.REPLAY_GUARD_UNAVAILABLE));
        MfaCredentialStorageService brokenService = new MfaCredentialStorageService(
                extUserMfaMapper, extUserMfaRecoveryMapper, brokenTemplate
        );
        MfaVerifyOutcomeDTO unavailableOutcome = brokenService.verifyTotp(
                VerifyTotpCommand.builder().tenantId(0L).userId(101L).code("123456").build()
        );
        assertThat(unavailableOutcome.getFailureCode()).isEqualTo(MfaVerifyFailureCode.REPLAY_GUARD_UNAVAILABLE);

        // 恢复码 CAS 并发冲突影响行 0 时拒止
        var batch = mfaTemplate.generateRecoveryCodes();
        ExtUserMfaRecovery row = new ExtUserMfaRecovery();
        row.setId(5001L);
        row.setTenantId(0L);
        row.setUserId(101L);
        row.setCodeHash(batch.hashedCodes().getFirst());
        row.setUsed(0);
        when(extUserMfaRecoveryMapper.selectList(any())).thenReturn(List.of(row));
        when(extUserMfaRecoveryMapper.update(isNull(), any())).thenReturn(0);

        MfaVerifyOutcomeDTO raceOutcome = credentialStorageService.verifyAndConsumeRecoveryCode(
                VerifyRecoveryCodeCommand.builder()
                        .tenantId(0L)
                        .userId(101L)
                        .recoveryCode(batch.plainCodes().getFirst())
                        .build()
        );
        assertThat(raceOutcome.isVerified()).isFalse();
        assertThat(raceOutcome.getFailureCode()).isEqualTo(MfaVerifyFailureCode.RECOVERY_CODE_INVALID);

        // completeForcedSetup 唯一键冲突应转译为 115006 MFA_ALREADY_BOUND
        when(extUserMfaMapper.selectOne(any())).thenReturn(null);
        when(extUserMfaMapper.insert(any(ExtUserMfa.class))).thenThrow(new DuplicateKeyException("uk_ext_user_mfa"));
        String freshSecret = mfaTemplate.generateSecret();
        String freshCode = mfaTemplate.generateTotpCode(freshSecret, Instant.now());
        CompleteForcedMfaSetupCommand forcedCmd = CompleteForcedMfaSetupCommand.builder()
                .tenantId(0L)
                .userId(202L)
                .totpSecret(freshSecret)
                .totpAlgorithm("SHA1")
                .totpDigits(6)
                .totpPeriod(30)
                .code(freshCode)
                .build();
        assertThatThrownBy(() -> credentialStorageService.completeForcedSetup(forcedCmd))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtAuthMfaResultCode.MFA_ALREADY_BOUND.getCode());
    }

    @Test
    @DisplayName("MfaPersonalService 应免疫超管观察态锁定 ownerTenantId、强制策略禁解绑、二选一核验与限流")
    @SuppressWarnings("unchecked")
    void shouldIsolateOwnerTenantEnforcePolicyAndRateLimitInPersonalService() {
        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        SolidTenantProperties tenantProps = new SolidTenantProperties();
        tenantProps.setEnabled(true);
        beanFactory.addBean("solidTenantProperties", tenantProps);
        beanFactory.addBean("remoteTenantService", remoteTenantService);

        MfaStorageAccessSupport accessSupport = new MfaStorageAccessSupport(
                beanFactory.getBeanProvider(SolidTenantProperties.class),
                beanFactory.getBeanProvider(RemoteTenantService.class)
        );
        MfaBindSessionStore bindSessionStore = new MfaBindSessionStore(
                beanFactory.getBeanProvider(StringRedisTemplate.class),
                mfaProperties
        );
        MfaSensitiveOpLimiter sensitiveOpLimiter = new MfaSensitiveOpLimiter(
                beanFactory.getBeanProvider(StringRedisTemplate.class),
                mfaProperties
        );
        MfaPersonalService personalService = new MfaPersonalService(
                accessSupport,
                credentialStorageService,
                bindSessionStore,
                sensitiveOpLimiter,
                mfaTemplate,
                mfaProperties,
                remoteUserService,
                remotePermissionService
        );

        // 模拟超管归属 0 租户但正在跨租户观察 2001 租户
        TenantContextHolder.runWithTenant(2001L, () -> {
            try (MockedStatic<LoginHelper> mockedHelper = mockStatic(LoginHelper.class)) {
                mockedHelper.when(() -> LoginHelper.isLogin(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(true);
                mockedHelper.when(() -> LoginHelper.getUserIdAsLong(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(1L);
                mockedHelper.when(() -> LoginHelper.getTenantId(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn("0");

                when(remoteUserService.getAuthUserById(0L, 1L)).thenReturn(
                        AdminAuthUserDTO.builder()
                                .userId(1L)
                                .tenantId(0L)
                                .username("superadmin")
                                .passwordHash(PasswordUtil.hash("CorrectPwd@2026"))
                                .build()
                );
                when(remoteTenantService.getTenantById(0L)).thenReturn(
                        TenantAuthDTO.builder().tenantId(0L).tenantCode("000000").build()
                );

                // 初始化绑定使用归属租户 0 与 000000 标签
                MfaBindInitVO initVO = personalService.initPersonalBind();
                assertThat(initVO.getAccount()).isEqualTo("superadmin@000000");
                assertThat(initVO.toString()).doesNotContain(initVO.getSecret()).doesNotContain(initVO.getBindToken());

                String code = mfaTemplate.generateTotpCode(initVO.getSecret(), Instant.now());
                MfaBindConfirmRequest confirmReq = new MfaBindConfirmRequest();
                confirmReq.setBindToken(initVO.getBindToken());
                confirmReq.setTotpCode(code);

                when(extUserMfaMapper.selectOne(any())).thenReturn(null);
                MfaRecoveryCodesVO codesVO = personalService.confirmPersonalBind(confirmReq);
                assertThat(codesVO.getRecoveryCodes()).hasSize(8);

                // 命中 SUPER_ADMIN_ONLY 时禁止自助解绑 (115009)
                ExtUserMfa activeRow = new ExtUserMfa();
                activeRow.setId(10L);
                activeRow.setTenantId(0L);
                activeRow.setUserId(1L);
                activeRow.setTotpSecret(initVO.getSecret());
                activeRow.setTotpAlgorithm("SHA1");
                activeRow.setTotpDigits(6);
                activeRow.setTotpPeriod(30);
                when(extUserMfaMapper.selectOne(any())).thenReturn(activeRow);
                mfaProperties.setEnforcePolicy(MfaEnforcePolicy.SUPER_ADMIN_ONLY);
                when(remotePermissionService.getRoleKeysByUserId(0L, 1L))
                        .thenReturn(List.of(SolidConstants.SUPER_ADMIN_ROLE));

                PersonalMfaStatusVO statusVO = personalService.getPersonalStatus();
                assertThat(statusVO.isEnforceRequired()).isTrue();
                assertThat(statusVO.isCanSelfUnbind()).isFalse();

                MfaSelfVerifyRequest unbindReq = new MfaSelfVerifyRequest();
                unbindReq.setVerifyMode("password");
                unbindReq.setVerifyCode("CorrectPwd@2026");
                assertThatThrownBy(() -> personalService.unbindPersonalMfa(unbindReq))
                        .isInstanceOf(BusinessException.class)
                        .extracting(ex -> ((BusinessException) ex).getCode())
                        .isEqualTo(ExtAuthMfaResultCode.MFA_SELF_UNBIND_FORBIDDEN.getCode());

                // 错误密码重试上限触发 115010 -> 115014
                MfaSelfVerifyRequest wrongReq = new MfaSelfVerifyRequest();
                wrongReq.setVerifyMode("password");
                wrongReq.setVerifyCode("WrongPwd@999");
                for (int i = 0; i < 4; i++) {
                    assertThatThrownBy(() -> personalService.regenerateRecoveryCodes(wrongReq))
                            .isInstanceOf(BusinessException.class)
                            .extracting(ex -> ((BusinessException) ex).getCode())
                            .isEqualTo(ExtAuthMfaResultCode.MFA_SECONDARY_VERIFY_FAILED.getCode());
                }
                assertThatThrownBy(() -> personalService.regenerateRecoveryCodes(wrongReq))
                        .isInstanceOf(BusinessException.class)
                        .extracting(ex -> ((BusinessException) ex).getCode())
                        .isEqualTo(ExtAuthMfaResultCode.MFA_SENSITIVE_OP_LOCKED.getCode());

                mockedHelper.verify(() -> LoginHelper.logoutByLoginType(any(), any()), never());
            }
        });
    }

    @Test
    @DisplayName("MfaAdminService 应拦截自重置(115011)、非平台超管越权重置(115012)，重置成功强退在线会话；UserDeletedListener 同库联删")
    @SuppressWarnings("unchecked")
    void shouldProtectAdminResetAndCascadeDeleteOnUserDeletedEvent() {
        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        MfaStorageAccessSupport accessSupport = new MfaStorageAccessSupport(
                beanFactory.getBeanProvider(SolidTenantProperties.class),
                beanFactory.getBeanProvider(RemoteTenantService.class)
        );
        MfaAdminService adminService = new MfaAdminService(
                accessSupport,
                credentialStorageService,
                mfaProperties,
                remoteUserService,
                remotePermissionService,
                remoteRecipientService
        );

        try (MockedStatic<LoginHelper> mockedHelper = mockStatic(LoginHelper.class)) {
            mockedHelper.when(() -> LoginHelper.isLogin(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(true);
            mockedHelper.when(() -> LoginHelper.getUserIdAsLong(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(10L);
            mockedHelper.when(() -> LoginHelper.getTenantId(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn("2001");
            mockedHelper.when(() -> LoginHelper.buildCompositeLoginId("2001", "20")).thenReturn("2001:20");

            // 1. 禁止台账自重置 (115011)
            assertThatThrownBy(() -> adminService.resetUserMfa(10L))
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getCode())
                    .isEqualTo(ExtAuthMfaResultCode.MFA_ADMIN_SELF_RESET_FORBIDDEN.getCode());

            // 2. 禁止非平台超管重置持有 super_admin 角色的目标账号 (115012)
            when(remoteUserService.getAuthUserById(2001L, 20L))
                    .thenReturn(AdminAuthUserDTO.builder().userId(20L).tenantId(2001L).username("root").build());
            when(remotePermissionService.getRoleKeysByUserId(2001L, 20L))
                    .thenReturn(List.of(SolidConstants.SUPER_ADMIN_ROLE));
            assertThatThrownBy(() -> adminService.resetUserMfa(20L))
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getCode())
                    .isEqualTo(ExtAuthMfaResultCode.MFA_ADMIN_RESET_SUPER_ADMIN_FORBIDDEN.getCode());

            // 3. 合法管理员重置普通用户：删凭据并强退在线会话
            when(remotePermissionService.getRoleKeysByUserId(2001L, 20L))
                    .thenReturn(List.of("admin"));
            ExtUserMfa targetCred = new ExtUserMfa();
            targetCred.setId(88L);
            targetCred.setTenantId(2001L);
            targetCred.setUserId(20L);
            when(extUserMfaMapper.selectOne(any())).thenReturn(targetCred);
            when(extUserMfaMapper.deleteByIds(List.of(88L))).thenReturn(1);

            adminService.resetUserMfa(20L);
            verify(extUserMfaRecoveryMapper).delete(any());
            mockedHelper.verify(() -> LoginHelper.logoutByLoginType(SolidConstants.ADMIN_LOGIN_TYPE, "2001:20"));

            // 4. 关键词筛选为空候选用例不回表直接返回空分页
            when(remoteRecipientService.listActiveUserOptions(2001L, "nobody", 200)).thenReturn(Collections.emptyList());
            MfaAdminPageQuery query = new MfaAdminPageQuery();
            query.setKeyword("nobody");
            PageResult<MfaAdminRecordVO> emptyPage = adminService.pageAdminRecords(query);
            assertThat(emptyPage.getRecords()).isEmpty();
            assertThat(emptyPage.getTotal()).isZero();
        }

        // UserDeletedEvent 同库联删校验
        MfaTemplate spyTemplate = mock(MfaTemplate.class);
        MfaCredentialStorageService listenerStorage = new MfaCredentialStorageService(
                extUserMfaMapper, extUserMfaRecoveryMapper, spyTemplate
        );
        MfaUserDeletedListener listener = new MfaUserDeletedListener(listenerStorage);
        ExtUserMfa deletedRow = new ExtUserMfa();
        deletedRow.setId(77L);
        when(extUserMfaMapper.selectList(any())).thenReturn(List.of(deletedRow));

        listener.onUserDeleted(UserDeletedEvent.builder()
                .tenantId(0L)
                .userIds(List.of(101L))
                .build());
        verify(extUserMfaMapper).deleteByIds(List.of(77L));
        verify(spyTemplate).clearReplayState("0:101");
    }

    @Test
    @DisplayName("ExtAuthMfaStorageProdFailFastGuard 在 prod 下应对内存防重放、FAIL_OPEN 与非法加密密钥执行硬阻断")
    void shouldFailFastOnInsecureProductionConfigurationInStorageGuard() {
        MockEnvironment prodEnv = new MockEnvironment().withProperty("dummy", "1");
        prodEnv.setActiveProfiles("prod");
        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("mfaTemplate", mfaTemplate);

        MfaProperties bootProps = new MfaProperties();
        MybatisPlusProperties mpProps = new MybatisPlusProperties();
        mpProps.getCrypto().setSecretKey("Valid32ByteAesSecretKeyForProd!!");
        beanFactory.addBean("mfaProperties", bootProps);
        beanFactory.addBean("mybatisPlusProperties", mpProps);
        beanFactory.addBean("mfaReplayGuard", new InMemoryMfaReplayGuard());

        ExtAuthMfaStorageProdFailFastGuard guard = new ExtAuthMfaStorageProdFailFastGuard(
                mfaProperties,
                prodEnv,
                beanFactory,
                beanFactory.getBeanProvider(MfaTemplate.class),
                beanFactory.getBeanProvider(MfaReplayGuard.class),
                beanFactory.getBeanProvider(MfaProperties.class),
                beanFactory.getBeanProvider(MybatisPlusProperties.class)
        );

        // 1. 缺少 StringRedisTemplate 阻断
        assertThatThrownBy(guard::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("StringRedisTemplate");

        // 2. 退化使用 InMemoryMfaReplayGuard 阻断
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        beanFactory.addBean("stringRedisTemplate", redisTemplate);
        assertThatThrownBy(guard::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("RedisMfaReplayGuard");

        // 3. failure-policy = FAIL_OPEN 阻断
        StaticListableBeanFactory validBeanFactory = new StaticListableBeanFactory();
        validBeanFactory.addBean("stringRedisTemplate", redisTemplate);
        validBeanFactory.addBean("mfaTemplate", mfaTemplate);
        validBeanFactory.addBean("mfaReplayGuard", new RedisMfaReplayGuard(redisTemplate));
        bootProps.getReplay().setFailurePolicy(MfaReplayFailurePolicy.FAIL_OPEN);
        validBeanFactory.addBean("mfaProperties", bootProps);
        validBeanFactory.addBean("mybatisPlusProperties", mpProps);

        ExtAuthMfaStorageProdFailFastGuard policyGuard = new ExtAuthMfaStorageProdFailFastGuard(
                mfaProperties,
                prodEnv,
                validBeanFactory,
                validBeanFactory.getBeanProvider(MfaTemplate.class),
                validBeanFactory.getBeanProvider(MfaReplayGuard.class),
                validBeanFactory.getBeanProvider(MfaProperties.class),
                validBeanFactory.getBeanProvider(MybatisPlusProperties.class)
        );
        assertThatThrownBy(policyGuard::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("FAIL_CLOSED");

        // 4. 占位符或非法长度加密密钥阻断
        bootProps.getReplay().setFailurePolicy(MfaReplayFailurePolicy.FAIL_CLOSED);
        mpProps.getCrypto().setSecretKey("YOUR_CRYPTO_SECRET_KEY");
        assertThatThrownBy(policyGuard::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("占位符");

        mpProps.getCrypto().setSecretKey("short-key");
        assertThatThrownBy(policyGuard::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("16 / 24 / 32");

        // 5. 全项合规通过
        mpProps.getCrypto().setSecretKey("Valid32ByteAesSecretKeyForProd!!");
        policyGuard.validate();
    }
}
