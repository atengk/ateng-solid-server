package io.github.atengk.solid.ext.open.platform;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.util.DigestUtil;
import io.github.atengk.boot.satoken.annotation.Anonymous;
import io.github.atengk.boot.web.idempotent.store.IdempotentKeyStore;
import io.github.atengk.boot.web.ratelimit.store.RateLimiterStore;
import io.github.atengk.boot.web.sign.signer.HmacSha256Signer;
import io.github.atengk.boot.web.sign.util.SignCanonicalUtil;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.open.OpenAppContextHolder;
import io.github.atengk.solid.common.spi.open.OpenPlatformScope;
import io.github.atengk.solid.common.spi.open.ScopeMatchMode;
import io.github.atengk.solid.ext.open.platform.entity.ExtOpenApp;
import io.github.atengk.solid.ext.open.platform.entity.ExtOpenCallLog;
import io.github.atengk.solid.ext.open.platform.entity.ExtOpenWebhook;
import io.github.atengk.solid.ext.open.platform.enums.ExtOpenPlatformResultCode;
import io.github.atengk.solid.ext.open.platform.mapper.ExtOpenAppMapper;
import io.github.atengk.solid.ext.open.platform.mapper.ExtOpenCallLogMapper;
import io.github.atengk.solid.ext.open.platform.mapper.ExtOpenWebhookMapper;
import io.github.atengk.solid.ext.open.platform.properties.SolidExtOpenPlatformProperties;
import io.github.atengk.solid.ext.open.platform.request.OpenAppUpdateRequest;
import io.github.atengk.solid.ext.open.platform.service.OpenAppManageService;
import io.github.atengk.solid.ext.open.platform.service.OpenCallLogService;
import io.github.atengk.solid.ext.open.platform.support.OpenPlatformCacheService;
import io.github.atengk.solid.ext.open.platform.support.OpenPlatformNonceRateLimitSupport;
import io.github.atengk.solid.ext.open.platform.support.OpenPlatformScopeRegistry;
import io.github.atengk.solid.ext.open.platform.web.OpenPlatformAuthFilter;
import io.github.atengk.solid.ext.open.platform.web.OpenPlatformScopeInterceptor;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link OpenPlatformAuthFilter} 与 {@link OpenPlatformScopeInterceptor} 路径级 Fail-Closed 安全防线单元测试。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@ExtendWith(MockitoExtension.class)
class OpenPlatformAuthFilterTest {

    private static final String APP_KEY = "ak_unit_test_001";
    private static final String PRIMARY_SECRET = "sk_primary_secret_0123456789abcdef";
    private static final String SECONDARY_SECRET = "sk_secondary_secret_fedcba9876543210";
    private static final HmacSha256Signer SIGNER = new HmacSha256Signer();

    @Mock
    private ExtOpenAppMapper extOpenAppMapper;

    @Mock
    private ExtOpenCallLogMapper extOpenCallLogMapper;

    @Mock
    private RemoteTenantService remoteTenantService;

    private SolidExtOpenPlatformProperties properties;
    private StaticListableBeanFactory beanFactory;
    private OpenPlatformCacheService cacheService;
    private OpenPlatformNonceRateLimitSupport nonceRateLimitSupport;
    private OpenCallLogService callLogService;
    private OpenPlatformAuthFilter filter;
    private OpenPlatformScopeInterceptor scopeInterceptor;

    @BeforeAll
    static void initMybatisPlusTableInfo() {
        MybatisConfiguration config = new MybatisConfiguration();
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(config, "");
        TableInfoHelper.initTableInfo(assistant, ExtOpenApp.class);
        TableInfoHelper.initTableInfo(assistant, ExtOpenWebhook.class);
    }

