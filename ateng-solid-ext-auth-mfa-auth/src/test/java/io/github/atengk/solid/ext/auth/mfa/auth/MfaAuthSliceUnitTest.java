package io.github.atengk.solid.ext.auth.mfa.auth;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.mfa.template.MfaTemplate;
import io.github.atengk.boot.satoken.model.ChallengeFailureResult;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.spi.auth.AuthChallengeContext;
import io.github.atengk.solid.common.spi.auth.AuthChallengeDecision;
import io.github.atengk.solid.common.spi.auth.AuthGrantCommand;
import io.github.atengk.solid.common.spi.auth.AuthKernelSupport;
import io.github.atengk.solid.common.spi.auth.AuthenticatedPrincipal;
import io.github.atengk.solid.common.spi.auth.LoginLockedException;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.auth.mfa.api.dto.CompleteForcedMfaSetupResultDTO;
import io.github.atengk.solid.ext.auth.mfa.api.dto.MfaUserStatusDTO;
import io.github.atengk.solid.ext.auth.mfa.api.dto.MfaVerifyOutcomeDTO;
import io.github.atengk.solid.ext.auth.mfa.api.enums.MfaEnforcePolicy;
import io.github.atengk.solid.ext.auth.mfa.api.enums.MfaVerifyFailureCode;
import io.github.atengk.solid.ext.auth.mfa.api.properties.SolidExtAuthMfaProperties;
import io.github.atengk.solid.ext.auth.mfa.api.result.ExtAuthMfaResultCode;
import io.github.atengk.solid.ext.auth.mfa.api.service.RemoteMfaCredentialService;
import io.github.atengk.solid.ext.auth.mfa.auth.autoconfigure.ExtAuthMfaAuthAutoConfiguration;
import io.github.atengk.solid.ext.auth.mfa.auth.evaluator.MfaAuthChallengeEvaluator;
import io.github.atengk.solid.ext.auth.mfa.auth.grant.MfaAuthGrantHandler;
import io.github.atengk.solid.ext.auth.mfa.auth.guard.ExtAuthMfaAuthProdFailFastGuard;
import io.github.atengk.solid.ext.auth.mfa.auth.request.MfaSetupInitRequest;
import io.github.atengk.solid.ext.auth.mfa.auth.service.ExtAuthMfaSetupService;
import io.github.atengk.solid.ext.auth.mfa.auth.store.MfaChallengePayload;
import io.github.atengk.solid.ext.auth.mfa.auth.store.MfaChallengeStage;
import io.github.atengk.solid.ext.auth.mfa.auth.store.MfaChallengeStore;
import io.github.atengk.solid.ext.auth.mfa.auth.store.MfaSetupSecretPayload;
import io.github.atengk.solid.ext.auth.mfa.auth.vo.MfaSetupInitVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.env.MockEnvironment;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@code ext-auth-mfa-auth} 无库认证切片单元测试，覆盖挑战存储原子自毁与幂等密钥、
 * 策略评估与防绕过锁、二阶段回流核验/强制首绑闭环、{@code prod} 守卫及扩展描述符契约。
 *
 * @author Ateng
 * @since 2026-12-11
 */
@ExtendWith(MockitoExtension.class)
class MfaAuthSliceUnitTest {

    @Mock
    private AuthKernelSupport authKernelSupport;

    @Mock
    private RemoteMfaCredentialService remoteMfaCredentialService;

    private SolidExtAuthMfaProperties mfaProperties;
    private MfaTemplate mfaTemplate;
    private StaticListableBeanFactory emptyBeanFactory;
    private MfaChallengeStore challengeStore;

    @BeforeEach
    void setUp() {
        mfaProperties = new SolidExtAuthMfaProperties();
        mfaProperties.setEnabled(true);
        mfaTemplate = new MfaTemplate();
        emptyBeanFactory = new StaticListableBeanFactory();
        challengeStore = new MfaChallengeStore(
                emptyBeanFactory.getBeanProvider(StringRedisTemplate.class),
                mfaProperties
        );
    }

