package io.github.atengk.solid.ext.member.storage;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.sun.net.httpserver.HttpServer;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.wechat.mp.http.WechatMpHttpClient;
import io.github.atengk.boot.wechat.mp.model.WechatMpQrCodeRequest;
import io.github.atengk.boot.wechat.mp.model.WechatMpQrCodeResult;
import io.github.atengk.boot.wechat.mp.model.WechatMpSessionResult;
import io.github.atengk.boot.wechat.mp.properties.WechatMpProperties;
import io.github.atengk.boot.wechat.mp.registry.WechatMpConfigRegistry;
import io.github.atengk.boot.wechat.mp.template.WechatMpTemplate;
import io.github.atengk.boot.wechat.mp.token.DefaultWechatMpAccessTokenProvider;
import io.github.atengk.boot.wechat.mp.token.InMemoryWechatMpAccessTokenStore;
import io.github.atengk.solid.ext.member.api.result.ExtMemberResultCode;
import io.github.atengk.solid.ext.member.storage.entity.ExtMemberClient;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberClientMapper;
import io.github.atengk.solid.ext.member.storage.provider.DbWechatMpConfigProvider;
import io.github.atengk.solid.ext.member.storage.service.RemoteMemberAuthServiceImpl;
import io.github.atengk.solid.ext.member.storage.support.MemberCryptoSupport;
import io.github.atengk.solid.ext.member.storage.support.MemberWechatExceptionTranslator;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link DbWechatMpConfigProvider} 接入本地 {@link HttpServer} Mock 微信开放接口端到端测试：
 * 覆盖 {@code stable_token}、{@code code2Session}、{@code getPhoneNumber} 水印校验、
 * {@code getUnlimitedQrCode} PNG 流与 JSON 错嗅探及配置变更热驱逐。
 *
 * @author Ateng
 * @since 2026-12-24
 */
class DbWechatMpConfigProviderAndHttpMockTest {