    @BeforeEach
    void setUp() {
        properties = new SolidExtOpenPlatformProperties();
        properties.setEnabled(true);
        properties.setCacheTtlSeconds(0L);
        properties.setLogUnknownApp(false);

        beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("remoteTenantService", remoteTenantService);
        SolidTenantProperties tenantProps = new SolidTenantProperties();
        tenantProps.setEnabled(true);
        beanFactory.addBean("solidTenantProperties", tenantProps);

        cacheService = new OpenPlatformCacheService(
                extOpenAppMapper,
                properties,
                beanFactory.getBeanProvider(StringRedisTemplate.class)
        );
        nonceRateLimitSupport = new OpenPlatformNonceRateLimitSupport(
                properties,
                beanFactory.getBeanProvider(IdempotentKeyStore.class),
                beanFactory.getBeanProvider(RateLimiterStore.class),
                beanFactory.getBeanProvider(StringRedisTemplate.class)
        );
        callLogService = new OpenCallLogService(
                extOpenCallLogMapper,
                extOpenAppMapper,
                beanFactory.getBeanProvider(SolidTenantProperties.class),
                Runnable::run
        );
        filter = new OpenPlatformAuthFilter(
                properties,
                cacheService,
                nonceRateLimitSupport,
                callLogService,
                beanFactory.getBeanProvider(RemoteTenantService.class)
        );
        scopeInterceptor = new OpenPlatformScopeInterceptor();
        lenient().when(remoteTenantService.isTenantAvailable(anyLong())).thenReturn(true);
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
        OpenAppContextHolder.clear();
        nonceRateLimitSupport.destroy();
    }

    @Test
    @DisplayName("缺失必填头返 401；未知 AppKey 默认仅 WARN 不写库且返 401")
    void shouldRejectMissingHeadersAndUnknownAppWithoutPersistingLog() throws Exception {
        MockHttpServletRequest missingReq = new MockHttpServletRequest("GET", "/open/v1/ping");
        MockHttpServletResponse missingRes = new MockHttpServletResponse();
        filter.doFilter(missingReq, missingRes, new MockFilterChain());

        assertThat(missingRes.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED.value());
        assertThat(missingRes.getContentAsString(StandardCharsets.UTF_8))
                .contains(String.valueOf(ExtOpenPlatformResultCode.OPEN_AUTH_HEADERS_MISSING.getCode()));
        verify(extOpenCallLogMapper, never()).insert(any(ExtOpenCallLog.class));

        when(extOpenAppMapper.selectOne(any())).thenReturn(null);
        MockHttpServletRequest unknownReq = signedRequest(
                "GET", "/open/v1/ping", "ak_unknown", PRIMARY_SECRET,
                String.valueOf(Instant.now().getEpochSecond()), "nonce_u1", new byte[0]
        );
        MockHttpServletResponse unknownRes = new MockHttpServletResponse();
        filter.doFilter(unknownReq, unknownRes, new MockFilterChain());

        assertThat(unknownRes.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED.value());
        assertThat(unknownRes.getContentAsString(StandardCharsets.UTF_8))
                .contains(String.valueOf(ExtOpenPlatformResultCode.OPEN_APP_NOT_FOUND.getCode()));
        verify(extOpenCallLogMapper, never()).insert(any(ExtOpenCallLog.class));
    }

