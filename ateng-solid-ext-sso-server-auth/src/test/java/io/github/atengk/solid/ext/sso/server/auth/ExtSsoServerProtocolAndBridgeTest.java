package io.github.atengk.solid.ext.sso.server.auth;

import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.stp.StpLogic;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.boot.core.util.RsaUtil;
import io.github.atengk.boot.oauth2.server.client.OAuth2ClientAuthenticator;
import io.github.atengk.boot.oauth2.server.endpoint.OAuth2AuthorizeEndpoint;
import io.github.atengk.boot.oauth2.server.endpoint.OAuth2DiscoveryEndpoint;
import io.github.atengk.boot.oauth2.server.endpoint.OAuth2LogoutEndpoint;
import io.github.atengk.boot.oauth2.server.endpoint.OAuth2ProtocolExceptionHandler;
import io.github.atengk.boot.oauth2.server.endpoint.OAuth2RevokeEndpoint;
import io.github.atengk.boot.oauth2.server.endpoint.OAuth2TokenEndpoint;
import io.github.atengk.boot.oauth2.server.endpoint.OAuth2UserInfoEndpoint;
import io.github.atengk.boot.oauth2.server.enums.OAuth2LogoutRevocationScope;
import io.github.atengk.boot.oauth2.server.event.OAuth2LogoutEvent;
import io.github.atengk.boot.oauth2.server.model.OAuth2RefreshToken;
import io.github.atengk.boot.oauth2.server.model.OAuth2TokenFamily;
import io.github.atengk.boot.oauth2.server.properties.OAuth2ServerProperties;
import io.github.atengk.boot.oauth2.server.spi.OAuth2TokenStore;
import io.github.atengk.boot.oauth2.server.store.InMemoryOAuth2TokenStore;
import io.github.atengk.boot.oauth2.server.support.OAuth2TokenGenerator;
import io.github.atengk.boot.oauth2.server.template.OAuth2ServerTemplate;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.auth.AuthLogoutReasons;
import io.github.atengk.solid.ext.sso.server.api.dto.SsoClientRuntimeDTO;
import io.github.atengk.solid.ext.sso.server.api.dto.SsoConsentRuntimeDTO;
import io.github.atengk.solid.ext.sso.server.api.dto.SsoJwkPublicDTO;
import io.github.atengk.solid.ext.sso.server.api.event.SsoRuntimeSyncEvent;
import io.github.atengk.solid.ext.sso.server.api.properties.SolidExtSsoServerProperties;
import io.github.atengk.solid.ext.sso.server.api.service.RemoteSsoServerRuntimeService;
import io.github.atengk.solid.ext.sso.server.auth.cache.SsoAuthRuntimeCache;
import io.github.atengk.solid.ext.sso.server.auth.controller.SsoAuthorizeBridgeController;
import io.github.atengk.solid.ext.sso.server.auth.guard.ExtSsoAuthProdFailFastGuard;
import io.github.atengk.solid.ext.sso.server.auth.listener.SsoAuthPostLogoutHook;
import io.github.atengk.solid.ext.sso.server.auth.listener.SsoOAuth2LogoutEventListener;
import io.github.atengk.solid.ext.sso.server.auth.listener.SsoRuntimeSyncSubscriber;
import io.github.atengk.solid.ext.sso.server.auth.request.SsoAuthorizeConfirmRequest;
import io.github.atengk.solid.ext.sso.server.auth.request.SsoAuthorizeInspectRequest;
import io.github.atengk.solid.ext.sso.server.auth.service.SsoAuthorizeBridgeService;
import io.github.atengk.solid.ext.sso.server.auth.spi.SolidSsoClientLoader;
import io.github.atengk.solid.ext.sso.server.auth.spi.SolidSsoConsentStore;
import io.github.atengk.solid.ext.sso.server.auth.spi.SolidSsoJwkSetProvider;
import io.github.atengk.solid.ext.sso.server.auth.spi.SolidSsoJwsSigner;
import io.github.atengk.solid.ext.sso.server.auth.spi.SolidSsoSubjectResolver;
import io.github.atengk.solid.ext.sso.server.auth.spi.SolidSsoUserClaimsProvider;
import io.github.atengk.solid.ext.sso.server.auth.vo.SsoAuthorizeConfirmVO;
import io.github.atengk.solid.ext.sso.server.auth.vo.SsoAuthorizeInspectVO;
import io.github.atengk.solid.ext.sso.server.auth.web.SsoLogoutHintContextFilter;
import io.github.atengk.solid.ext.sso.server.auth.web.SsoRefreshTokenAvailabilityFilter;
import io.github.atengk.solid.ext.sso.server.auth.web.SsoServerMonolithCorsFilter;
import io.github.atengk.solid.system.api.dto.OidcUserClaimsDTO;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code ext-sso-server-auth} 7 大标准 RFC/OIDC 端点、两阶段同意桥接、方案 A 声明裁剪、
 * 运行期 Fail-Closed 复核、登出联动、Pub/Sub 热同步、单体动态 CORS 与 {@code prod} 守卫集成测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class ExtSsoServerProtocolAndBridgeTest {

    private static final String ISSUER = "https://sso.example.com";
    private static final String CLIENT_ID = "ssocli_portal";
    private static final String CLIENT_SECRET = "ssosec_PortalSecretValue1234567890";
    private static final String REDIRECT_URI = "https://portal.example.com/callback";
    private static final String POST_LOGOUT_URI = "https://portal.example.com/logout-done";
    private static final String ALLOWED_ORIGIN = "https://portal.example.com";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private KeyPair keyPair;
    private String keyId;
    private SolidExtSsoServerProperties extProps;
    private OAuth2ServerProperties oauth2Props;
    private OAuth2TokenStore tokenStore;
    private SsoAuthRuntimeCache runtimeCache;
    private OAuth2ServerTemplate serverTemplate;
    private SsoAuthorizeBridgeService bridgeService;
    private RemoteSsoServerRuntimeService runtimeService;
    private RemoteUserService remoteUserService;
    private SsoOAuth2LogoutEventListener logoutEventListener;
    private MockMvc mockMvc;

    private final AtomicReference<SsoConsentRuntimeDTO> storedConsent = new AtomicReference<>();
    private final AtomicBoolean userEnabled = new AtomicBoolean(true);
    private final AtomicBoolean tenantAvailable = new AtomicBoolean(true);
    private final AtomicBoolean clientEnabled = new AtomicBoolean(true);

    @BeforeEach
    void setUp() {
        keyPair = RsaUtil.generateKeyPair(RsaUtil.DEFAULT_KEY_SIZE);
        RSAPublicKey publicKey = (RSAPublicKey) keyPair.getPublic();
        PrivateKey privateKey = keyPair.getPrivate();
        keyId = RsaUtil.computeJwkThumbprint(publicKey);

        extProps = new SolidExtSsoServerProperties();
        extProps.setEnabled(true);
        extProps.setIssuer(ISSUER);
        extProps.setAdminFrontendOrigin("https://admin.example.com");

        oauth2Props = new OAuth2ServerProperties();
        oauth2Props.setEnabled(true);
        oauth2Props.setIssuer(ISSUER);
        oauth2Props.setLoginPageUrl("https://admin.example.com/sso/consent");
        oauth2Props.setConsentPageUrl("https://admin.example.com/sso/consent");
        oauth2Props.setIncludeUserClaimsInIdToken(true);
        oauth2Props.setCustomScopeClaims(Map.of("openid", List.of("tenant_id", "tenant_code")));
        oauth2Props.getLogout().setRevocationScope(OAuth2LogoutRevocationScope.ALL_CLIENTS);
        oauth2Props.getLogout().setLogoutPrimarySession(false);

        runtimeService = mock(RemoteSsoServerRuntimeService.class);
        remoteUserService = mock(RemoteUserService.class);
        Clock clock = Clock.systemUTC();
        tokenStore = new InMemoryOAuth2TokenStore(10_000L, clock);

        lenient().when(runtimeService.getClientByClientId(CLIENT_ID)).thenAnswer(inv -> SsoClientRuntimeDTO.builder()
                .id(1L)
                .tenantId(0L)
                .clientId(CLIENT_ID)
                .clientName("门户系统")
                .clientType("CONFIDENTIAL")
                .tokenEndpointAuthMethods(List.of("client_secret_basic", "client_secret_post"))
                .authorizedGrantTypes(List.of("authorization_code", "refresh_token"))
                .redirectUris(List.of(REDIRECT_URI))
                .postLogoutRedirectUris(List.of(POST_LOGOUT_URI))
                .allowedOrigins(List.of(ALLOWED_ORIGIN))
                .allowedScopes(List.of("openid", "profile", "email", "phone"))
                .requirePkce(true)
                .autoApprove(false)
                .allowCrossTenant(true)
                .enabled(clientEnabled.get())
                .build());
        lenient().when(runtimeService.verifyClientSecret(CLIENT_ID, CLIENT_SECRET)).thenReturn(true);
        lenient().when(runtimeService.listAllEnabledAllowedOrigins()).thenReturn(List.of(ALLOWED_ORIGIN));
        lenient().when(runtimeService.getActiveKeyId()).thenReturn(keyId);
        lenient().when(runtimeService.listVerificationPublicJwks()).thenReturn(List.of(SsoJwkPublicDTO.builder()
                .kid(keyId)
                .alg("RS256")
                .keySize(2048)
                .status("ACTIVE")
                .publicKeyPem(RsaUtil.encodePublicKeyToPem(publicKey))
                .modulusBase64Url(RsaUtil.encodeModulusBase64Url(publicKey))
                .exponentBase64Url(RsaUtil.encodeExponentBase64Url(publicKey))
                .build()));
        lenient().when(runtimeService.signIdTokenJws(any(), any())).thenAnswer(inv -> {
            Map<String, Object> header = new LinkedHashMap<>();
            Map<String, Object> rawHeader = inv.getArgument(0);
            if (rawHeader != null) {
                header.putAll(rawHeader);
            }
            header.put("alg", "RS256");
            header.put("typ", "JWT");
            header.put("kid", keyId);
            Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
            String h = enc.encodeToString(JsonUtil.getObjectMapper().writeValueAsBytes(header));
            String p = enc.encodeToString(JsonUtil.getObjectMapper().writeValueAsBytes(inv.getArgument(1)));
            String signingInput = h + "." + p;
            byte[] sig = RsaUtil.signSha256(signingInput.getBytes(StandardCharsets.US_ASCII), privateKey);
            return signingInput + "." + enc.encodeToString(sig);
        });
        lenient().when(runtimeService.findConsent(eq(2L), eq(99L), eq(CLIENT_ID)))
                .thenAnswer(inv -> storedConsent.get());

        lenient().when(remoteUserService.getOidcUserClaims(eq(2L), eq(99L), anyBoolean(), anyBoolean()))
                .thenAnswer(inv -> {
                    boolean incEmail = inv.getArgument(2);
                    boolean incPhone = inv.getArgument(3);
                    return OidcUserClaimsDTO.builder()
                            .userId(99L)
                            .tenantId(2L)
                            .tenantCode("tenant_b")
                            .tenantAvailable(tenantAvailable.get())
                            .userEnabled(userEnabled.get())
                            .username("alice")
                            .nickname("爱丽丝")
                            .avatarUrl("https://cdn.example.com/a.png")
                            .gender("1")
                            .email(incEmail ? "alice@example.com" : null)
                            .phone(incPhone ? "13800000000" : null)
                            .updateTime(LocalDateTime.of(2026, 1, 1, 8, 0, 0))
                            .build();
                });

        runtimeCache = new SsoAuthRuntimeCache(providerOf(runtimeService), providerOf(null), extProps);
        SolidTenantProperties tenantProps = new SolidTenantProperties();
        tenantProps.setEnabled(true);
        SolidSsoClientLoader clientLoader = new SolidSsoClientLoader(runtimeCache);
        SolidSsoJwsSigner jwsSigner = new SolidSsoJwsSigner(runtimeCache);
        SolidSsoJwkSetProvider jwkSetProvider = new SolidSsoJwkSetProvider(runtimeCache);
        SolidSsoConsentStore consentStore = new SolidSsoConsentStore(runtimeCache);
        SolidSsoSubjectResolver subjectResolver = new SolidSsoSubjectResolver(
                providerOf(oauth2Props), providerOf(tenantProps));
        SolidSsoUserClaimsProvider claimsProvider = new SolidSsoUserClaimsProvider(
                providerOf(remoteUserService), providerOf(tokenStore), providerOf(clock));

        logoutEventListener = new SsoOAuth2LogoutEventListener();
        ApplicationEventPublisher publisher = event -> {
            if (event instanceof OAuth2LogoutEvent logoutEvent) {
                logoutEventListener.onOAuth2Logout(logoutEvent);
            }
        };

        serverTemplate = new OAuth2ServerTemplate(
                oauth2Props, clientLoader, jwsSigner, jwkSetProvider, tokenStore,
                consentStore, subjectResolver, claimsProvider, clock, publisher
        );
        bridgeService = new SsoAuthorizeBridgeService(
                serverTemplate, runtimeCache, providerOf(remoteUserService), providerOf(tenantProps), providerOf(clock));

        OAuth2ClientAuthenticator authenticator = new OAuth2ClientAuthenticator(clientLoader);
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new OAuth2DiscoveryEndpoint(serverTemplate, oauth2Props),
                        new OAuth2AuthorizeEndpoint(serverTemplate),
                        new OAuth2TokenEndpoint(authenticator, serverTemplate),
                        new OAuth2UserInfoEndpoint(serverTemplate),
                        new OAuth2RevokeEndpoint(authenticator, serverTemplate),
                        new OAuth2LogoutEndpoint(serverTemplate),
                        new SsoAuthorizeBridgeController(bridgeService)
                )
                .setControllerAdvice(new OAuth2ProtocolExceptionHandler())
                .addFilters(
                        new SsoServerMonolithCorsFilter(runtimeCache, extProps),
                        new SsoLogoutHintContextFilter(),
                        new SsoRefreshTokenAvailabilityFilter(
                                runtimeCache, providerOf(tokenStore), providerOf(remoteUserService), providerOf(clock))
                )
                .build();
    }

    @Test
    @DisplayName("完整通过 7 个标准端点、两阶段 req1->req2 幂等刷新、方案 A 声明裁剪与 RFC 错误状态码保真")
    void shouldCompleteFullAuthorizationCodePkceFlowAndScopeFiltering() throws Exception {
        String verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";
        String challenge = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));

        // Discovery & JWKS 含公开 CORS 头
        mockMvc.perform(get("/.well-known/openid-configuration"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.issuer").value(ISSUER));
        mockMvc.perform(get("/.well-known/jwks.json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.keys[0].kid").value(keyId));

        // 缺少 client_id 必须保持 HTTP 400（禁止被全局包装为 200）
        mockMvc.perform(get("/oauth2/authorize"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_request"));

        // prompt=none 恒回跳 login_required
        MvcResult noneResult = mockMvc.perform(get("/oauth2/authorize")
                        .param("client_id", CLIENT_ID)
                        .param("redirect_uri", REDIRECT_URI)
                        .param("response_type", "code")
                        .param("scope", "openid profile")
                        .param("prompt", "none")
                        .param("code_challenge", challenge)
                        .param("code_challenge_method", "S256"))
                .andExpect(status().isFound())
                .andReturn();
        assertThat(noneResult.getResponse().getHeader(HttpHeaders.LOCATION)).contains("error=login_required");

        // 正常授权生成匿名 req1 并重定向至 /sso/consent
        MvcResult authResult = mockMvc.perform(get("/oauth2/authorize")
                        .param("client_id", CLIENT_ID)
                        .param("redirect_uri", REDIRECT_URI)
                        .param("response_type", "code")
                        .param("scope", "openid profile email")
                        .param("state", "st-1")
                        .param("nonce", "nc-1")
                        .param("code_challenge", challenge)
                        .param("code_challenge_method", "S256"))
                .andExpect(status().isFound())
                .andReturn();
        String location = authResult.getResponse().getHeader(HttpHeaders.LOCATION);
        assertThat(location).startsWith("https://admin.example.com/sso/consent?auth_req_id=");
        String req1 = location.substring(location.indexOf("auth_req_id=") + "auth_req_id=".length());

        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            mockAdminLogin(login, "2", 99L, Instant.now());

            SsoAuthorizeInspectRequest inspectReq = new SsoAuthorizeInspectRequest();
            inspectReq.setAuthReqId(req1);
            SsoAuthorizeInspectVO firstInspect = bridgeService.inspect(inspectReq);
            assertThat(firstInspect.getStatus()).isEqualTo(SsoAuthorizeBridgeService.STATUS_CONSENT_REQUIRED);
            String req2 = firstInspect.getAuthReqId();
            assertThat(req2).isNotEqualTo(req1);

            // 刷新页面重查 req2 保持幂等
            SsoAuthorizeInspectRequest refreshReq = new SsoAuthorizeInspectRequest();
            refreshReq.setAuthReqId(req2);
            SsoAuthorizeInspectVO secondInspect = bridgeService.inspect(refreshReq);
            assertThat(secondInspect.getStatus()).isEqualTo(SsoAuthorizeBridgeService.STATUS_CONSENT_REQUIRED);
            assertThat(secondInspect.getAuthReqId()).isEqualTo(req2);

            // 仅批准 openid profile（不授予 email）
            SsoAuthorizeConfirmRequest confirmReq = new SsoAuthorizeConfirmRequest();
            confirmReq.setAuthReqId(req2);
            confirmReq.setApproved(true);
            confirmReq.setApprovedScopes(List.of("openid", "profile"));
            SsoAuthorizeConfirmVO confirmVO = bridgeService.confirm(confirmReq);
            assertThat(confirmVO.getRedirectTo()).startsWith(REDIRECT_URI + "?code=");
            String code = extractQueryParam(confirmVO.getRedirectTo(), "code");

            // Token 换票
            MvcResult tokenRes = mockMvc.perform(post("/oauth2/token")
                            .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                            .content("grant_type=authorization_code&code=" + code
                                    + "&redirect_uri=" + REDIRECT_URI
                                    + "&client_id=" + CLIENT_ID
                                    + "&client_secret=" + CLIENT_SECRET
                                    + "&code_verifier=" + verifier))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.access_token").isString())
                    .andExpect(jsonPath("$.refresh_token").isString())
                    .andExpect(jsonPath("$.id_token").isString())
                    .andReturn();
            JsonNode tokenJson = objectMapper.readTree(tokenRes.getResponse().getContentAsString());
            String accessToken = tokenJson.path("access_token").asText();
            String refreshToken = tokenJson.path("refresh_token").asText();
            String idToken = tokenJson.path("id_token").asText();

            // UserInfo 按 Scope 裁剪：含 tenant_id/tenant_code/preferred_username，绝不含 email/phone/roles
            mockMvc.perform(get("/oauth2/userinfo").header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.sub").value("99"))
                    .andExpect(jsonPath("$.tenant_id").value("2"))
                    .andExpect(jsonPath("$.tenant_code").value("tenant_b"))
                    .andExpect(jsonPath("$.preferred_username").value("alice"))
                    .andExpect(jsonPath("$.email").doesNotExist())
                    .andExpect(jsonPath("$.phone_number").doesNotExist())
                    .andExpect(jsonPath("$.roles").doesNotExist());

            // 禁用用户后 UserInfo 立即 Fail-Closed 401
            userEnabled.set(false);
            mockMvc.perform(get("/oauth2/userinfo").header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error").value("invalid_token"));

            // 恢复用户后校验非 openid 刷新令牌过滤与 RP-Initiated Logout 联动主会话
            userEnabled.set(true);
            String rtNoOpenId = "rt_no_openid_01";
            tokenStore.saveTokenFamily(OAuth2TokenFamily.builder()
                    .familyId("fam-non-openid")
                    .clientId(CLIENT_ID)
                    .subjectId("99")
                    .tenantId("2")
                    .scopes(Set.of("profile"))
                    .currentRefreshTokenHash(OAuth2TokenGenerator.hashToken(rtNoOpenId))
                    .issuedAt(Instant.now())
                    .revoked(false)
                    .build(), Duration.ofDays(7));
            tokenStore.saveRefreshToken(OAuth2RefreshToken.builder()
                    .tokenHash(OAuth2TokenGenerator.hashToken(rtNoOpenId))
                    .familyId("fam-non-openid")
                    .clientId(CLIENT_ID)
                    .subjectId("99")
                    .tenantId("2")
                    .scopes(Set.of("profile"))
                    .issuedAt(Instant.now())
                    .expiresAt(Instant.now().plus(Duration.ofDays(7)))
                    .rotated(false)
                    .build(), Duration.ofDays(7));

            tenantAvailable.set(false);
            mockMvc.perform(post("/oauth2/token")
                            .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                            .content("grant_type=refresh_token&refresh_token=" + rtNoOpenId
                                    + "&client_id=" + CLIENT_ID + "&client_secret=" + CLIENT_SECRET))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("invalid_grant"));

            // B71 跨租户 id_token_hint RP-Initiated Logout 触发主会话精确注销
            tenantAvailable.set(true);
            mockMvc.perform(get("/oauth2/logout")
                            .param("id_token_hint", idToken)
                            .param("client_id", CLIENT_ID)
                            .param("post_logout_redirect_uri", POST_LOGOUT_URI))
                    .andExpect(status().isFound());
            login.verify(() -> LoginHelper.logoutByLoginType(
                    SolidConstants.ADMIN_LOGIN_TYPE, LoginHelper.buildCompositeLoginId("2", "99")));

            // 单独撤销端点返回 200
            mockMvc.perform(post("/oauth2/revoke")
                            .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                            .content("token=" + refreshToken + "&client_id=" + CLIENT_ID + "&client_secret=" + CLIENT_SECRET))
                    .andExpect(status().isOk());
        }
    }

    @Test
    @DisplayName("无 id_token_hint 的登出事件严禁误踢主会话，AuthPostLogoutHook 与 Pub/Sub 同步事件正确吊销")
    void shouldGuardLogoutWithoutHintAndRevokeOnHooksOrSyncEvents() {
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            OAuth2LogoutEvent event = new OAuth2LogoutEvent(
                    this, CLIENT_ID, "99", "2",
                    OAuth2LogoutRevocationScope.ALL_CLIENTS, 1, false, null, Instant.now());
            SsoLogoutHintContextFilter.runWithIdTokenHintFlag(false, () -> logoutEventListener.onOAuth2Logout(event));
            login.verify(() -> LoginHelper.logoutByLoginType(any(), any()), never());
        }

        OAuth2TokenStore mockStore = mock(OAuth2TokenStore.class);
        SsoAuthPostLogoutHook hook = new SsoAuthPostLogoutHook(providerOf(mockStore), providerOf(Clock.systemUTC()));
        hook.afterLogout(2L, 99L, AuthLogoutReasons.USER_DISABLED);
        verify(mockStore).revokeTokenFamiliesBySubject(eq("99"), eq("2"), eq(null), any());

        SsoRuntimeSyncSubscriber subscriber = new SsoRuntimeSyncSubscriber(
                providerOf(null), runtimeCache, providerOf(mockStore), providerOf(Clock.systemUTC()), extProps);
        subscriber.handleEvent(SsoRuntimeSyncEvent.consentRevoke(2L, 99L, CLIENT_ID));
        verify(mockStore).revokeTokenFamiliesBySubject(eq("99"), eq("2"), eq(CLIENT_ID), any());
    }

    @Test
    @DisplayName("单体路径级 CorsFilter 仅放行授权来源且不污染 /admin/**，认证侧 prod 守卫阻断非法配置")
    void shouldIsolateMonolithCorsAndEnforceAuthProdGuards() throws Exception {
        SsoServerMonolithCorsFilter corsFilter = new SsoServerMonolithCorsFilter(runtimeCache);

        MockHttpServletRequest badOriginReq = new MockHttpServletRequest("OPTIONS", "/oauth2/token");
        badOriginReq.addHeader(HttpHeaders.ORIGIN, "https://evil.example.com");
        MockHttpServletResponse badOriginRes = new MockHttpServletResponse();
        corsFilter.doFilter(badOriginReq, badOriginRes, new MockFilterChain());
        assertThat(badOriginRes.getStatus()).isEqualTo(403);

        MockHttpServletRequest okOriginReq = new MockHttpServletRequest("OPTIONS", "/oauth2/token");
        okOriginReq.addHeader(HttpHeaders.ORIGIN, ALLOWED_ORIGIN);
        MockHttpServletResponse okOriginRes = new MockHttpServletResponse();
        corsFilter.doFilter(okOriginReq, okOriginRes, new MockFilterChain());
        assertThat(okOriginRes.getStatus()).isEqualTo(200);
        assertThat(okOriginRes.getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN)).isEqualTo(ALLOWED_ORIGIN);
        assertThat(okOriginRes.getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS)).isNull();

        MockHttpServletRequest adminReq = new MockHttpServletRequest("GET", "/admin/system/user/page");
        adminReq.addHeader(HttpHeaders.ORIGIN, ALLOWED_ORIGIN);
        MockHttpServletResponse adminRes = new MockHttpServletResponse();
        corsFilter.doFilter(adminReq, adminRes, new MockFilterChain());
        assertThat(adminRes.getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN)).isNull();

        // prod 守卫阻断 InMemoryOAuth2TokenStore
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("stringRedisTemplate", mock(StringRedisTemplate.class));
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        ExtSsoAuthProdFailFastGuard guard = new ExtSsoAuthProdFailFastGuard(
                extProps, prodEnv, beans, providerOf(tokenStore));
        assertThatThrownBy(guard::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("[122020]");

        // 单体路径级 CorsFilter 对自定义 Scheme 默认 Fail-Closed，显式放行后才允许合法桌面 Origin
        when(runtimeService.listAllEnabledAllowedOrigins())
                .thenReturn(List.of(ALLOWED_ORIGIN, "tauri://localhost", "javascript://localhost"));
        SsoAuthRuntimeCache customOriginCache = new SsoAuthRuntimeCache(
                providerOf(runtimeService), providerOf(null), extProps);
        SsoServerMonolithCorsFilter closedCustomCors = new SsoServerMonolithCorsFilter(customOriginCache, extProps);
        MockHttpServletRequest closedTauriReq = new MockHttpServletRequest("OPTIONS", "/oauth2/token");
        closedTauriReq.addHeader(HttpHeaders.ORIGIN, "tauri://localhost");
        MockHttpServletResponse closedTauriRes = new MockHttpServletResponse();
        closedCustomCors.doFilter(closedTauriReq, closedTauriRes, new MockFilterChain());
        assertThat(closedTauriRes.getStatus()).isEqualTo(403);

        SolidExtSsoServerProperties optInProps = new SolidExtSsoServerProperties();
        optInProps.setEnabled(true);
        optInProps.setIssuer(ISSUER);
        optInProps.setAdminFrontendOrigin("https://admin.example.com");
        optInProps.setAllowedCustomSchemes(List.of("tauri", "solid-desktop"));
        SsoServerMonolithCorsFilter openCustomCors = new SsoServerMonolithCorsFilter(customOriginCache, optInProps);

        MockHttpServletRequest okTauriReq = new MockHttpServletRequest("OPTIONS", "/oauth2/token");
        okTauriReq.addHeader(HttpHeaders.ORIGIN, "TAURI://LOCALHOST");
        MockHttpServletResponse okTauriRes = new MockHttpServletResponse();
        openCustomCors.doFilter(okTauriReq, okTauriRes, new MockFilterChain());
        assertThat(okTauriRes.getStatus()).isEqualTo(200);
        assertThat(okTauriRes.getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN)).isEqualTo("tauri://localhost");
        assertThat(okTauriRes.getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS)).isNull();

        MockHttpServletRequest unwhitelistedCustomReq = new MockHttpServletRequest("OPTIONS", "/oauth2/token");
        unwhitelistedCustomReq.addHeader(HttpHeaders.ORIGIN, "other-app://localhost");
        MockHttpServletResponse unwhitelistedCustomRes = new MockHttpServletResponse();
        openCustomCors.doFilter(unwhitelistedCustomReq, unwhitelistedCustomRes, new MockFilterChain());
        assertThat(unwhitelistedCustomRes.getStatus()).isEqualTo(403);

        MockHttpServletRequest dangerousCustomReq = new MockHttpServletRequest("OPTIONS", "/oauth2/token");
        dangerousCustomReq.addHeader(HttpHeaders.ORIGIN, "javascript://localhost");
        MockHttpServletResponse dangerousCustomRes = new MockHttpServletResponse();
        openCustomCors.doFilter(dangerousCustomReq, dangerousCustomRes, new MockFilterChain());
        assertThat(dangerousCustomRes.getStatus()).isEqualTo(403);

        // 认证侧守卫在非 prod 与 prod 环境均以 122020 阻断危险或非法语法的 allowedCustomSchemes
        for (String badScheme : List.of("javascript", "file", "data", "123invalid")) {
            SolidExtSsoServerProperties badProps = new SolidExtSsoServerProperties();
            badProps.setEnabled(true);
            badProps.setIssuer(ISSUER);
            badProps.setAdminFrontendOrigin("https://admin.example.com");
            badProps.setAllowedCustomSchemes(List.of(badScheme));
            MockEnvironment devEnv = new MockEnvironment();
            devEnv.setActiveProfiles("dev");
            ExtSsoAuthProdFailFastGuard devGuard = new ExtSsoAuthProdFailFastGuard(
                    badProps, devEnv, beans, providerOf(mock(OAuth2TokenStore.class)));
            assertThatThrownBy(devGuard::validate)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("[122020]");
            ExtSsoAuthProdFailFastGuard prodSchemeGuard = new ExtSsoAuthProdFailFastGuard(
                    badProps, prodEnv, beans, providerOf(mock(OAuth2TokenStore.class)));
            assertThatThrownBy(prodSchemeGuard::validate)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("[122020]");
        }
    }

    @Test
    @DisplayName("PUBLIC 桌面端客户端命中自定义 Scheme 白名单可走通 PKCE S256 换票，且登出/改密钩子可靠吊销令牌家族")
    void shouldCompletePublicClientCustomSchemePkceFlowAndRevokeOnLogoutOrPasswordReset() throws Exception {
        String desktopClientId = "ssocli_desktop";
        String desktopRedirectUri = "solid-desktop://oauth/callback";
        String desktopOrigin = "tauri://localhost";

        extProps.setAllowedCustomSchemes(List.of("solid-desktop", "tauri"));
        oauth2Props.setAllowCustomSchemeRedirect(true);
        lenient().when(runtimeService.getClientByClientId(desktopClientId)).thenReturn(SsoClientRuntimeDTO.builder()
                .id(2L)
                .tenantId(0L)
                .clientId(desktopClientId)
                .clientName("桌面端工作台")
                .clientType("PUBLIC")
                .tokenEndpointAuthMethods(List.of("none"))
                .authorizedGrantTypes(List.of("authorization_code", "refresh_token"))
                .redirectUris(List.of(desktopRedirectUri))
                .postLogoutRedirectUris(List.of("solid-desktop://oauth/logout"))
                .allowedOrigins(List.of(desktopOrigin))
                .allowedScopes(List.of("openid", "profile"))
                .requirePkce(true)
                .autoApprove(false)
                .allowCrossTenant(true)
                .enabled(true)
                .build());
        lenient().when(runtimeService.listAllEnabledAllowedOrigins()).thenReturn(List.of(ALLOWED_ORIGIN, desktopOrigin));
        runtimeCache.evictAllowedOrigins();

        String verifier = "DesktopVerifier_0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ_-";
        String challenge = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));

        MvcResult authResult = mockMvc.perform(get("/oauth2/authorize")
                        .param("client_id", desktopClientId)
                        .param("redirect_uri", desktopRedirectUri)
                        .param("response_type", "code")
                        .param("scope", "openid profile")
                        .param("state", "desk-st-1")
                        .param("code_challenge", challenge)
                        .param("code_challenge_method", "S256"))
                .andExpect(status().isFound())
                .andReturn();
        String location = authResult.getResponse().getHeader(HttpHeaders.LOCATION);
        assertThat(location).startsWith("https://admin.example.com/sso/consent?auth_req_id=");
        String req1 = location.substring(location.indexOf("auth_req_id=") + "auth_req_id=".length());

        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            mockAdminLogin(login, "2", 99L, Instant.now());

            SsoAuthorizeInspectRequest inspectReq = new SsoAuthorizeInspectRequest();
            inspectReq.setAuthReqId(req1);
            SsoAuthorizeInspectVO inspectVO = bridgeService.inspect(inspectReq);

            SsoAuthorizeConfirmRequest confirmReq = new SsoAuthorizeConfirmRequest();
            confirmReq.setAuthReqId(inspectVO.getAuthReqId());
            confirmReq.setApproved(true);
            confirmReq.setApprovedScopes(List.of("openid", "profile"));
            SsoAuthorizeConfirmVO confirmVO = bridgeService.confirm(confirmReq);
            assertThat(confirmVO.getRedirectTo()).startsWith(desktopRedirectUri + "?code=");
            String code = extractQueryParam(confirmVO.getRedirectTo(), "code");

            MvcResult tokenRes = mockMvc.perform(post("/oauth2/token")
                            .header(HttpHeaders.ORIGIN, desktopOrigin)
                            .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                            .content("grant_type=authorization_code&code=" + code
                                    + "&redirect_uri=" + desktopRedirectUri
                                    + "&client_id=" + desktopClientId
                                    + "&code_verifier=" + verifier))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.access_token").isString())
                    .andExpect(jsonPath("$.refresh_token").isString())
                    .andExpect(jsonPath("$.id_token").isString())
                    .andReturn();
            assertThat(tokenRes.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN))
                    .isEqualTo(desktopOrigin);

            JsonNode tokenJson = objectMapper.readTree(tokenRes.getResponse().getContentAsString());
            String refreshToken = tokenJson.path("refresh_token").asText();

            // 模拟末会话登出 / 自助改密触发 SsoAuthPostLogoutHook，立即吊销桌面端令牌家族
            SsoAuthPostLogoutHook postLogoutHook = new SsoAuthPostLogoutHook(
                    providerOf(tokenStore), providerOf(Clock.systemUTC()));
            postLogoutHook.afterLogout(2L, 99L, AuthLogoutReasons.PASSWORD_RESET);

            mockMvc.perform(post("/oauth2/token")
                            .header(HttpHeaders.ORIGIN, desktopOrigin)
                            .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                            .content("grant_type=refresh_token&refresh_token=" + refreshToken
                                    + "&client_id=" + desktopClientId))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("invalid_grant"));
        }
    }

    private static void mockAdminLogin(MockedStatic<LoginHelper> login, String tenantId, long userId, Instant authTime) {
        StpLogic logic = mock(StpLogic.class);
        SaSession tokenSession = mock(SaSession.class);
        when(tokenSession.getCreateTime()).thenReturn(authTime.toEpochMilli());
        when(logic.getTokenValue()).thenReturn("tok-1");
        when(logic.getTokenSessionByToken("tok-1", false)).thenReturn(tokenSession);

        login.when(() -> LoginHelper.isLogin(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(true);
        login.when(() -> LoginHelper.getUserId(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(String.valueOf(userId));
        login.when(() -> LoginHelper.getUserIdAsLong(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(userId);
        login.when(() -> LoginHelper.getTenantId(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(tenantId);
        login.when(() -> LoginHelper.getStpLogic(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(logic);
        login.when(() -> LoginHelper.buildCompositeLoginId(any(), any()))
                .thenAnswer(inv -> inv.getArgument(0) + ":" + inv.getArgument(1));
    }

    private static String extractQueryParam(String url, String key) {
        String query = url.substring(url.indexOf('?') + 1);
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && pair.substring(0, eq).equals(key)) {
                return pair.substring(eq + 1);
            }
        }
        throw new IllegalStateException("未在回调 URL 中找到参数 " + key + ": " + url);
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T bean) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        lenient().when(provider.getIfAvailable()).thenReturn(bean);
        lenient().when(provider.getIfAvailable(any())).thenAnswer(inv -> {
            if (bean != null) {
                return bean;
            }
            java.util.function.Supplier<T> supplier = inv.getArgument(0);
            return supplier.get();
        });
        return provider;
    }
}