    private static final byte[] FAKE_PNG = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};

    private HttpServer mockServer;
    private WechatMpTemplate wechatMpTemplate;
    private ExtMemberClientMapper clientMapper;
    private final AtomicReference<String> currentSecret = new AtomicReference<>("secret-v1-123456");
    private final AtomicReference<String> watermarkAppId = new AtomicReference<>("wx20010001");
    private final AtomicReference<Boolean> qrCodeReturnError = new AtomicReference<>(false);
    private final AtomicInteger tokenRequestCount = new AtomicInteger();

    @BeforeAll
    static void initTableInfo() {
        if (TableInfoHelper.getTableInfo(ExtMemberClient.class) == null) {
            MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
            TableInfoHelper.initTableInfo(assistant, ExtMemberClient.class);
        }
    }

    @BeforeEach
    void setUp() throws IOException {
        mockServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockServer.createContext("/cgi-bin/stable_token", exchange -> {
            tokenRequestCount.incrementAndGet();
            String body = "{\"access_token\":\"tok-" + tokenRequestCount.get() + "\",\"expires_in\":7200}";
            writeResponse(exchange, 200, "application/json", body.getBytes(StandardCharsets.UTF_8));
        });
        mockServer.createContext("/sns/jscode2session", exchange -> {
            String body = "{\"openid\":\"o-user-1\",\"unionid\":\"u-user-1\",\"session_key\":\"transient-sk\"}";
            writeResponse(exchange, 200, "application/json", body.getBytes(StandardCharsets.UTF_8));
        });
        mockServer.createContext("/wxa/business/getuserphonenumber", exchange -> {
            String body = "{\"errcode\":0,\"errmsg\":\"ok\",\"phone_info\":{\"phoneNumber\":\"13800138000\",\"purePhoneNumber\":\"13800138000\",\"countryCode\":\"86\",\"watermark\":{\"timestamp\":1700000000,\"appid\":\""
                    + watermarkAppId.get() + "\"}}}";
            writeResponse(exchange, 200, "application/json", body.getBytes(StandardCharsets.UTF_8));
        });
        mockServer.createContext("/wxa/getwxacodeunlimit", exchange -> {
            if (Boolean.TRUE.equals(qrCodeReturnError.get())) {
                byte[] errJson = "{\"errcode\":41030,\"errmsg\":\"invalid page\"}".getBytes(StandardCharsets.UTF_8);
                writeResponse(exchange, 200, "application/json", errJson);
            } else {
                writeResponse(exchange, 200, "image/png", FAKE_PNG);
            }
        });
        mockServer.start();

        int port = mockServer.getAddress().getPort();
        clientMapper = mock(ExtMemberClientMapper.class);
        when(clientMapper.selectOne(any())).thenAnswer(inv -> {
            ExtMemberClient entity = new ExtMemberClient();
            entity.setId(10L);
            entity.setTenantId(2001L);
            entity.setChannelType(MemberCryptoSupport.CHANNEL_WECHAT_MP);
            entity.setAppId("wx20010001");
            entity.setSecretConfigJson("{\"appSecret\":\"" + currentSecret.get() + "\"}");
            entity.setStatus(0);
            return entity;
        });

        WechatMpProperties props = new WechatMpProperties();
        props.setEnabled(true);
        props.setFallbackToDefault(false);
        props.setApiBaseUrl("http://127.0.0.1:" + port);
        props.setAllowInsecureBaseUrlInProd(false);

        DbWechatMpConfigProvider provider = new DbWechatMpConfigProvider(clientMapper);
        WechatMpConfigRegistry registry = new WechatMpConfigRegistry(props, provider);
        WechatMpHttpClient httpClient = new WechatMpHttpClient(props, false);
        InMemoryWechatMpAccessTokenStore tokenStore = new InMemoryWechatMpAccessTokenStore(100);
        DefaultWechatMpAccessTokenProvider tokenProvider =
                new DefaultWechatMpAccessTokenProvider(httpClient, tokenStore, props);
        registry.setAccessTokenInvalidator(tokenProvider::invalidate);
        wechatMpTemplate = new WechatMpTemplate(registry, httpClient, tokenProvider, props);
    }

    @AfterEach
    void tearDown() {
        if (mockServer != null) {
            mockServer.stop(0);
        }
    }

    @Test
    @DisplayName("应端到端跑通 code2Session、getPhoneNumber 水印校验、PNG 小程序码与 JSON 错误嗅探及热驱逐")
    void shouldRunEndToEndWithLocalMockWechatServer() {
        String logicalKey = MemberCryptoSupport.buildLogicalAppKey(2001L, "wx20010001");

        // 1. stable_token 获取与缓存复用，evict 后重新拉取
        String token1 = wechatMpTemplate.getAccessToken(logicalKey);
        assertThat(token1).isEqualTo("tok-1");
        assertThat(wechatMpTemplate.getAccessToken(logicalKey)).isEqualTo("tok-1");
        currentSecret.set("secret-v2-654321");
        wechatMpTemplate.evictConfig(logicalKey, true);
        String token2 = wechatMpTemplate.getAccessToken(logicalKey);
        assertThat(token2).isEqualTo("tok-2");

        // 2. code2Session
        WechatMpSessionResult session = wechatMpTemplate.code2Session(logicalKey, "mock-js-code");
        assertThat(session.getOpenId()).isEqualTo("o-user-1");
        assertThat(session.getUnionId()).isEqualTo("u-user-1");

        // 3. getPhoneNumber 水印匹配放行，不匹配拒止 127014
        RemoteMemberAuthServiceImpl authHelper = new RemoteMemberAuthServiceImpl(
                null, null, null, null, null, null, null, null);
        String phone = authHelper.fetchAndVerifyWechatPhone(wechatMpTemplate, logicalKey, "wx20010001", "pc-ok");
        assertThat(phone).isEqualTo("13800138000");

        watermarkAppId.set("wx-other-app");
        assertThatThrownBy(() -> authHelper.fetchAndVerifyWechatPhone(
                wechatMpTemplate, logicalKey, "wx20010001", "pc-mismatch"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtMemberResultCode.WECHAT_PHONE_FAILED.getCode());

        // 4. getUnlimitedQrCode PNG 正常流与 JSON 错误嗅探转译 127016
        WechatMpQrCodeResult qr = wechatMpTemplate.getUnlimitedQrCode(logicalKey, WechatMpQrCodeRequest.of("s=1"));
        assertThat(qr.getContent()).isEqualTo(FAKE_PNG);

        qrCodeReturnError.set(true);
        assertThatThrownBy(() -> {
            try {
                wechatMpTemplate.getUnlimitedQrCode(logicalKey, WechatMpQrCodeRequest.of("s=2"));
            } catch (io.github.atengk.boot.wechat.mp.exception.WechatMpException ex) {
                throw MemberWechatExceptionTranslator.translate(ex);
            }
        }).isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtMemberResultCode.WECHAT_QRCODE_FAILED.getCode());
    }

    private static void writeResponse(
            com.sun.net.httpserver.HttpExchange exchange,
            int status,
            String contentType,
            byte[] body
    ) throws IOException {
        exchange.getResponseHeaders().add("Content-Type", contentType);
        exchange.sendResponseHeaders(status, body.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(body);
        }
    }
}