    @Test
    @DisplayName("拦截停用/过期/失效租户/非白名单 IP 返回 403，拦截超窗与错误签名返回 401")
    void shouldRejectInvalidStateTenantIpTimestampAndSignature() throws Exception {
        // 1. 应用停用 -> 403
        ExtOpenApp disabledApp = validApp(10L, "[\"open:ping:read\"]");
        disabledApp.setStatus(CommonStatusEnum.DISABLED.getCode());
        when(extOpenAppMapper.selectOne(any())).thenReturn(disabledApp);
        assertReject(
                signedRequest("GET", "/open/v1/ping", APP_KEY, PRIMARY_SECRET, nowSec(), "n1", new byte[0]),
                HttpStatus.FORBIDDEN,
                ExtOpenPlatformResultCode.OPEN_APP_DISABLED
        );

        // 2. 应用过期 -> 403
        ExtOpenApp expiredApp = validApp(10L, "[\"open:ping:read\"]");
        expiredApp.setExpireTime(LocalDateTime.now().minusMinutes(5));
        when(extOpenAppMapper.selectOne(any())).thenReturn(expiredApp);
        assertReject(
                signedRequest("GET", "/open/v1/ping", APP_KEY, PRIMARY_SECRET, nowSec(), "n2", new byte[0]),
                HttpStatus.FORBIDDEN,
                ExtOpenPlatformResultCode.OPEN_APP_EXPIRED
        );

        // 3. 租户不可用 -> 403
        ExtOpenApp badTenantApp = validApp(202L, "[\"open:ping:read\"]");
        when(extOpenAppMapper.selectOne(any())).thenReturn(badTenantApp);
        when(remoteTenantService.isTenantAvailable(202L)).thenReturn(false);
        assertReject(
                signedRequest("GET", "/open/v1/ping", APP_KEY, PRIMARY_SECRET, nowSec(), "n3", new byte[0]),
                HttpStatus.FORBIDDEN,
                ExtOpenPlatformResultCode.OPEN_TENANT_UNAVAILABLE
        );

        // 4. 非白名单 IP -> 403
        when(remoteTenantService.isTenantAvailable(10L)).thenReturn(true);
        ExtOpenApp ipGuardedApp = validApp(10L, "[\"open:ping:read\"]");
        ipGuardedApp.setIpWhitelist("192.168.10.0/24");
        when(extOpenAppMapper.selectOne(any())).thenReturn(ipGuardedApp);
        MockHttpServletRequest ipReq = signedRequest(
                "GET", "/open/v1/ping", APP_KEY, PRIMARY_SECRET, nowSec(), "n4", new byte[0]
        );
        ipReq.setRemoteAddr("10.0.0.5");
        assertReject(ipReq, HttpStatus.FORBIDDEN, ExtOpenPlatformResultCode.OPEN_IP_FORBIDDEN);

        // 5. 时间戳超窗 -> 401
        ExtOpenApp okApp = validApp(10L, "[\"open:ping:read\"]");
        when(extOpenAppMapper.selectOne(any())).thenReturn(okApp);
        String expiredTs = String.valueOf(Instant.now().minusSeconds(600).getEpochSecond());
        assertReject(
                signedRequest("GET", "/open/v1/ping", APP_KEY, PRIMARY_SECRET, expiredTs, "n5", new byte[0]),
                HttpStatus.UNAUTHORIZED,
                ExtOpenPlatformResultCode.OPEN_TIMESTAMP_EXPIRED
        );

        // 6. 错签名 -> 401
        assertReject(
                signedRequest("GET", "/open/v1/ping", APP_KEY, "sk_wrong_secret", nowSec(), "n6", new byte[0]),
                HttpStatus.UNAUTHORIZED,
                ExtOpenPlatformResultCode.OPEN_SIGNATURE_INVALID
        );
    }

    @Test
    @DisplayName("重复 Nonce 与存储异常 Fail-Closed 均返回 401，超过 1MB 请求体返回 400")
    void shouldRejectReplayedNonceStoreFailureAndOversizedBody() throws Exception {
        ExtOpenApp okApp = validApp(10L, "[\"open:ping:read\"]");
        when(extOpenAppMapper.selectOne(any())).thenReturn(okApp);

        // 首次成功，二次同 Nonce 返 401
        String ts = nowSec();
        MockHttpServletRequest first = signedRequest(
                "GET", "/open/v1/ping", APP_KEY, PRIMARY_SECRET, ts, "same-nonce", new byte[0]
        );
        MockHttpServletResponse firstRes = new MockHttpServletResponse();
        filter.doFilter(first, firstRes, new MockFilterChain());
        assertThat(firstRes.getStatus()).isEqualTo(HttpStatus.OK.value());

        MockHttpServletRequest second = signedRequest(
                "GET", "/open/v1/ping", APP_KEY, PRIMARY_SECRET, ts, "same-nonce", new byte[0]
        );
        assertReject(second, HttpStatus.UNAUTHORIZED, ExtOpenPlatformResultCode.OPEN_NONCE_REPLAYED);

        // 存储故障 Fail-Closed -> 401
        IdempotentKeyStore failingStore = mock(IdempotentKeyStore.class);
        when(failingStore.tryLock(anyString(), anyLong(), any(TimeUnit.class)))
                .thenThrow(new QueryTimeoutException("Redis down"));
        beanFactory.addBean("idempotentKeyStore", failingStore);
        assertReject(
                signedRequest("GET", "/open/v1/ping", APP_KEY, PRIMARY_SECRET, nowSec(), "n-fail", new byte[0]),
                HttpStatus.UNAUTHORIZED,
                ExtOpenPlatformResultCode.OPEN_NONCE_REPLAYED
        );

        // 请求体超过 1MB -> 400
        byte[] oversized = new byte[1024 * 1024 + 16];
        MockHttpServletRequest bigReq = new MockHttpServletRequest("POST", "/open/v1/echo");
        bigReq.setContent(oversized);
        assertReject(bigReq, HttpStatus.BAD_REQUEST, ExtOpenPlatformResultCode.OPEN_BODY_TOO_LARGE);
    }

