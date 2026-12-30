package io.github.atengk.solid.ext.sso.server.storage;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.util.PasswordUtil;
import io.github.atengk.boot.core.util.RsaUtil;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.mybatisplus.properties.MybatisPlusProperties;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.event.UserDeletedEvent;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.ext.sso.server.api.dto.SsoJwkPublicDTO;
import io.github.atengk.solid.ext.sso.server.api.event.SsoRuntimeSyncEvent;
import io.github.atengk.solid.ext.sso.server.api.properties.SolidExtSsoServerProperties;
import io.github.atengk.solid.ext.sso.server.api.result.ExtSsoServerResultCode;
import io.github.atengk.solid.ext.sso.server.storage.autoconfigure.ExtSsoServerStorageAutoConfiguration;
import io.github.atengk.solid.ext.sso.server.storage.entity.ExtSsoClient;
import io.github.atengk.solid.ext.sso.server.storage.entity.ExtSsoJwkKey;
import io.github.atengk.solid.ext.sso.server.storage.entity.ExtSsoUserConsent;
import io.github.atengk.solid.ext.sso.server.storage.guard.ExtSsoStorageProdFailFastGuard;
import io.github.atengk.solid.ext.sso.server.storage.listener.SsoStoragePostLogoutHook;
import io.github.atengk.solid.ext.sso.server.storage.listener.SsoUserDeletedListener;
import io.github.atengk.solid.ext.sso.server.storage.mapper.ExtSsoClientMapper;
import io.github.atengk.solid.ext.sso.server.storage.mapper.ExtSsoJwkKeyMapper;
import io.github.atengk.solid.ext.sso.server.storage.mapper.ExtSsoUserConsentMapper;
import io.github.atengk.solid.ext.sso.server.storage.request.SsoClientCreateRequest;
import io.github.atengk.solid.ext.sso.server.storage.service.SsoClientService;
import io.github.atengk.solid.ext.sso.server.storage.service.SsoCorsOriginsProjector;
import io.github.atengk.solid.ext.sso.server.storage.service.SsoGrantService;
import io.github.atengk.solid.ext.sso.server.storage.service.SsoJwkKeyService;
import io.github.atengk.solid.ext.sso.server.storage.support.LocalSsoJwkInitLock;
import io.github.atengk.solid.ext.sso.server.storage.support.SsoRuntimeSyncPublisher;
import io.github.atengk.solid.ext.sso.server.storage.support.SsoStorageAccessSupport;
import io.github.atengk.solid.ext.sso.server.storage.vo.SsoClientSecretOnceVO;
import io.github.atengk.solid.ext.sso.server.storage.vo.SsoJwkKeyItemVO;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.PublicKey;
import java.security.Signature;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@code ext-sso-server-storage} 双库 Flyway 迁移、客户端/双密钥、平台 JWK 托管、授权合并/撤权、
 * 删人/登出钩子与 6 项生产环境 Fail-Fast 守卫单元测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@ExtendWith(MockitoExtension.class)
class SsoServerStorageH2AndServiceTest {

    @Mock
    private ExtSsoClientMapper clientMapper;

    @Mock
    private ExtSsoJwkKeyMapper jwkKeyMapper;

    @Mock
    private ExtSsoUserConsentMapper consentMapper;

    @Mock
    private SsoRuntimeSyncPublisher syncPublisher;

    private SolidExtSsoServerProperties properties;
    private TransactionTemplate txTemplate;
    private SsoStorageAccessSupport accessSupport;
    private SsoCorsOriginsProjector corsProjector;
    private SsoClientService clientService;
    private SsoJwkKeyService jwkKeyService;
    private SsoGrantService grantService;

    @BeforeAll
    static void initMybatisTableInfo() {
        MybatisConfiguration configuration = new MybatisConfiguration();
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(configuration, "");
        TableInfoHelper.initTableInfo(assistant, ExtSsoClient.class);
        TableInfoHelper.initTableInfo(assistant, ExtSsoJwkKey.class);
        TableInfoHelper.initTableInfo(assistant, ExtSsoUserConsent.class);
    }