    @Test
    @DisplayName("MfaChallengeStore 应在 5 次失败后原子自毁挑战并联动清理首绑密钥，Redis 异常严格 Fail-Closed")
    void shouldSelfDestructOnMaxAttemptsAndFailClosedOnRedisError() {
        MfaChallengePayload payload = MfaChallengePayload.builder()
                .stage(MfaChallengeStage.SETUP)
                .tenantId(0L)
                .userId(101L)
                .username("alice")
                .loginType(SolidConstants.ADMIN_LOGIN_TYPE)
                .build();
        String token = challengeStore.createChallenge(payload, 5, Duration.ofMinutes(10));

        MfaSetupSecretPayload first = challengeStore.getOrCreateSetupSecret(token, 600L, () ->
                MfaSetupSecretPayload.builder()
                        .totpSecret("JBSWY3DPEHPK3PXP")
                        .otpauthUri("otpauth://totp/Ateng%20Solid:alice?secret=JBSWY3DPEHPK3PXP")
                        .issuer("Ateng Solid")
                        .account("alice")
                        .totpAlgorithm("SHA1")
                        .totpDigits(6)
                        .totpPeriod(30)
                        .build()
        );
        MfaSetupSecretPayload second = challengeStore.getOrCreateSetupSecret(token, 595L, () -> {
            throw new AssertionError("同一 SETUP 挑战不应重复生成新密钥");
        });
        assertThat(second.getTotpSecret()).isEqualTo(first.getTotpSecret());

        for (int i = 0; i < 4; i++) {
            ChallengeFailureResult r = challengeStore.recordFailureAndConsumeIfExhausted(token);
            assertThat(r.isRecorded()).isTrue();
            assertThat(challengeStore.getSetupSecret(token)).isNotNull();
        }
        ChallengeFailureResult fifth = challengeStore.recordFailureAndConsumeIfExhausted(token);
        assertThat(fifth.isExhausted()).isTrue();
        assertThat(challengeStore.inspect(token)).isNull();
        assertThat(challengeStore.getSetupSecret(token)).isNull();

        // Redis 存在但通信异常时严格抛 115002 Fail-Closed，严禁静默降级
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        StringRedisTemplate brokenRedis = mock(StringRedisTemplate.class);
        when(brokenRedis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenThrow(new RedisConnectionFailureException("redis down"));

        StaticListableBeanFactory redisBeanFactory = new StaticListableBeanFactory();
        redisBeanFactory.addBean("stringRedisTemplate", brokenRedis);
        MfaChallengeStore redisBackedStore = new MfaChallengeStore(
                redisBeanFactory.getBeanProvider(StringRedisTemplate.class),
                mfaProperties
        );
        assertThatThrownBy(() -> redisBackedStore.getOrCreateSetupSecret("tkt-redis", 300L, () -> first))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtAuthMfaResultCode.MFA_CHALLENGE_INVALID.getCode());
    }