    @Test
    @DisplayName("有效副密钥验签通过并按应用租户覆盖外部 X-Tenant-Id，动态限流超额返 429 且 finally 复位上下文")
    void shouldSupportSecondarySecretTenantLockRateLimitAndCleanup() throws Exception {
        ExtOpenApp app = validApp(88L, "[\"open:ping:read\"]");
        app.setSecondarySecret(SECONDARY_SECRET);
        app.setSecondarySecretExpireTime(LocalDateTime.now().plusHours(2));
        app.setRateLimitPerMinute(1);
        when(extOpenAppMapper.selectOne(any())).thenReturn(app);

        TenantContextHolder.setTenantId(999L);
        AtomicReference<String> seenTenantInChain = new AtomicReference<>();
        AtomicReference<String> seenAppKeyInChain = new AtomicReference<>();

        MockHttpServletRequest req = signedRequest(
                "GET", "/open/v1/ping", APP_KEY, SECONDARY_SECRET, nowSec(), "n-sec-1", new byte[0]
        );
        req.addHeader("X-Tenant-Id", "7777");
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(req, res, (request, response) -> {
            seenTenantInChain.set(TenantContextHolder.getTenantId());
            seenAppKeyInChain.set(OpenAppContextHolder.get().appKey());
        });

        assertThat(res.getStatus()).isEqualTo(HttpStatus.OK.value());
        assertThat(seenTenantInChain.get()).isEqualTo("88");
        assertThat(seenAppKeyInChain.get()).isEqualTo(APP_KEY);
        // finally 块恢复外层租户且清空 OpenAppContextHolder
        assertThat(TenantContextHolder.getTenantId()).isEqualTo("999");
        assertThat(OpenAppContextHolder.get()).isNull();

        // 超过单应用 rateLimitPerMinute=1 立即触发 429
        MockHttpServletRequest rateReq = signedRequest(
                "GET", "/open/v1/ping", APP_KEY, PRIMARY_SECRET, nowSec(), "n-sec-2", new byte[0]
        );
        assertReject(rateReq, HttpStatus.TOO_MANY_REQUESTS, ExtOpenPlatformResultCode.OPEN_RATE_LIMIT_EXCEEDED);
    }