    @BeforeEach
    void setUp() {
        properties = new SolidExtSsoServerProperties();
        properties.setEnabled(true);
        properties.setIssuer("https://sso.example.com");
        properties.setAdminFrontendOrigin("https://admin.example.com");
        properties.setAllowInsecureHttpRedirect(false);

        txTemplate = new TransactionTemplate(new NoopTransactionManager());
        SolidTenantProperties tenantProps = new SolidTenantProperties();
        tenantProps.setEnabled(true);
        accessSupport = new SsoStorageAccessSupport(providerOf(tenantProps));
        corsProjector = new SsoCorsOriginsProjector(clientMapper, syncPublisher);
        clientService = new SsoClientService(clientMapper, properties, accessSupport, corsProjector, syncPublisher, txTemplate);
        jwkKeyService = new SsoJwkKeyService(jwkKeyMapper, properties, new LocalSsoJwkInitLock(), syncPublisher, accessSupport, txTemplate);
        grantService = new SsoGrantService(consentMapper, clientMapper, accessSupport, syncPublisher, txTemplate);
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    @Test
    @DisplayName("自动装配注册免租户表、描述符与 MySQL/PostgreSQL 双库幂等 Flyway 迁移")
    void shouldRegisterAutoConfigurationAndMigrateBothDialectsIdempotently() {
        ExtSsoServerStorageAutoConfiguration autoConfig = new ExtSsoServerStorageAutoConfiguration();
        assertThat(autoConfig.extSsoServerDescriptor().getExtensionId()).isEqualTo("sso-server");
        assertThat(autoConfig.extSsoServerTenantIgnoreTableProvider().getIgnoreTables())
                .containsExactly("ext_sso_jwk_key");

        FlywayModuleRegistration registration = autoConfig.extSsoServerFlywayRegistration();
        assertThat(registration.getName()).isEqualTo("ext_sso_server");
        assertThat(registration.getTable()).isEqualTo("flyway_schema_history_ext_sso_server");
        assertThat(registration.getOrder()).isEqualTo(210);

        verifyFlywayDialect(
                "jdbc:h2:mem:ext_sso_server_mysql;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "classpath:db/migration/ext_sso_server/mysql",
                registration.getTable()
        );
        verifyFlywayDialect(
                "jdbc:h2:mem:ext_sso_server_pg;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "classpath:db/migration/ext_sso_server/postgresql",
                registration.getTable()
        );
    }

    @Test
    @DisplayName("新增机密客户端返回一次性密钥且存储 PBKDF2 慢哈希，并拦截非平台跨租户与明文 HTTP 回调")
    void shouldCreateConfidentialClientAndEnforceValidationRules() {
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            mockLogin(login, "0", 1L);
            when(clientMapper.selectCount(any())).thenReturn(0L);
            when(clientMapper.insert(any(ExtSsoClient.class))).thenAnswer(inv -> {
                ExtSsoClient entity = inv.getArgument(0);
                entity.setId(100L);
                return 1;
            });

            SsoClientCreateRequest req = buildValidConfidentialRequest();
            SsoClientSecretOnceVO created = clientService.createClient(req);

            assertThat(created.getPlainSecret()).startsWith("ssosec_");
            assertThat(created.getClient().getSecretMask()).contains("****");

            ArgumentCaptor<ExtSsoClient> captor = ArgumentCaptor.forClass(ExtSsoClient.class);
            verify(clientMapper).insert(captor.capture());
            assertThat(PasswordUtil.matches(created.getPlainSecret(), captor.getValue().getClientSecretHash())).isTrue();

            // HTTP 回调在未放行时拒绝
            SsoClientCreateRequest httpReq = buildValidConfidentialRequest();
            httpReq.setRedirectUris(List.of("http://app.example.com/callback"));
            assertThatThrownBy(() -> clientService.createClient(httpReq))
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                            .isEqualTo(ExtSsoServerResultCode.CLIENT_REDIRECT_URI_INVALID.getCode()));
        }