    @Test
    @DisplayName("MfaAuthChallengeEvaluator 应准确裁决豁免、101004 锁拦截、三档强制策略与 preservedExtras 封存")
    void shouldEvaluateExemptionsLocksAndThreeEnforcePoliciesAccurately() {
        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("remoteMfaCredentialService", remoteMfaCredentialService);
        MfaAuthChallengeEvaluator evaluator = new MfaAuthChallengeEvaluator(
                mfaProperties,
                authKernelSupport,
                challengeStore,
                beanFactory.getBeanProvider(RemoteMfaCredentialService.class)
        );

        AuthenticatedPrincipal adminPrincipal = AuthenticatedPrincipal.builder()
                .userId(101L)
                .tenantId(2001L)
                .tenantCode("T2001")
                .tenantName("租户A")
                .username("alice")
                .nickname("爱丽丝")
                .loginType(SolidConstants.ADMIN_LOGIN_TYPE)
                .roles(List.of("admin"))
                .build();

        // 1. exempt-grant-types 大小写不敏感豁免
        mfaProperties.setExemptGrantTypes(List.of("SOCIAL"));
        AuthChallengeDecision exemptDecision = evaluator.evaluate(AuthChallengeContext.builder()
                .command(AuthGrantCommand.builder().grantType("social").clientIp("10.0.0.1").build())
                .grantType("social")
                .primaryLoginGrant(true)
                .principal(adminPrincipal)
                .build());
        assertThat(exemptDecision.isChallengeRequired()).isFalse();
        verifyNoInteractions(remoteMfaCredentialService);

        // 2. 已绑定触发 VERIFY 并封存 socialBindTicket 与一阶段设备上下文
        mfaProperties.setExemptGrantTypes(List.of());
        when(remoteMfaCredentialService.getStatus(2001L, 101L))
                .thenReturn(MfaUserStatusDTO.builder().enabled(true).remainingRecoveryCodes(8).build());
        AuthChallengeDecision verifyDecision = evaluator.evaluate(AuthChallengeContext.builder()
                .command(AuthGrantCommand.builder()
                        .grantType("password")
                        .clientIp("203.0.113.1")
                        .loginDevice(SolidConstants.CLIENT_DEVICE_DESKTOP)
                        .deviceId("desk-mfa-0001")
                        .build())
                .grantType("password")
                .primaryLoginGrant(true)
                .principal(adminPrincipal)
                .loginDevice(SolidConstants.CLIENT_DEVICE_DESKTOP)
                .deviceId("desk-mfa-0001")
                .preservedExtras(Map.of("socialBindTicket", "bind-tkt-1"))
                .build());
        assertThat(verifyDecision.isChallengeRequired()).isTrue();
        assertThat(verifyDecision.isSetupRequired()).isFalse();
        assertThat(verifyDecision.getAvailableMethods()).containsExactly("totp", "recovery_code");
        MfaChallengePayload sealed = challengeStore.inspect(verifyDecision.getChallengeToken()).payload();
        assertThat(sealed.getStage()).isEqualTo(MfaChallengeStage.VERIFY);
        assertThat(sealed.getLoginDevice()).isEqualTo(SolidConstants.CLIENT_DEVICE_DESKTOP);
        assertThat(sealed.getDeviceId()).isEqualTo("desk-mfa-0001");
        assertThat(sealed.getPreservedExtras()).containsEntry("socialBindTicket", "bind-tkt-1");

        InOrder lockOrder = inOrder(authKernelSupport, remoteMfaCredentialService);
        lockOrder.verify(authKernelSupport).assertNotLocked(2001L, "admin", "mfa:101", "203.0.113.1");
        lockOrder.verify(remoteMfaCredentialService).getStatus(2001L, 101L);

        // 3. 未绑定在不同 enforce-policy 下的裁决
        when(remoteMfaCredentialService.getStatus(2001L, 101L)).thenReturn(MfaUserStatusDTO.disabled());
        mfaProperties.setEnforcePolicy(MfaEnforcePolicy.SUPER_ADMIN_ONLY);
        AuthChallengeDecision nonSuperDecision = evaluator.evaluate(AuthChallengeContext.builder()
                .command(AuthGrantCommand.builder().grantType("password").build())
                .grantType("password")
                .primaryLoginGrant(true)
                .principal(adminPrincipal)
                .build());
        assertThat(nonSuperDecision.isChallengeRequired()).isFalse();

        AuthenticatedPrincipal superPrincipal = AuthenticatedPrincipal.builder()
                .userId(1L)
                .tenantId(0L)
                .username("superadmin")
                .loginType(SolidConstants.ADMIN_LOGIN_TYPE)
                .roles(List.of(SolidConstants.SUPER_ADMIN_ROLE))
                .build();
        when(remoteMfaCredentialService.getStatus(0L, 1L)).thenReturn(MfaUserStatusDTO.disabled());
        AuthChallengeDecision superSetupDecision = evaluator.evaluate(AuthChallengeContext.builder()
                .command(AuthGrantCommand.builder().grantType("password").build())
                .grantType("password")
                .primaryLoginGrant(true)
                .principal(superPrincipal)
                .build());
        assertThat(superSetupDecision.isChallengeRequired()).isTrue();
        assertThat(superSetupDecision.isSetupRequired()).isTrue();
        assertThat(superSetupDecision.getAvailableMethods()).containsExactly("totp");

        // 4. mfa:<userId> 已处于锁定态时前置阻断（101004）
        doThrow(new LoginLockedException(LoginLockedException.LOCK_TYPE_ACCOUNT, 60L))
                .when(authKernelSupport).assertNotLocked(2001L, "admin", "mfa:101", "203.0.113.2");
        assertThatThrownBy(() -> evaluator.evaluate(AuthChallengeContext.builder()
                .command(AuthGrantCommand.builder().grantType("password").clientIp("203.0.113.2").build())
                .grantType("password")
                .primaryLoginGrant(true)
                .principal(adminPrincipal)
                .build()))
                .isInstanceOf(LoginLockedException.class);
    }