    @Test
    @DisplayName("Scope 拦截器对未标注 @OpenPlatformScope 或权限不足的处理器严格 Fail-Closed 返回 403")
    void shouldEnforceFailClosedScopeCheckInInterceptor() throws Exception {
        ExtOpenApp app = validApp(55L, "[\"open:ping:read\"]");
        when(extOpenAppMapper.selectOne(any())).thenReturn(app);

        DummyController controller = new DummyController();
        HandlerMethod noScopeHandler = new HandlerMethod(controller, DummyController.class.getMethod("missingScope"));
        HandlerMethod insufficientAllHandler = new HandlerMethod(controller, DummyController.class.getMethod("needTwoAll"));
        HandlerMethod validAnyHandler = new HandlerMethod(controller, DummyController.class.getMethod("needAny"));

        MockHttpServletRequest req1 = signedRequest(
                "GET", "/open/v1/no-scope", APP_KEY, PRIMARY_SECRET, nowSec(), "n-sc-1", new byte[0]
        );
        MockHttpServletResponse res1 = new MockHttpServletResponse();
        filter.doFilter(req1, res1, (request, response) -> {
            try {
                boolean allowed = scopeInterceptor.preHandle(
                        (jakarta.servlet.http.HttpServletRequest) request,
                        (jakarta.servlet.http.HttpServletResponse) response,
                        noScopeHandler
                );
                assertThat(allowed).isFalse();
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        });
        assertThat(res1.getStatus()).isEqualTo(HttpStatus.FORBIDDEN.value());

        MockHttpServletRequest req2 = signedRequest(
                "GET", "/open/v1/all", APP_KEY, PRIMARY_SECRET, nowSec(), "n-sc-2", new byte[0]
        );
        MockHttpServletResponse res2 = new MockHttpServletResponse();
        filter.doFilter(req2, res2, (request, response) -> {
            try {
                boolean allowed = scopeInterceptor.preHandle(
                        (jakarta.servlet.http.HttpServletRequest) request,
                        (jakarta.servlet.http.HttpServletResponse) response,
                        insufficientAllHandler
                );
                assertThat(allowed).isFalse();
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        });
        assertThat(res2.getStatus()).isEqualTo(HttpStatus.FORBIDDEN.value());

        MockHttpServletRequest req3 = signedRequest(
                "GET", "/open/v1/any", APP_KEY, PRIMARY_SECRET, nowSec(), "n-sc-3", new byte[0]
        );
        MockHttpServletResponse res3 = new MockHttpServletResponse();
        filter.doFilter(req3, res3, (request, response) -> {
            try {
                TenantContextHolder.setTenantId(999L);
                boolean allowed = scopeInterceptor.preHandle(
                        (jakarta.servlet.http.HttpServletRequest) request,
                        (jakarta.servlet.http.HttpServletResponse) response,
                        validAnyHandler
                );
                assertThat(allowed).isTrue();
                assertThat(TenantContextHolder.getTenantId()).isEqualTo("55");
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        });
        assertThat(res3.getStatus()).isEqualTo(HttpStatus.OK.value());
    }

    @Test
    @DisplayName("动态修改应用限流配额或删除应用时重置粘性限流桶并使新限额立即生效")
    void shouldResetRateLimiterBucketWhenAppQuotaChangesOrDeleted() {
        ConcurrentHashMap<String, long[]> stickyBuckets = new ConcurrentHashMap<>();
        RateLimiterStore stickyStore = mock(RateLimiterStore.class);
        when(stickyStore.tryAcquire(anyString(), anyLong(), anyLong(), any(TimeUnit.class)))
                .thenAnswer(invocation -> {
                    String key = invocation.getArgument(0);
                    long requestedLimit = invocation.getArgument(1);
                    long[] bucket = stickyBuckets.computeIfAbsent(key, ignored -> new long[]{requestedLimit});
                    if (bucket[0] <= 0L) {
                        return false;
                    }
                    bucket[0] = bucket[0] - 1L;
                    return true;
                });
        doAnswer(invocation -> {
            String key = invocation.getArgument(0);
            stickyBuckets.remove(key);
            return null;
        }).when(stickyStore).reset(anyString());
        beanFactory.addBean("rateLimiterStore", stickyStore);

        // 1. 首次按默认配额（600）初始化粘性桶，模拟 Redisson trySetRate 仅首次写入限额
        assertThat(nonceRateLimitSupport.tryAcquireRateLimit(APP_KEY, null)).isTrue();
        assertThat(stickyBuckets).containsKey("open:rl:" + APP_KEY);

        ExtOpenApp storedApp = validApp(10L, "[\"open:ping:read\"]");
        storedApp.setRateLimitPerMinute(null);
        ExtOpenWebhookMapper webhookMapper = mock(ExtOpenWebhookMapper.class);
        OpenPlatformScopeRegistry scopeRegistry = mock(OpenPlatformScopeRegistry.class);
        when(scopeRegistry.validateScopes(any())).thenReturn(List.of("open:ping:read"));
        when(extOpenAppMapper.selectOne(any())).thenReturn(storedApp);
        when(extOpenAppMapper.updateById(any(ExtOpenApp.class))).thenReturn(1);
        when(extOpenAppMapper.deleteById(storedApp.getId())).thenReturn(1);

        OpenAppManageService manageService = new OpenAppManageService(
                extOpenAppMapper,
                webhookMapper,
                scopeRegistry,
                cacheService,
                properties,
                beanFactory.getBeanProvider(SolidTenantProperties.class),
                nonceRateLimitSupport
        );
        TenantContextHolder.setTenantId(10L);

        // 2. 下调配额至 3：应重置 open:rl:<appKey> 桶并立即按新配额限流
        OpenAppUpdateRequest shrinkReq = new OpenAppUpdateRequest();
        shrinkReq.setAppName("单测应用");
        shrinkReq.setScopes(List.of("open:ping:read"));
        shrinkReq.setRateLimitPerMinute(3);
        shrinkReq.setRemark("下调配额");
        manageService.updateApp(storedApp.getId(), shrinkReq);

        verify(stickyStore, times(1)).reset("open:rl:" + APP_KEY);
        assertThat(nonceRateLimitSupport.tryAcquireRateLimit(APP_KEY, 3)).isTrue();
        assertThat(nonceRateLimitSupport.tryAcquireRateLimit(APP_KEY, 3)).isTrue();
        assertThat(nonceRateLimitSupport.tryAcquireRateLimit(APP_KEY, 3)).isTrue();
        assertThat(nonceRateLimitSupport.tryAcquireRateLimit(APP_KEY, 3)).isFalse();

        // 3. 配额未变更时（仅改备注）不应多余重置限流桶
        OpenAppUpdateRequest unchangedReq = new OpenAppUpdateRequest();
        unchangedReq.setAppName("单测应用");
        unchangedReq.setScopes(List.of("open:ping:read"));
        unchangedReq.setRateLimitPerMinute(3);
        unchangedReq.setRemark("仅修改备注");
        manageService.updateApp(storedApp.getId(), unchangedReq);

        verify(stickyStore, times(1)).reset("open:rl:" + APP_KEY);

        // 4. 删除应用时应无条件重置关联限流桶
        manageService.deleteApp(storedApp.getId());
        verify(stickyStore, times(2)).reset("open:rl:" + APP_KEY);
    }

    private void assertReject(
            MockHttpServletRequest request,
            HttpStatus expectedStatus,
            ExtOpenPlatformResultCode expectedCode
    ) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        assertThat(response.getStatus()).isEqualTo(expectedStatus.value());
        assertThat(response.getContentAsString(StandardCharsets.UTF_8))
                .contains("\"code\":" + expectedCode.getCode());
    }

    private static ExtOpenApp validApp(Long tenantId, String scopesJson) {
        ExtOpenApp app = new ExtOpenApp();
        app.setId(1001L);
        app.setTenantId(tenantId);
        app.setAppName("单测应用");
        app.setAppKey(APP_KEY);
        app.setAppSecret(PRIMARY_SECRET);
        app.setSignAlgorithm("HMAC_SHA256");
        app.setScopesJson(scopesJson);
        app.setStatus(CommonStatusEnum.NORMAL.getCode());
        return app;
    }

    private static String nowSec() {
        return String.valueOf(Instant.now().getEpochSecond());
    }

    private static MockHttpServletRequest signedRequest(
            String method,
            String uri,
            String appKey,
            String secret,
            String timestamp,
            String nonce,
            byte[] body
    ) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        request.setContent(body);
        String bodyDigest = body.length == 0 ? DigestUtil.sha256Hex("") : DigestUtil.sha256Hex(body);
        String canonical = SignCanonicalUtil.buildRequestCanonicalString(
                method, uri, timestamp, nonce, Map.of(), bodyDigest
        );
        String signature = SIGNER.sign(canonical, secret);
        request.addHeader(OpenPlatformAuthFilter.HEADER_APP_KEY, appKey);
        request.addHeader(OpenPlatformAuthFilter.HEADER_TIMESTAMP, timestamp);
        request.addHeader(OpenPlatformAuthFilter.HEADER_NONCE, nonce);
        request.addHeader(OpenPlatformAuthFilter.HEADER_SIGNATURE, signature);
        return request;
    }

    static class DummyController {
        @Anonymous
        public String missingScope() {
            return "no-scope";
        }

        @Anonymous
        @OpenPlatformScope(value = {"open:ping:read", "open:user:read"}, mode = ScopeMatchMode.ALL)
        public String needTwoAll() {
            return "all";
        }

        @Anonymous
        @OpenPlatformScope(value = {"open:other:read", "open:ping:read"}, mode = ScopeMatchMode.ANY)
        public String needAny() {
            return "any";
        }
    }
}