        // 普通租户禁止开启跨租户登录
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            mockLogin(login, "1", 2L);
            SsoClientCreateRequest crossTenantReq = buildValidConfidentialRequest();
            crossTenantReq.setAllowCrossTenant(true);
            assertThatThrownBy(() -> clientService.createClient(crossTenantReq))
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                            .isEqualTo(ExtSsoServerResultCode.CLIENT_CROSS_TENANT_FORBIDDEN.getCode()));
        }
    }

    @Test
    @DisplayName("主副双密钥核验支持宽限期内副密钥通过且过期副密钥被拒")
    void shouldVerifyPrimaryAndUnexpiredSecondarySecret() {
        String primary = "ssosec_PrimarySecretValue1234567890";
        String secondary = "ssosec_SecondarySecretValue123456";
        ExtSsoClient client = new ExtSsoClient();
        client.setClientId("ssocli_verify");
        client.setClientType("CONFIDENTIAL");
        client.setStatus(CommonStatusEnum.NORMAL.getCode());
        client.setClientSecretHash(PasswordUtil.hash(primary));
        client.setSecondarySecretHash(PasswordUtil.hash(secondary));
        client.setSecondarySecretExpireTime(LocalDateTime.now().plusHours(1));

        when(clientMapper.selectOne(any())).thenReturn(client);

        assertThat(clientService.verifyClientSecret("ssocli_verify", primary)).isTrue();
        assertThat(clientService.verifyClientSecret("ssocli_verify", secondary)).isTrue();
        assertThat(clientService.verifyClientSecret("ssocli_verify", "ssosec_wrong")).isFalse();

        client.setSecondarySecretExpireTime(LocalDateTime.now().minusMinutes(1));
        assertThat(clientService.verifyClientSecret("ssocli_verify", secondary)).isFalse();
    }

    @Test
    @DisplayName("平台 JWK 自动生成、RS256 签发与公钥验签闭环，以及非平台轮换拦截")
    void shouldAutoInitJwkSignVerifyRotateAndGuardPlatformOnly() throws Exception {
        java.util.concurrent.atomic.AtomicReference<ExtSsoJwkKey> stored = new java.util.concurrent.atomic.AtomicReference<>();
        when(jwkKeyMapper.selectOne(any())).thenAnswer(inv -> stored.get());
        when(jwkKeyMapper.insert(any(ExtSsoJwkKey.class))).thenAnswer(inv -> {
            ExtSsoJwkKey row = inv.getArgument(0);
            row.setId(1L);
            stored.set(row);
            return 1;
        });
        when(jwkKeyMapper.selectList(any())).thenAnswer(inv -> stored.get() == null ? List.of() : List.of(stored.get()));

        String jws = jwkKeyService.signIdTokenJws(
                Map.of("typ", "JWT"),
                Map.of(
                        "sub", "user-1",
                        "iss", "https://sso.example.com",
                        "tenant_id", "0",
                        "iat", 1797380106L,
                        "exp", 1797383706L,
                        "auth_time", 1797380100L
                )
        );
        String[] parts = jws.split("\\.");
        assertThat(parts).hasSize(3);

        JsonNode payloadNode = new ObjectMapper().readTree(Base64.getUrlDecoder().decode(parts[1]));
        assertThat(payloadNode.get("exp").isIntegralNumber()).isTrue();
        assertThat(payloadNode.get("exp").asLong()).isEqualTo(1797383706L);
        assertThat(payloadNode.get("iat").isIntegralNumber()).isTrue();
        assertThat(payloadNode.get("iat").asLong()).isEqualTo(1797380106L);
        assertThat(payloadNode.get("auth_time").isIntegralNumber()).isTrue();
        assertThat(payloadNode.get("auth_time").asLong()).isEqualTo(1797380100L);
        assertThat(payloadNode.get("sub").isTextual()).isTrue();
        assertThat(payloadNode.get("tenant_id").isTextual()).isTrue();

        List<SsoJwkPublicDTO> publicJwks = jwkKeyService.listVerificationPublicJwks();
        assertThat(publicJwks).hasSize(1);
        PublicKey publicKey = RsaUtil.parsePublicKey(publicJwks.get(0).getPublicKeyPem());
        Signature verifier = Signature.getInstance("SHA256withRSA");
        verifier.initVerify(publicKey);
        verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
        assertThat(verifier.verify(Base64.getUrlDecoder().decode(parts[2]))).isTrue();

        // 非平台租户调用轮换应拒绝 122011
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            mockLogin(login, "2", 88L);
            assertThatThrownBy(() -> jwkKeyService.rotateKey())
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                            .isEqualTo(ExtSsoServerResultCode.JWK_KEY_PLATFORM_ONLY.getCode()));
        }

        // ACTIVE 状态密钥不允许直接提前退役 122012
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            mockLogin(login, "0", 1L);
            when(jwkKeyMapper.selectById(1L)).thenReturn(stored.get());
            assertThatThrownBy(() -> jwkKeyService.expireRetiredKey(1L))
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                            .isEqualTo(ExtSsoServerResultCode.JWK_KEY_STATE_INVALID.getCode()));

            SsoJwkKeyItemVO rotated = jwkKeyService.rotateKey();
            assertThat(rotated.getStatus()).isEqualTo(SsoJwkKeyService.STATUS_ACTIVE);
            verify(syncPublisher, org.mockito.Mockito.atLeastOnce()).publish(any(SsoRuntimeSyncEvent.class));
        }
    }

    @Test
    @DisplayName("授权增量并集合并、个人撤权绑定归属租户与删人/登出事件广播联动")
    void shouldMergeConsentsAndBroadcastOnDeleteOrLogout() {
        ExtSsoUserConsent existing = new ExtSsoUserConsent();
        existing.setId(50L);
        existing.setTenantId(2L);
        existing.setUserId(9L);
        existing.setClientId("ssocli_app");
        existing.setGrantedScopesJson("[\"openid\",\"profile\"]");
        when(consentMapper.selectOne(any())).thenReturn(existing);

        grantService.saveMergedConsent(2L, 9L, "ssocli_app", List.of("profile", "email"));
        verify(consentMapper).update(any(ExtSsoUserConsent.class), any());

        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            mockLogin(login, "2", 9L);
            TenantContextHolder.setTenantId(99L); // 模拟观察态头，个人撤权仍须强绑 ownerTenantId=2
            grantService.revokeMyGrant(50L);
            verify(consentMapper).deleteById(50L);
            verify(syncPublisher).publish(any(SsoRuntimeSyncEvent.class));
        }

        new SsoUserDeletedListener(grantService).onUserDeleted(
                UserDeletedEvent.builder().tenantId(2L).userIds(List.of(9L)).build());
        verify(consentMapper).delete(any());

        new SsoStoragePostLogoutHook(syncPublisher).afterLogout(2L, 9L, "USER_DISABLED");
        verify(syncPublisher, org.mockito.Mockito.atLeast(2)).publish(any(SsoRuntimeSyncEvent.class));
    }

    @Test
    @DisplayName("生产环境 6 项 Fail-Fast 安全前置守卫全部以 [122020] 阻断")
    void shouldFailFastOnAllSixProductionSecurityGuards() {
        StaticListableBeanFactory fullBeans = new StaticListableBeanFactory();
        fullBeans.addBean("stringRedisTemplate", mock(StringRedisTemplate.class));
        fullBeans.addBean("redissonClient", mock(RedissonClient.class));

        MybatisPlusProperties validMp = new MybatisPlusProperties();
        validMp.getCrypto().setSecretKey("Valid-32-Byte-Prod-Secret-Key!!!");

        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");

        // 合法基线通过
        new ExtSsoStorageProdFailFastGuard(properties, prodEnv, fullBeans, providerOf(validMp)).validate();

        // 1. 缺失 Redis / Redisson
        assertFailFast122020(() -> new ExtSsoStorageProdFailFastGuard(
                properties, prodEnv, new StaticListableBeanFactory(), providerOf(validMp)).validate());

        // 2. 占位符密钥
        MybatisPlusProperties placeholderMp = new MybatisPlusProperties();
        placeholderMp.getCrypto().setSecretKey("YOUR_CRYPTO_SECRET_KEY");
        assertFailFast122020(() -> new ExtSsoStorageProdFailFastGuard(
                properties, prodEnv, fullBeans, providerOf(placeholderMp)).validate());

        // 3. 非 HTTPS issuer
        SolidExtSsoServerProperties badIssuer = cloneProps();
        badIssuer.setIssuer("http://sso.example.com");
        assertFailFast122020(() -> new ExtSsoStorageProdFailFastGuard(
                badIssuer, prodEnv, fullBeans, providerOf(validMp)).validate());

        // 4. 非 HTTPS admin-frontend-origin
        SolidExtSsoServerProperties badOrigin = cloneProps();
        badOrigin.setAdminFrontendOrigin("http://admin.example.com");
        assertFailFast122020(() -> new ExtSsoStorageProdFailFastGuard(
                badOrigin, prodEnv, fullBeans, providerOf(validMp)).validate());

        // 5. allow-insecure-http-redirect=true
        SolidExtSsoServerProperties badHttp = cloneProps();
        badHttp.setAllowInsecureHttpRedirect(true);
        assertFailFast122020(() -> new ExtSsoStorageProdFailFastGuard(
                badHttp, prodEnv, fullBeans, providerOf(validMp)).validate());

        // 6. auto-generate-dev-key=true
        MockEnvironment devKeyEnv = new MockEnvironment();
        devKeyEnv.setActiveProfiles("prod");
        devKeyEnv.setProperty("ateng.boot.oauth2.server.jwk.auto-generate-dev-key", "true");
        assertFailFast122020(() -> new ExtSsoStorageProdFailFastGuard(
                properties, devKeyEnv, fullBeans, providerOf(validMp)).validate());

        // 7. 合法 allowedCustomSchemes 通过，高危协议或非法语法在 prod 与非 prod 均以 [122020] 阻断
        SolidExtSsoServerProperties validCustomProps = cloneProps();
        validCustomProps.setAllowedCustomSchemes(List.of("solid-desktop", "tauri"));
        new ExtSsoStorageProdFailFastGuard(validCustomProps, prodEnv, fullBeans, providerOf(validMp)).validate();

        MockEnvironment devEnv = new MockEnvironment();
        devEnv.setActiveProfiles("dev");
        for (String badScheme : List.of("javascript", "file", "data", "123invalid", "solid_desktop")) {
            SolidExtSsoServerProperties badSchemeProps = cloneProps();
            badSchemeProps.setAllowedCustomSchemes(List.of(badScheme));
            assertFailFast122020(() -> new ExtSsoStorageProdFailFastGuard(
                    badSchemeProps, prodEnv, fullBeans, providerOf(validMp)).validate());
            assertFailFast122020(() -> new ExtSsoStorageProdFailFastGuard(
                    badSchemeProps, devEnv, fullBeans, providerOf(validMp)).validate());
        }
    }

    @Test
    @DisplayName("受控自定义 Scheme 白名单严格仅对 PUBLIC 客户端生效，机密客户端以 122003 拦截、未命中白名单以 122004 拦截")
    void shouldEnforcePublicOnlyCustomSchemeWhitelistForRedirectUrisAndAllowedOrigins() {
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            mockLogin(login, "0", 1L);
            when(clientMapper.selectCount(any())).thenReturn(0L);
            when(clientMapper.insert(any(ExtSsoClient.class))).thenAnswer(inv -> {
                ExtSsoClient entity = inv.getArgument(0);
                entity.setId(200L);
                return 1;
            });

            // 1. 默认空 allowedCustomSchemes 下，PUBLIC 客户端注册自定义 Scheme 回调或 Origin 均以 122004 拒收
            SsoClientCreateRequest closedPublicRedirect = buildValidPublicDesktopRequest();
            assertThatThrownBy(() -> clientService.createClient(closedPublicRedirect))
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                            .isEqualTo(ExtSsoServerResultCode.CLIENT_REDIRECT_URI_INVALID.getCode()));

            SsoClientCreateRequest closedPublicOrigin = buildValidPublicDesktopRequest();
            closedPublicOrigin.setRedirectUris(List.of("https://desktop.example.com/callback"));
            closedPublicOrigin.setPostLogoutRedirectUris(List.of("https://desktop.example.com/logout"));
            assertThatThrownBy(() -> clientService.createClient(closedPublicOrigin))
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                            .isEqualTo(ExtSsoServerResultCode.CLIENT_REDIRECT_URI_INVALID.getCode()));

            // 2. 配置合法白名单后，PUBLIC 客户端成功注册自定义回调与规范化桌面 Origin（零密钥且强锁 PKCE）
            properties.setAllowedCustomSchemes(List.of("solid-desktop", "tauri"));
            SsoClientCreateRequest openPublicReq = buildValidPublicDesktopRequest();
            openPublicReq.setAllowedOrigins(List.of("TAURI://LOCALHOST/"));
            SsoClientSecretOnceVO created = clientService.createClient(openPublicReq);
            assertThat(created.getPlainSecret()).isNull();
            assertThat(created.getClient().getRedirectUris()).containsExactly("solid-desktop://oauth/callback");
            assertThat(created.getClient().getPostLogoutRedirectUris()).containsExactly("solid-desktop://oauth/logout");
            assertThat(created.getClient().getAllowedOrigins()).containsExactly("tauri://localhost");
            assertThat(created.getClient().getRequirePkce()).isTrue();

            // 3. CONFIDENTIAL 客户端注册自定义 Scheme 回调或 Origin 一律以 122003 拦截
            SsoClientCreateRequest confidentialCustomRedirect = buildValidConfidentialRequest();
            confidentialCustomRedirect.setRedirectUris(List.of("solid-desktop://oauth/callback"));
            assertThatThrownBy(() -> clientService.createClient(confidentialCustomRedirect))
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                            .isEqualTo(ExtSsoServerResultCode.CLIENT_CONFIG_INVALID.getCode()));

            SsoClientCreateRequest confidentialCustomOrigin = buildValidConfidentialRequest();
            confidentialCustomOrigin.setAllowedOrigins(List.of("tauri://localhost"));
            assertThatThrownBy(() -> clientService.createClient(confidentialCustomOrigin))
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                            .isEqualTo(ExtSsoServerResultCode.CLIENT_CONFIG_INVALID.getCode()));

            // 4. PUBLIC 客户端注册未命中白名单或高危协议均以 122004 拦截
            SsoClientCreateRequest unwhitelistedRedirect = buildValidPublicDesktopRequest();
            unwhitelistedRedirect.setRedirectUris(List.of("other-app://oauth/callback"));
            assertThatThrownBy(() -> clientService.createClient(unwhitelistedRedirect))
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                            .isEqualTo(ExtSsoServerResultCode.CLIENT_REDIRECT_URI_INVALID.getCode()));

            SsoClientCreateRequest unwhitelistedOrigin = buildValidPublicDesktopRequest();
            unwhitelistedOrigin.setAllowedOrigins(List.of("other-app://localhost"));
            assertThatThrownBy(() -> clientService.createClient(unwhitelistedOrigin))
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                            .isEqualTo(ExtSsoServerResultCode.CLIENT_REDIRECT_URI_INVALID.getCode()));

            SsoClientCreateRequest dangerousRedirect = buildValidPublicDesktopRequest();
            dangerousRedirect.setRedirectUris(List.of("javascript://evil/callback"));
            assertThatThrownBy(() -> clientService.createClient(dangerousRedirect))
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                            .isEqualTo(ExtSsoServerResultCode.CLIENT_REDIRECT_URI_INVALID.getCode()));
        }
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
        MigrateResult secondRun = flyway.migrate();
        assertThat(secondRun.migrationsExecuted).isZero();

        Integer tableCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables "
                        + "WHERE LOWER(table_name) IN ('ext_sso_client', 'ext_sso_jwk_key', 'ext_sso_user_consent')",
                Integer.class
        );
        assertThat(tableCount).isEqualTo(3);

        List<Long> menuIds = jdbc.queryForList(
                "SELECT id FROM sys_menu WHERE id BETWEEN 61000 AND 61007 ORDER BY id", Long.class);
        assertThat(menuIds).containsExactly(61000L, 61001L, 61002L, 61003L, 61004L, 61005L, 61006L, 61007L);
        Integer platformOnlyCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 61000 AND 61007 AND platform_only = 1", Integer.class);
        assertThat(platformOnlyCount).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT platform_only FROM sys_menu WHERE id = 61007", Integer.class))
                .isEqualTo(1);
    }

    private SolidExtSsoServerProperties cloneProps() {
        SolidExtSsoServerProperties copy = new SolidExtSsoServerProperties();
        copy.setEnabled(true);
        copy.setIssuer("https://sso.example.com");
        copy.setAdminFrontendOrigin("https://admin.example.com");
        copy.setAllowInsecureHttpRedirect(false);
        return copy;
    }

    private static SsoClientCreateRequest buildValidConfidentialRequest() {
        SsoClientCreateRequest req = new SsoClientCreateRequest();
        req.setClientName("示例业务系统");
        req.setClientType("CONFIDENTIAL");
        req.setTokenEndpointAuthMethods(List.of("client_secret_basic"));
        req.setAuthorizedGrantTypes(List.of("authorization_code", "refresh_token"));
        req.setRedirectUris(List.of("https://app.example.com/callback"));
        req.setAllowedOrigins(List.of("https://app.example.com"));
        req.setAllowedScopes(List.of("openid", "profile", "email"));
        req.setRequirePkce(true);
        return req;
    }

    private static SsoClientCreateRequest buildValidPublicDesktopRequest() {
        SsoClientCreateRequest req = new SsoClientCreateRequest();
        req.setClientName("桌面端工作台");
        req.setClientType("PUBLIC");
        req.setTokenEndpointAuthMethods(List.of("none"));
        req.setAuthorizedGrantTypes(List.of("authorization_code", "refresh_token"));
        req.setRedirectUris(List.of("solid-desktop://oauth/callback"));
        req.setPostLogoutRedirectUris(List.of("solid-desktop://oauth/logout"));
        req.setAllowedOrigins(List.of("tauri://localhost"));
        req.setAllowedScopes(List.of("openid", "profile"));
        req.setRequirePkce(true);
        return req;
    }

    private static void mockLogin(MockedStatic<LoginHelper> login, String tenantId, long userId) {
        login.when(() -> LoginHelper.isLogin(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(true);
        login.when(() -> LoginHelper.getUserIdAsLong(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(userId);
        login.when(() -> LoginHelper.getTenantId(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(tenantId);
    }

    private static void assertFailFast122020(org.assertj.core.api.ThrowableAssert.ThrowingCallable callable) {
        assertThatThrownBy(callable)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("[122020]");
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T bean) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        org.mockito.Mockito.lenient().when(provider.getIfAvailable()).thenReturn(bean);
        return provider;
    }

    private static final class NoopTransactionManager implements PlatformTransactionManager {
        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            return new SimpleTransactionStatus();
        }

        @Override
        public void commit(TransactionStatus status) {
            // 单元测试无真实连接提交
        }

        @Override
        public void rollback(TransactionStatus status) {
            // 单元测试无真实连接回滚
        }
    }
}