    @Test
    @DisplayName("MfaAuthGrantHandler 应支持 VERIFY 与 SETUP 闭环、防重放 115004、双轨 101004 锁及恢复参数还原")
    void shouldHandleVerifyAndSetupGrantsWithLockAndExtraRecovery() {
        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("remoteMfaCredentialService", remoteMfaCredentialService);
        MfaAuthGrantHandler grantHandler = new MfaAuthGrantHandler(
                authKernelSupport,
                challengeStore,
                beanFactory.getBeanProvider(RemoteMfaCredentialService.class)
        );
        assertThat(grantHandler.isPrimaryLoginGrant()).isFalse();
        assertThat(grantHandler.getGrantType()).isEqualTo("mfa");

        // 1. VERIFY + TOTP 重放拦截 (115004) 并推进双轨锁
        String verifyToken = challengeStore.createChallenge(
                MfaChallengePayload.builder()
                        .stage(MfaChallengeStage.VERIFY)
                        .tenantId(2001L)
                        .tenantCode("T2001")
                        .userId(101L)
                        .username("alice")
                        .loginType(SolidConstants.ADMIN_LOGIN_TYPE)
                        .roles(List.of("admin"))
                        .preservedExtras(Map.of("socialBindTicket", "bind-tkt-9"))
                        .build(),
                5,
                Duration.ofMinutes(5)
        );
        when(remoteMfaCredentialService.verifyTotp(any()))
                .thenReturn(MfaVerifyOutcomeDTO.failure(MfaVerifyFailureCode.TOTP_REPLAYED));

        AuthGrantCommand replayCmd = AuthGrantCommand.builder()
                .grantType("mfa")
                .clientIp("203.0.113.5")
                .extras(Map.of("challengeToken", verifyToken, "method", "totp", "code", "123456"))
                .build();
        assertThatThrownBy(() -> grantHandler.authenticate(replayCmd))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtAuthMfaResultCode.MFA_TOTP_CODE_REPLAYED.getCode());
        verify(authKernelSupport).recordLoginFailureOrThrowLock(2001L, "admin", "mfa:101", "203.0.113.5");
        assertThat(challengeStore.inspect(verifyToken).failedAttempts()).isEqualTo(1);

        // 2. VERIFY + recovery_code 成功消费并还原 socialBindTicket
        when(remoteMfaCredentialService.verifyAndConsumeRecoveryCode(any()))
                .thenReturn(MfaVerifyOutcomeDTO.success(7));
        AuthGrantCommand recoveryCmd = AuthGrantCommand.builder()
                .grantType("mfa")
                .clientIp("203.0.113.5")
                .extras(Map.of("challengeToken", verifyToken, "method", "recovery_code", "code", "AAAAA-BBBBB"))
                .build();
        AuthenticatedPrincipal principal = grantHandler.authenticate(recoveryCmd);
        assertThat(principal.getUserId()).isEqualTo(101L);
        assertThat(principal.getAuditLoginSuccessMessage()).contains("恢复码");
        assertThat(grantHandler.resolveRecoveredExtras(recoveryCmd, principal))
                .containsExactly(Map.entry("socialBindTicket", "bind-tkt-9"));
        assertThat(challengeStore.inspect(verifyToken)).isNull();
        verify(authKernelSupport).clearLoginFailure(2001L, "admin", "mfa:101");

        // 3. SETUP 强制首绑一步激活并回传 8 组恢复码
        String setupToken = challengeStore.createChallenge(
                MfaChallengePayload.builder()
                        .stage(MfaChallengeStage.SETUP)
                        .tenantId(0L)
                        .tenantCode("000000")
                        .userId(1L)
                        .username("superadmin")
                        .loginType(SolidConstants.ADMIN_LOGIN_TYPE)
                        .roles(List.of(SolidConstants.SUPER_ADMIN_ROLE))
                        .build(),
                5,
                Duration.ofMinutes(10)
        );
        StaticListableBeanFactory tplFactory = new StaticListableBeanFactory();
        tplFactory.addBean("mfaTemplate", mfaTemplate);
        ExtAuthMfaSetupService setupService = new ExtAuthMfaSetupService(
                mfaProperties,
                authKernelSupport,
                challengeStore,
                tplFactory.getBeanProvider(MfaTemplate.class)
        );
        when(authKernelSupport.isMultiTenantEnabled()).thenReturn(true);
        MfaSetupInitRequest initReq = new MfaSetupInitRequest();
        initReq.setChallengeToken(setupToken);
        MfaSetupInitVO init1 = setupService.initSetup(initReq, "127.0.0.1");
        MfaSetupInitVO init2 = setupService.initSetup(initReq, "127.0.0.1");
        assertThat(init1.getAccount()).isEqualTo("superadmin@000000");
        assertThat(init2.getSecret()).isEqualTo(init1.getSecret());
        assertThat(init2.getOtpauthUri()).isEqualTo(init1.getOtpauthUri());

