package io.github.atengk.solid.ext.auth.social.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.social.config.DingtalkAppConfig;
import io.github.atengk.boot.social.config.OidcAppConfig;
import io.github.atengk.boot.social.config.WecomAppConfig;
import io.github.atengk.boot.social.factory.SocialAppFactory;
import io.github.atengk.boot.social.http.RestClientSocialHttpClient;
import io.github.atengk.boot.social.model.SocialCallback;
import io.github.atengk.boot.social.model.SocialExchangeResult;
import io.github.atengk.boot.social.model.SocialProviderType;
import io.github.atengk.boot.social.model.SocialUser;
import io.github.atengk.boot.social.model.StateContext;
import io.github.atengk.boot.social.properties.AtengSocialProperties;
import io.github.atengk.boot.social.provider.DingtalkOAuthProvider;
import io.github.atengk.boot.social.provider.FeishuOAuthProvider;
import io.github.atengk.boot.social.provider.GiteeOAuthProvider;
import io.github.atengk.boot.social.provider.GithubOAuthProvider;
import io.github.atengk.boot.social.provider.OidcOAuthProvider;
import io.github.atengk.boot.social.provider.SocialProviderRegistry;
import io.github.atengk.boot.social.provider.WechatOpenOAuthProvider;
import io.github.atengk.boot.social.provider.WecomOAuthProvider;
import io.github.atengk.boot.social.state.InMemorySocialStateStore;
import io.github.atengk.boot.social.state.SocialStateStore;
import io.github.atengk.boot.social.template.SocialAuthTemplate;
import io.github.atengk.boot.social.ticket.InMemoryBindTicketStore;
import io.github.atengk.boot.social.session.NoopSocialSessionManager;
import io.github.atengk.solid.ext.auth.social.auth.config.SolidSocialAppConfigProvider;
import io.github.atengk.solid.ext.auth.social.auth.model.NormalizedSocialIdentity;
import io.github.atengk.solid.ext.auth.social.auth.properties.SolidExtAuthSocialProperties;
import io.github.atengk.solid.ext.auth.social.auth.support.SocialIdentityNormalizer;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.util.MultiValueMap;
import org.springframework.web.util.UriComponentsBuilder;

import java.math.BigInteger;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 基于离线 {@link MockWebServer} 验证全部 7 个社交平台协议适配器与 {@code B50} 动态 {@code callbackRedirectUri}
 * 在授权与换码阶段一致回放，并检验 {@link SocialIdentityNormalizer} 7 平台确定性身份归一与安全头像过滤。
 *
 * @author Ateng
 * @since 2026-12-08
 */
class SocialSevenProvidersMockWebServerTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String TEST_CALLBACK_URI = "http://localhost:28001/auth/social/callback";

    private static MockWebServer mockWebServer;
    private static KeyPair oidcRsaKeyPair;
    private static final AtomicReference<String> OIDC_NONCE_HOLDER = new AtomicReference<>("nonce-default");
    private static final Map<String, String> CAPTURED_TOKEN_BODIES = new ConcurrentHashMap<>();

    @BeforeAll
    static void startMockIdpServer() throws Exception {
        KeyPairGenerator keyGen = KeyPairGenerator.getInstance("RSA");
        keyGen.initialize(2048);
        oidcRsaKeyPair = keyGen.generateKeyPair();

        mockWebServer = new MockWebServer();
        mockWebServer.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                try {
                    return handleDispatch(request);
                } catch (Exception ex) {
                    return new MockResponse().setResponseCode(500).setBody(ex.getMessage());
                }
            }
        });
        mockWebServer.start();
    }

    @AfterAll
    static void stopMockIdpServer() throws Exception {
        if (mockWebServer != null) {
            mockWebServer.shutdown();
        }
    }

    @Test
    @DisplayName("应当离线穿透 7 平台授权、B50 callbackRedirectUri 换码回放及确定性身份归一")
    void shouldExecuteSevenProvidersAndB50CallbackReplayOffline() {
        SolidExtAuthSocialProperties extProps = buildAllSevenProvidersProperties();
        AtengSocialProperties bootProps = new AtengSocialProperties();
        bootProps.setAllowedRedirectDomains(List.of("localhost"));

        RestClientSocialHttpClient httpClient = new RestClientSocialHttpClient();
        String mockBaseUrl = mockWebServer.url("/").toString().replaceAll("/$", "");
        httpClient.setUrlRewriter(url -> rewriteToMockServer(url, mockBaseUrl));

        SocialProviderRegistry registry = new SocialProviderRegistry(List.of(
                new WecomOAuthProvider(httpClient),
                new DingtalkOAuthProvider(httpClient),
                new FeishuOAuthProvider(httpClient),
                new WechatOpenOAuthProvider(httpClient),
                new GithubOAuthProvider(httpClient),
                new GiteeOAuthProvider(httpClient),
                new OidcOAuthProvider(httpClient)
        ));

        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("solidSocialAppConfigProvider", new SolidSocialAppConfigProvider(extProps));
        SocialAppFactory appFactory = new SocialAppFactory(
                bootProps,
                beanFactory.getBeanProvider(io.github.atengk.boot.social.spi.SocialAppConfigProvider.class),
                httpClient
        );
        SocialStateStore stateStore = new InMemorySocialStateStore();
        SocialAuthTemplate template = new SocialAuthTemplate(
                appFactory,
                registry,
                stateStore,
                new InMemoryBindTicketStore(),
                beanFactory.getBeanProvider(io.github.atengk.boot.social.spi.SocialUserDetailsService.class),
                new NoopSocialSessionManager(),
                bootProps,
                null
        );
        SocialIdentityNormalizer normalizer = new SocialIdentityNormalizer();

        // 1. WECOM: externalScope=corpid, externalUserId=userid
        SocialExchangeResult wecomRes = runAuthAndExchange(template, "wecom-main", "wecom-code");
        NormalizedSocialIdentity wecomId = normalizer.normalize("wecom-main", "WECOM", wecomRes.getSocialUser());
        assertThat(wecomId.externalScope()).isEqualTo("corp-wecom-1");
        assertThat(wecomId.externalUserId()).isEqualTo("wecom-u1");

        // 2. DINGTALK: externalScope 固定 "", unionId 优先
        SocialExchangeResult dingRes = runAuthAndExchange(template, "dingtalk", "ding-code");
        NormalizedSocialIdentity dingId = normalizer.normalize("dingtalk", "DINGTALK", dingRes.getSocialUser());
        assertThat(dingId.externalScope()).isEmpty();
        assertThat(dingId.externalUserId()).isEqualTo("dt-union-1");
        assertThat(dingId.externalOpenId()).isEqualTo("dt-open-1");

        // 3. FEISHU: 保留 tenant_key 并在 token body 校验 B50 redirect_uri 回放
        SocialExchangeResult feishuRes = runAuthAndExchange(template, "feishu", "fs-code");
        NormalizedSocialIdentity feishuId = normalizer.normalize("feishu", "FEISHU", feishuRes.getSocialUser());
        assertThat(feishuId.externalScope()).isEqualTo("fs-tenant-1");
        assertThat(feishuId.externalUserId()).isEqualTo("fs-union-1");
        assertThat(CAPTURED_TOKEN_BODIES.get("feishu")).contains("\"redirect_uri\":\"" + TEST_CALLBACK_URI + "\"");

        // 4. WECHAT_OPEN: externalScope 固定 "", 优先 unionId，若非 http 头像则置 null
        SocialExchangeResult wechatRes = runAuthAndExchange(template, "wechat-open", "wx-code");
        NormalizedSocialIdentity wechatId = normalizer.normalize("wechat-open", "WECHAT_OPEN", wechatRes.getSocialUser());
        assertThat(wechatId.externalScope()).isEmpty();
        assertThat(wechatId.externalUserId()).isEqualTo("wx-union-1");
        assertThat(wechatId.externalOpenId()).isEqualTo("wx-open-1");
        assertThat(wechatId.externalAvatar()).isNull();

        // 5. GITHUB: externalScope 固定 "", token body 校验 B50 redirect_uri 回放
        SocialExchangeResult githubRes = runAuthAndExchange(template, "github", "gh-code");
        NormalizedSocialIdentity githubId = normalizer.normalize("github", "GITHUB", githubRes.getSocialUser());
        assertThat(githubId.externalScope()).isEmpty();
        assertThat(githubId.externalUserId()).isEqualTo("10086");
        assertThat(CAPTURED_TOKEN_BODIES.get("github")).contains(encodeForm(TEST_CALLBACK_URI));

        // 6. GITEE: externalScope 固定 "", token body 校验 B50 redirect_uri 回放
        SocialExchangeResult giteeRes = runAuthAndExchange(template, "gitee", "ge-code");
        NormalizedSocialIdentity giteeId = normalizer.normalize("gitee", "GITEE", giteeRes.getSocialUser());
        assertThat(giteeId.externalScope()).isEmpty();
        assertThat(giteeId.externalUserId()).isEqualTo("20086");
        assertThat(CAPTURED_TOKEN_BODIES.get("gitee")).contains(encodeForm(TEST_CALLBACK_URI));

        // 7. OIDC: externalScope=iss, externalUserId=sub, RS256 验签及 B50 redirect_uri 回放
        SocialExchangeResult oidcRes = runAuthAndExchange(template, "oidc-main", "oidc-code");
        NormalizedSocialIdentity oidcId = normalizer.normalize("oidc-main", "OIDC", oidcRes.getSocialUser());
        assertThat(oidcId.externalScope()).isEqualTo("https://idp.example.com");
        assertThat(oidcId.externalUserId()).isEqualTo("oidc-sub-1");
        assertThat(oidcId.externalAvatar()).isEqualTo("https://cdn.example.com/oidc.png");
        assertThat(CAPTURED_TOKEN_BODIES.get("oidc")).contains(encodeForm(TEST_CALLBACK_URI));
    }

    private static SocialExchangeResult runAuthAndExchange(
            SocialAuthTemplate template,
            String providerKey,
            String code
    ) {
        String authUrl = template.getAuthorizeUrl(
                providerKey,
                StateContext.builder()
                        .appKey(providerKey)
                        .tenantId("0")
                        .callbackRedirectUri(TEST_CALLBACK_URI)
                        .build()
        );
        URI parsed = URI.create(authUrl);
        MultiValueMap<String, String> queryParams = UriComponentsBuilder.fromUri(parsed).build().getQueryParams();
        String state = URLDecoder.decode(queryParams.getFirst("state"), StandardCharsets.UTF_8);
        if (queryParams.containsKey("nonce")) {
            OIDC_NONCE_HOLDER.set(URLDecoder.decode(queryParams.getFirst("nonce"), StandardCharsets.UTF_8));
        }
        String rawRedirectParam = queryParams.getFirst("redirect_uri");
        if (rawRedirectParam != null) {
            assertThat(URLDecoder.decode(rawRedirectParam, StandardCharsets.UTF_8)).isEqualTo(TEST_CALLBACK_URI);
        }
        return template.exchangeUser(
                providerKey,
                SocialCallback.builder().state(state).code(code).build()
        );
    }

    private static SolidExtAuthSocialProperties buildAllSevenProvidersProperties() {
        SolidExtAuthSocialProperties props = new SolidExtAuthSocialProperties();
        props.setEnabled(true);
        props.setAllowedRedirectOrigins(List.of("http://localhost:28001"));

        SolidExtAuthSocialProperties.ProviderItem wecom = baseItem(SocialProviderType.WECOM.getCode(), "corp-wecom-1");
        WecomAppConfig wecomAppConfig = new WecomAppConfig();
        wecomAppConfig.setAgentId("100001");
        wecom.setWecom(wecomAppConfig);
        props.getProviders().put("wecom-main", wecom);

        SolidExtAuthSocialProperties.ProviderItem ding = baseItem(SocialProviderType.DINGTALK.getCode(), "dt-client");
        DingtalkAppConfig dtConfig = new DingtalkAppConfig();
        dtConfig.setCorpId("ding-corp-1");
        ding.setDingtalk(dtConfig);
        props.getProviders().put("dingtalk", ding);

        props.getProviders().put("feishu", baseItem(SocialProviderType.FEISHU.getCode(), "fs-client"));
        props.getProviders().put("wechat-open", baseItem(SocialProviderType.WECHAT_OPEN.getCode(), "wx-client"));
        props.getProviders().put("github", baseItem(SocialProviderType.GITHUB.getCode(), "gh-client"));
        props.getProviders().put("gitee", baseItem(SocialProviderType.GITEE.getCode(), "ge-client"));

        SolidExtAuthSocialProperties.ProviderItem oidc = baseItem(SocialProviderType.OIDC.getCode(), "oidc-client");
        OidcAppConfig oidcConfig = new OidcAppConfig();
        oidcConfig.setIssuerUri("https://idp.example.com");
        oidc.setOidc(oidcConfig);
        props.getProviders().put("oidc-main", oidc);

        return props;
    }

    private static SolidExtAuthSocialProperties.ProviderItem baseItem(String providerType, String clientId) {
        SolidExtAuthSocialProperties.ProviderItem item = new SolidExtAuthSocialProperties.ProviderItem();
        item.setEnabled(true);
        item.setProvider(providerType);
        item.setClientId(clientId);
        item.setClientSecret("secret-" + clientId);
        item.setRedirectUri("http://localhost:28000/auth/social/callback");
        return item;
    }

    private static String rewriteToMockServer(String originalUrl, String mockBaseUrl) {
        if (originalUrl.startsWith("https://qyapi.weixin.qq.com")) {
            return mockBaseUrl + "/wecom" + originalUrl.substring("https://qyapi.weixin.qq.com".length());
        }
        if (originalUrl.startsWith("https://api.dingtalk.com")) {
            return mockBaseUrl + "/dingtalk" + originalUrl.substring("https://api.dingtalk.com".length());
        }
        if (originalUrl.startsWith("https://open.feishu.cn")) {
            return mockBaseUrl + "/feishu" + originalUrl.substring("https://open.feishu.cn".length());
        }
        if (originalUrl.startsWith("https://api.weixin.qq.com")) {
            return mockBaseUrl + "/wechat" + originalUrl.substring("https://api.weixin.qq.com".length());
        }
        if (originalUrl.startsWith("https://github.com")) {
            return mockBaseUrl + "/github-web" + originalUrl.substring("https://github.com".length());
        }
        if (originalUrl.startsWith("https://api.github.com")) {
            return mockBaseUrl + "/github-api" + originalUrl.substring("https://api.github.com".length());
        }
        if (originalUrl.startsWith("https://gitee.com")) {
            return mockBaseUrl + "/gitee" + originalUrl.substring("https://gitee.com".length());
        }
        if (originalUrl.startsWith("https://idp.example.com")) {
            return mockBaseUrl + "/oidc" + originalUrl.substring("https://idp.example.com".length());
        }
        return originalUrl;
    }

    private static MockResponse handleDispatch(RecordedRequest request) throws Exception {
        String path = request.getPath();
        String body = request.getBody().readUtf8();
        if (path == null) {
            return new MockResponse().setResponseCode(404);
        }
        if (path.startsWith("/wecom/cgi-bin/gettoken")) {
            return json(Map.of("errcode", 0, "errmsg", "ok", "access_token", "wc-corp-token", "expires_in", 7200));
        }
        if (path.startsWith("/wecom/cgi-bin/auth/getuserinfo")) {
            return json(Map.of("errcode", 0, "errmsg", "ok", "userid", "wecom-u1", "openid", "wecom-open-1"));
        }
        if (path.startsWith("/dingtalk/v1.0/oauth2/userAccessToken")) {
            return json(Map.of("accessToken", "dt-token-1", "refreshToken", "dt-rt", "expireIn", 7200));
        }
        if (path.startsWith("/dingtalk/v1.0/contact/users/me")) {
            return json(Map.of(
                    "unionId", "dt-union-1",
                    "openId", "dt-open-1",
                    "corpId", "ding-corp-1",
                    "nick", "Ding User",
                    "avatarUrl", "https://cdn.example.com/dt.png"
            ));
        }
        if (path.startsWith("/feishu/open-apis/authen/v2/oauth/token")) {
            CAPTURED_TOKEN_BODIES.put("feishu", body);
            return json(Map.of(
                    "code", 0,
                    "msg", "success",
                    "access_token", "fs-token-1",
                    "refresh_token", "fs-rt",
                    "expires_in", 7200,
                    "token_type", "Bearer"
            ));
        }
        if (path.startsWith("/feishu/open-apis/authen/v1/user_info")) {
            return json(Map.of(
                    "code", 0,
                    "msg", "success",
                    "data", Map.of(
                            "tenant_key", "fs-tenant-1",
                            "union_id", "fs-union-1",
                            "open_id", "fs-open-1",
                            "name", "Feishu User",
                            "en_name", "feishu_user",
                            "avatar_url", "https://cdn.example.com/fs.png"
                    )
            ));
        }
        if (path.startsWith("/wechat/sns/oauth2/access_token")) {
            return json(Map.of(
                    "access_token", "wx-token-1",
                    "expires_in", 7200,
                    "refresh_token", "wx-rt",
                    "openid", "wx-open-1",
                    "unionid", "wx-union-1"
            ));
        }
        if (path.startsWith("/wechat/sns/userinfo")) {
            return json(Map.of(
                    "openid", "wx-open-1",
                    "unionid", "wx-union-1",
                    "nickname", "WeChat User",
                    "headimgurl", "javascript:alert(1)"
            ));
        }
        if (path.startsWith("/github-web/login/oauth/access_token")) {
            CAPTURED_TOKEN_BODIES.put("github", body);
            return json(Map.of("access_token", "gh-token-1", "token_type", "bearer", "scope", "read:user"));
        }
        if (path.startsWith("/github-api/user")) {
            return json(Map.of(
                    "id", 10086,
                    "login", "octocat",
                    "name", "Octocat",
                    "avatar_url", "https://cdn.example.com/gh.png"
            ));
        }
        if (path.startsWith("/gitee/oauth/token")) {
            CAPTURED_TOKEN_BODIES.put("gitee", body);
            return json(Map.of("access_token", "ge-token-1", "token_type", "bearer", "expires_in", 86400));
        }
        if (path.startsWith("/gitee/api/v5/user")) {
            return json(Map.of(
                    "id", 20086,
                    "login", "giteecat",
                    "name", "Gitee Cat",
                    "avatar_url", "https://cdn.example.com/ge.png"
            ));
        }
        if (path.startsWith("/oidc/.well-known/openid-configuration")) {
            return json(Map.of(
                    "issuer", "https://idp.example.com",
                    "authorization_endpoint", "https://idp.example.com/authorize",
                    "token_endpoint", "https://idp.example.com/token",
                    "userinfo_endpoint", "https://idp.example.com/userinfo",
                    "jwks_uri", "https://idp.example.com/jwks",
                    "id_token_signing_alg_values_supported", List.of("RS256")
            ));
        }
        if (path.startsWith("/oidc/jwks")) {
            RSAPublicKey publicKey = (RSAPublicKey) oidcRsaKeyPair.getPublic();
            return json(Map.of(
                    "keys", List.of(Map.of(
                            "kty", "RSA",
                            "use", "sig",
                            "alg", "RS256",
                            "kid", "test-kid-1",
                            "n", base64UrlUnsigned(publicKey.getModulus()),
                            "e", base64UrlUnsigned(publicKey.getPublicExponent())
                    ))
            ));
        }
        if (path.startsWith("/oidc/token")) {
            CAPTURED_TOKEN_BODIES.put("oidc", body);
            String idToken = signIdToken(OIDC_NONCE_HOLDER.get());
            return json(Map.of(
                    "access_token", "oidc-token-1",
                    "token_type", "Bearer",
                    "expires_in", 3600,
                    "id_token", idToken
            ));
        }
        if (path.startsWith("/oidc/userinfo")) {
            return json(Map.of(
                    "sub", "oidc-sub-1",
                    "preferred_username", "oidc_user",
                    "name", "OIDC User",
                    "picture", "https://cdn.example.com/oidc.png"
            ));
        }
        return new MockResponse().setResponseCode(404).setBody("Unhandled path: " + path);
    }

    private static String signIdToken(String nonce) throws Exception {
        long now = Instant.now().getEpochSecond();
        String headerJson = MAPPER.writeValueAsString(Map.of("alg", "RS256", "typ", "JWT", "kid", "test-kid-1"));
        String payloadJson = MAPPER.writeValueAsString(Map.of(
                "iss", "https://idp.example.com",
                "sub", "oidc-sub-1",
                "aud", "oidc-client",
                "nonce", nonce,
                "iat", now - 5,
                "exp", now + 300
        ));
        String header = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(headerJson.getBytes(StandardCharsets.UTF_8));
        String payload = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
        String signingInput = header + "." + payload;

        Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initSign((RSAPrivateKey) oidcRsaKeyPair.getPrivate());
        signature.update(signingInput.getBytes(StandardCharsets.UTF_8));
        String sig = Base64.getUrlEncoder().withoutPadding().encodeToString(signature.sign());
        return signingInput + "." + sig;
    }

    private static String base64UrlUnsigned(BigInteger value) {
        byte[] bytes = value.toByteArray();
        if (bytes.length > 1 && bytes[0] == 0) {
            byte[] trimmed = new byte[bytes.length - 1];
            System.arraycopy(bytes, 1, trimmed, 0, trimmed.length);
            bytes = trimmed;
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static MockResponse json(Object payload) throws Exception {
        return new MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json;charset=UTF-8")
                .setBody(MAPPER.writeValueAsString(payload));
    }

    private static String encodeForm(String value) {
        return java.net.URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