        List<String> issuedCodes = List.of("11111-AAAAA", "22222-BBBBB");
        when(remoteMfaCredentialService.completeForcedSetup(any()))
                .thenReturn(CompleteForcedMfaSetupResultDTO.success(issuedCodes));
        AuthenticatedPrincipal setupPrincipal = grantHandler.authenticate(AuthGrantCommand.builder()
                .grantType("mfa")
                .extras(Map.of("challengeToken", setupToken, "method", "totp", "code", "654321"))
                .build());
        assertThat(setupPrincipal.getSessionMetadata())
                .containsEntry("mfaRecoveryCodes", issuedCodes);
        assertThat(setupPrincipal.getAuditLoginSuccessMessage()).contains("强制首绑");
        assertThat(challengeStore.inspect(setupToken)).isNull();
        assertThat(challengeStore.getSetupSecret(setupToken)).isNull();
    }

    @Test
    @DisplayName("MfaAuthGrantHandler 二阶段不传设备头应沿用一阶段封存值发牌，篡改设备类型或设备指纹应立即返回 400 且不消费挑战")
    void shouldSealAndGuardDeviceContextAcrossMfaStageTwo() {
        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("remoteMfaCredentialService", remoteMfaCredentialService);
        MfaAuthGrantHandler grantHandler = new MfaAuthGrantHandler(
                authKernelSupport,
                challengeStore,
                beanFactory.getBeanProvider(RemoteMfaCredentialService.class)
        );

        String desktopToken = challengeStore.createChallenge(
                MfaChallengePayload.builder()
                        .stage(MfaChallengeStage.VERIFY)
                        .tenantId(2001L)
                        .tenantCode("T2001")
                        .userId(101L)
                        .username("alice")
                        .loginType(SolidConstants.ADMIN_LOGIN_TYPE)
                        .loginDevice(SolidConstants.CLIENT_DEVICE_DESKTOP)
                        .deviceId("desk-sealed-01")
                        .roles(List.of("admin"))
                        .build(),
                5,
                Duration.ofMinutes(5)
        );

        // 1. 篡改设备类型 (DESKTOP -> WEB) 返回 400 且不调用远端核验、不消费挑战
        assertThatThrownBy(() -> grantHandler.authenticate(AuthGrantCommand.builder()
                .grantType("mfa")
                .loginDevice(SolidConstants.CLIENT_DEVICE_WEB)
                .extras(Map.of("challengeToken", desktopToken, "method", "totp", "code", "123456"))
                .build()))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(CommonResultCode.BAD_REQUEST.getCode());

        // 2. 篡改设备指纹 (desk-sealed-01 -> desk-tampered-99) 返回 400 且不消费挑战
        assertThatThrownBy(() -> grantHandler.authenticate(AuthGrantCommand.builder()
                .grantType("mfa")
                .loginDevice(SolidConstants.CLIENT_DEVICE_DESKTOP)
                .deviceId("desk-tampered-99")
                .extras(Map.of("challengeToken", desktopToken, "method", "totp", "code", "123456"))
                .build()))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(CommonResultCode.BAD_REQUEST.getCode());

        verifyNoInteractions(remoteMfaCredentialService);
        assertThat(challengeStore.inspect(desktopToken)).isNotNull();

        // 3. 二阶段不传任何设备头时自动沿用一阶段封存值 (DESKTOP, desk-sealed-01)
        when(remoteMfaCredentialService.verifyTotp(any())).thenReturn(MfaVerifyOutcomeDTO.success(8));
        AuthenticatedPrincipal principal = grantHandler.authenticate(AuthGrantCommand.builder()
                .grantType("mfa")
                .extras(Map.of("challengeToken", desktopToken, "method", "totp", "code", "123456"))
                .build());
        assertThat(principal.getLoginDevice()).isEqualTo(SolidConstants.CLIENT_DEVICE_DESKTOP);
        assertThat(principal.getDeviceId()).isEqualTo("desk-sealed-01");
        assertThat(challengeStore.inspect(desktopToken)).isNull();
    }

    @Test
    @DisplayName("ExtAuthMfaSetupService 应对非 SETUP 挑战抛出 115002，Prod 守卫拦截缺失 Redis/MfaTemplate/越界配置")
    void shouldRejectNonSetupTokenAndGuardProductionPreconditions() {
        String verifyToken = challengeStore.createChallenge(
                MfaChallengePayload.builder()
                        .stage(MfaChallengeStage.VERIFY)
                        .tenantId(0L)
                        .userId(101L)
                        .username("alice")
                        .build(),
                5,
                Duration.ofMinutes(5)
        );
        StaticListableBeanFactory tplFactory = new StaticListableBeanFactory();
        tplFactory.addBean("mfaTemplate", mfaTemplate);
        ExtAuthMfaSetupService setupService = new ExtAuthMfaSetupService(
                mfaProperties,
                authKernelSupport,
                challengeStore,
                tplFactory.getBeanProvider(MfaTemplate.class)
        );
        MfaSetupInitRequest req = new MfaSetupInitRequest();
        req.setChallengeToken(verifyToken);
        assertThatThrownBy(() -> setupService.initSetup(req, "127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtAuthMfaResultCode.MFA_CHALLENGE_INVALID.getCode());

        // Prod Fail-Fast 守卫检查
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        StaticListableBeanFactory guardBeans = new StaticListableBeanFactory();
        guardBeans.addBean("mfaTemplate", mfaTemplate);
        ExtAuthMfaAuthProdFailFastGuard guard = new ExtAuthMfaAuthProdFailFastGuard(
                mfaProperties,
                prodEnv,
                guardBeans,
                guardBeans.getBeanProvider(MfaTemplate.class)
        );
        assertThatThrownBy(guard::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("StringRedisTemplate");

        guardBeans.addBean("stringRedisTemplate", mock(StringRedisTemplate.class));
        mfaProperties.setIssuer("Ateng:Bad");
        assertThatThrownBy(guard::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("issuer");

        mfaProperties.setIssuer("Ateng Solid");
        mfaProperties.setChallengeExpireSeconds(30);
        assertThatThrownBy(guard::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("challenge-expire-seconds");

        mfaProperties.setChallengeExpireSeconds(300);
        guard.validate();
    }

    @Test
    @DisplayName("ExtAuthMfaAuthAutoConfiguration 在关闭态零装配并在开启态注册免套餐门控登录前扩展描述符")
    void shouldAutoConfigureConditionallyAndExposeLoginDescriptorWithoutTenantPackageGate() {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ExtAuthMfaAuthAutoConfiguration.class))
                .withBean(AuthKernelSupport.class, () -> mock(AuthKernelSupport.class))
                .withBean(MfaTemplate.class, MfaTemplate::new);

        runner.run(ctx -> {
            assertThat(ctx.getBeansOfType(MfaChallengeStore.class)).isEmpty();
            assertThat(ctx.getBeansOfType(SolidExtensionDescriptor.class)).isEmpty();
        });

        runner.withPropertyValues(
                        "ateng.solid.ext.auth-mfa.enabled=true",
                        "ateng.solid.ext.auth-mfa.enforce-policy=ALL_USERS"
                )
                .run(ctx -> {
                    assertThat(ctx).hasSingleBean(MfaChallengeStore.class);
                    assertThat(ctx).hasSingleBean(MfaAuthChallengeEvaluator.class);
                    assertThat(ctx).hasSingleBean(MfaAuthGrantHandler.class);
                    assertThat(ctx).hasSingleBean(ExtAuthMfaSetupService.class);
                    assertThat(ctx).hasSingleBean(ExtAuthMfaAuthProdFailFastGuard.class);

                    SolidExtensionDescriptor descriptor = ctx.getBean("extAuthMfaDescriptor", SolidExtensionDescriptor.class);
                    assertThat(descriptor.getExtensionId()).isEqualTo("auth-mfa");
                    assertThat(descriptor.exposeBeforeLogin()).isTrue();
                    assertThat(descriptor.isMonolithOnlyForFrontend()).isFalse();
                    assertThat(descriptor.isTenantPackageGated()).isFalse();
                    assertThat(descriptor.getBeforeLoginMetadata())
                            .containsEntry("enforcePolicy", "ALL_USERS")
                            .containsEntry("totpDigits", 6)
                            .containsEntry("totpPeriodSeconds", 30);
                });
    }
}
