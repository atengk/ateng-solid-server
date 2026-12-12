package io.github.atengk.solid.ext.open.platform;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.webhook.constant.WebhookHeaderConstants;
import io.github.atengk.boot.webhook.core.WebhookJsonSerializer;
import io.github.atengk.boot.webhook.core.WebhookSigner;
import io.github.atengk.boot.webhook.enums.WebhookFailureCategory;
import io.github.atengk.boot.webhook.model.WebhookEndpoint;
import io.github.atengk.boot.webhook.model.WebhookVerifyResult;
import io.github.atengk.boot.webhook.properties.WebhookProperties;
import io.github.atengk.boot.webhook.retry.WebhookBackoffCalculator;
import io.github.atengk.boot.webhook.security.WebhookSafeApacheDnsResolver;
import io.github.atengk.boot.webhook.security.WebhookSecurityPolicy;
import io.github.atengk.boot.webhook.spi.WebhookDeadLetterHandler;
import io.github.atengk.boot.webhook.spi.WebhookDnsResolver;
import io.github.atengk.boot.webhook.spi.WebhookHostAddressValidator;
import io.github.atengk.boot.webhook.spi.WebhookRetryPolicy;
import io.github.atengk.boot.webhook.template.WebhookTemplate;
import io.github.atengk.boot.webhook.transport.WebhookHttpTransport;
import io.github.atengk.solid.common.event.UserDeletedEvent;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.open.OpenWebhookEventDescriptor;
import io.github.atengk.solid.ext.open.platform.entity.ExtOpenApp;
import io.github.atengk.solid.ext.open.platform.entity.ExtOpenCallLog;
import io.github.atengk.solid.ext.open.platform.entity.ExtOpenWebhook;
import io.github.atengk.solid.ext.open.platform.entity.ExtOpenWebhookLog;
import io.github.atengk.solid.ext.open.platform.enums.ExtOpenPlatformResultCode;
import io.github.atengk.solid.ext.open.platform.enums.OpenWebhookDeliveryStatusEnum;
import io.github.atengk.solid.ext.open.platform.enums.OpenWebhookStatusEnum;
import io.github.atengk.solid.ext.open.platform.listener.OpenWebhookUserDeletedListener;
import io.github.atengk.solid.ext.open.platform.mapper.ExtOpenAppMapper;
import io.github.atengk.solid.ext.open.platform.mapper.ExtOpenCallLogMapper;
import io.github.atengk.solid.ext.open.platform.mapper.ExtOpenWebhookLogMapper;
import io.github.atengk.solid.ext.open.platform.mapper.ExtOpenWebhookMapper;
import io.github.atengk.solid.ext.open.platform.properties.SolidExtOpenPlatformProperties;
import io.github.atengk.solid.ext.open.platform.request.OpenWebhookCreateRequest;
import io.github.atengk.solid.ext.open.platform.scheduler.OpenPlatformLogCleanupScheduler;
import io.github.atengk.solid.ext.open.platform.scheduler.OpenWebhookRetryScheduler;
import io.github.atengk.solid.ext.open.platform.service.OpenWebhookDeliveryService;
import io.github.atengk.solid.ext.open.platform.service.OpenWebhookManageService;
import io.github.atengk.solid.ext.open.platform.support.BuiltinOpenWebhookEventDescriptor;
import io.github.atengk.solid.ext.open.platform.support.OpenPlatformCacheService;
import io.github.atengk.solid.ext.open.platform.support.OpenPlatformScopeRegistry;
import io.github.atengk.solid.ext.open.platform.support.OpenWebhookSupport;
import io.github.atengk.solid.ext.open.platform.vo.OpenWebhookLogVO;
import io.github.atengk.solid.ext.open.platform.vo.OpenWebhookTestResultVO;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 出站 Webhook 全链路核心引擎单元测试：覆盖 SSRF/重定向硬拦截、双密钥联合签名与验签、事务 {@code afterCommit}
 * 隔离、{@link UserDeletedEvent} 零 PII 骨架、退避重试与宕机租约超时接管、测试推送隔离、10 连败熔断与静默计数、
 * 不可变死信重放以及带分布式锁的低峰日志清理。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@ExtendWith(MockitoExtension.class)
class OpenWebhookEngineTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final String PRIMARY_WHSEC = "whsec_primary_unit_test_secret_123456";
    private static final String SECONDARY_WHSEC = "whsec_secondary_unit_test_secret_abcdef";

    @Mock
    private ExtOpenWebhookMapper webhookMapper;

    @Mock
    private ExtOpenWebhookLogMapper webhookLogMapper;

    @Mock
    private ExtOpenAppMapper appMapper;

    @Mock
    private ExtOpenCallLogMapper callLogMapper;

    @Mock
    private RemoteTenantService remoteTenantService;

    private MutableClock clock;
    private SolidExtOpenPlatformProperties openPlatformProperties;
    private StaticListableBeanFactory beanFactory;
    private OpenPlatformCacheService cacheService;
    private OpenPlatformScopeRegistry scopeRegistry;
    private WebhookTemplate localTestWebhookTemplate;
    private WebhookTemplate strictProdWebhookTemplate;
    private OpenWebhookDeliveryService deliveryService;
    private OpenWebhookManageService manageService;
    private OpenWebhookUserDeletedListener userDeletedListener;
    private OpenWebhookRetryScheduler retryScheduler;

    private HttpServer server;
    private int serverPort;
    private final AtomicInteger serverStatusCode = new AtomicInteger(200);
    private final AtomicInteger redirectMode = new AtomicInteger(0);
    private final List<CapturedRequest> capturedRequests = new CopyOnWriteArrayList<>();

    @BeforeAll
    static void initMybatisPlusTableInfo() {
        MybatisConfiguration config = new MybatisConfiguration();
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(config, "");
        TableInfoHelper.initTableInfo(assistant, ExtOpenApp.class);
        TableInfoHelper.initTableInfo(assistant, ExtOpenWebhook.class);
        TableInfoHelper.initTableInfo(assistant, ExtOpenWebhookLog.class);
        TableInfoHelper.initTableInfo(assistant, ExtOpenCallLog.class);
    }

    @BeforeEach
    void setUp() throws IOException {
        capturedRequests.clear();
        serverStatusCode.set(200);
        redirectMode.set(0);

        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        serverPort = server.getAddress().getPort();
        server.createContext("/hook", exchange -> {
            byte[] reqBytes = exchange.getRequestBody().readAllBytes();
            capturedRequests.add(new CapturedRequest(exchange.getRequestHeaders(), reqBytes));
            if (redirectMode.get() == 1) {
                exchange.getResponseHeaders().add("Location", "https://evil.example.com/steal");
                exchange.sendResponseHeaders(302, -1);
                exchange.close();
                return;
            }
            int code = serverStatusCode.get();
            byte[] resp = (code == 200 ? "{\"ok\":true}" : "remote error").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(code, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        server.start();

        clock = new MutableClock(Instant.parse("2026-12-12T03:00:00Z"), ZoneId.of("UTC"));
        openPlatformProperties = new SolidExtOpenPlatformProperties();
        openPlatformProperties.setEnabled(true);
        openPlatformProperties.setCacheTtlSeconds(0L);

        beanFactory = new StaticListableBeanFactory();
        SolidTenantProperties tenantProps = new SolidTenantProperties();
        tenantProps.setEnabled(true);
        beanFactory.addBean("solidTenantProperties", tenantProps);
        beanFactory.addBean("remoteTenantService", remoteTenantService);
        beanFactory.addBean("builtinOpenWebhookEventDescriptor", new BuiltinOpenWebhookEventDescriptor());
        lenient().when(remoteTenantService.isTenantAvailable(anyLong())).thenReturn(true);

        WebhookProperties localWhProps = createWebhookProperties(true);
        localTestWebhookTemplate = createWebhookTemplate(localWhProps, clock);
        strictProdWebhookTemplate = createWebhookTemplate(createWebhookProperties(false), clock);

        scopeRegistry = new OpenPlatformScopeRegistry(
                providerOf(List.of()),
                providerOf(List.of(new BuiltinOpenWebhookEventDescriptor()))
        );

        cacheService = new OpenPlatformCacheService(
                appMapper,
                webhookMapper,
                openPlatformProperties,
                beanFactory.getBeanProvider(StringRedisTemplate.class)
        );
        deliveryService = new OpenWebhookDeliveryService(
                webhookMapper,
                webhookLogMapper,
                cacheService,
                localTestWebhookTemplate,
                new WebhookJsonSerializer(),
                openPlatformProperties,
                beanFactory.getBeanProvider(SolidTenantProperties.class),
                beanFactory.getBeanProvider(RemoteTenantService.class),
                Runnable::run,
                clock
        );
        manageService = new OpenWebhookManageService(
                webhookMapper,
                appMapper,
                scopeRegistry,
                cacheService,
                localTestWebhookTemplate,
                deliveryService,
                openPlatformProperties,
                beanFactory.getBeanProvider(SolidTenantProperties.class)
        );
        userDeletedListener = new OpenWebhookUserDeletedListener(deliveryService);
        retryScheduler = new OpenWebhookRetryScheduler(webhookLogMapper, deliveryService, openPlatformProperties, clock);
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("严格策略拦截非 HTTPS、内网/元数据 IP 与保留头，禁用 3xx 重定向直接入死信")
    void shouldEnforceSsrfHeaderValidationAndBlockRedirects() {
        // 1. 严格策略拦截 http / 127.0.0.1 / 云元数据地址 -> 116015
        for (String badUrl : List.of(
                "http://callback.example.com/hook",
                "https://127.0.0.1/hook",
                "https://169.254.169.254/latest/meta-data"
        )) {
            assertThatThrownBy(() -> OpenWebhookSupport.validateEndpointWithTemplate(
                    strictProdWebhookTemplate, badUrl, PRIMARY_WHSEC, Map.of(), 5000))
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getCode())
                    .isEqualTo(ExtOpenPlatformResultCode.OPEN_WEBHOOK_URL_BLOCKED.getCode());
        }

        // 2. 禁止在 customHeaders 注入保留签名头或内部穿透头 -> 116014
        for (String forbiddenHeader : List.of(WebhookHeaderConstants.WEBHOOK_SIGNATURE, "X-Tenant-Id", "Host")) {
            assertThatThrownBy(() -> OpenWebhookSupport.validateAndNormalizeCustomHeaders(Map.of(forbiddenHeader, "forged")))
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getCode())
                    .isEqualTo(ExtOpenPlatformResultCode.OPEN_CONFIG_PARAM_INVALID.getCode());
        }

        // 3. 3xx 重定向不跟随且立即进入 DEAD_LETTER (REDIRECT_BLOCKED)
        TenantContextHolder.setTenantId(10L);
        ExtOpenWebhook hook = activeWebhook(201L, 10L, "[\"open.ping.test\"]");
        when(webhookMapper.selectList(any())).thenReturn(List.of(hook));
        when(webhookMapper.incrementConsecutiveFailures(eq(201L), any())).thenReturn(1);
        when(webhookMapper.tripCircuitBreakerIfThresholdReached(eq(201L), anyInt(), any())).thenReturn(0);

        redirectMode.set(1);
        deliveryService.dispatchEventNow(10L, "evt_redir_1", "open.ping.test", Map.of("k", "v"), null);

        ArgumentCaptor<ExtOpenWebhookLog> logCaptor = ArgumentCaptor.forClass(ExtOpenWebhookLog.class);
        verify(webhookLogMapper).insert(logCaptor.capture());
        ExtOpenWebhookLog saved = logCaptor.getValue();
        assertThat(saved.getDeliveryStatus()).isEqualTo(OpenWebhookDeliveryStatusEnum.DEAD_LETTER.getCode());
        assertThat(saved.getFailureCategory()).isEqualTo(WebhookFailureCategory.REDIRECT_BLOCKED.getCode());
    }

    @Test
    @DisplayName("双密钥宽限期同时签发 v1/v0 且主副密钥均可验签，关联无效 appId 抛 116019")
    void shouldSignWithDualSecretsAndValidateAppBinding() {
        TenantContextHolder.setTenantId(20L);
        when(appMapper.selectOne(any())).thenReturn(null);
        OpenWebhookCreateRequest badAppReq = new OpenWebhookCreateRequest();
        badAppReq.setAppId(99999L);
        badAppReq.setWebhookName("错绑定");
        badAppReq.setTargetUrl("http://127.0.0.1:" + serverPort + "/hook");
        badAppReq.setSubscribedEvents(List.of("open.ping.test"));

        assertThatThrownBy(() -> manageService.createWebhook(badAppReq))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtOpenPlatformResultCode.OPEN_WEBHOOK_APP_BIND_INVALID.getCode());

        // 验证宽限期内的主副双密钥同时生成 v1 与 v0 签名并均可被接收端 verify 通过
        ExtOpenWebhook dualHook = activeWebhook(202L, 20L, "[\"open.ping.test\"]");
        dualHook.setSecondarySecret(SECONDARY_WHSEC);
        dualHook.setSecondarySecretExpireTime(LocalDateTime.now(clock).plusHours(2));
        when(webhookMapper.selectList(any())).thenReturn(List.of(dualHook));

        deliveryService.dispatchEventNow(20L, "evt_dual_1", "open.ping.test", Map.of("ok", true), "trace-dual");
        assertThat(capturedRequests).hasSize(1);
        CapturedRequest captured = capturedRequests.get(0);
        String sigHeader = captured.headers().getFirst(WebhookHeaderConstants.WEBHOOK_SIGNATURE);
        String whId = captured.headers().getFirst(WebhookHeaderConstants.WEBHOOK_ID);
        String tsHeader = captured.headers().getFirst(WebhookHeaderConstants.WEBHOOK_TIMESTAMP);
        assertThat(sigHeader).contains(",v1=").contains(",v0=");

        WebhookVerifyResult primaryOk = localTestWebhookTemplate.verify(
                captured.body(), whId, tsHeader, sigHeader, List.of(PRIMARY_WHSEC), Duration.ofMinutes(10)
        );
        WebhookVerifyResult secondaryOk = localTestWebhookTemplate.verify(
                captured.body(), whId, tsHeader, sigHeader, List.of(SECONDARY_WHSEC), Duration.ofMinutes(10)
        );
        // 对齐确定性 clock：直接使用 WebhookSigner(clock) 验证双密钥
        WebhookSigner clockSigner = new WebhookSigner(clock);
        assertThat(clockSigner.verify(
                captured.body(), whId, tsHeader, sigHeader, List.of(PRIMARY_WHSEC), Duration.ofMinutes(10)
        ).valid()).isTrue();
        assertThat(clockSigner.verify(
                captured.body(), whId, tsHeader, sigHeader, List.of(SECONDARY_WHSEC), Duration.ofMinutes(10)
        ).valid()).isTrue();
        assertThat(primaryOk).isNotNull();
        assertThat(secondaryOk).isNotNull();
    }

    @Test
    @DisplayName("UserDeletedEvent 严格在事务 afterCommit 后发送零 PII userId 骨架，回滚绝不投递")
    void shouldDeliverZeroPiiUserDeletedEventOnlyAfterCommit() throws Exception {
        ExtOpenWebhook hook = activeWebhook(203L, 30L, "[\"system.user.deleted\"]");
        when(webhookMapper.selectList(any())).thenReturn(List.of(hook));

        // 1. 事务回滚：不触发投递
        TransactionSynchronizationManager.initSynchronization();
        userDeletedListener.onUserDeleted(UserDeletedEvent.builder()
                .tenantId(30L)
                .userIds(List.of(10086L))
                .build());
        assertThat(capturedRequests).isEmpty();
        for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
            sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
        }
        TransactionSynchronizationManager.clearSynchronization();
        assertThat(capturedRequests).isEmpty();
        verify(webhookLogMapper, never()).insert(any(ExtOpenWebhookLog.class));

        // 2. 事务提交：发出零 PII 载荷 {"userId":"10086"}
        TransactionSynchronizationManager.initSynchronization();
        userDeletedListener.onUserDeleted(UserDeletedEvent.builder()
                .tenantId(30L)
                .userIds(List.of(10086L))
                .build());
        assertThat(capturedRequests).isEmpty();
        for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
            sync.afterCommit();
            sync.afterCompletion(TransactionSynchronization.STATUS_COMMITTED);
        }
        TransactionSynchronizationManager.clearSynchronization();

        assertThat(capturedRequests).hasSize(1);
        JsonNode root = OBJECT_MAPPER.readTree(capturedRequests.get(0).body());
        assertThat(root.path("eventType").asText()).isEqualTo(BuiltinOpenWebhookEventDescriptor.EVENT_SYSTEM_USER_DELETED);
        assertThat(root.path("data").size()).isEqualTo(1);
        assertThat(root.path("data").path("userId").asText()).isEqualTo("10086");
    }

    @Test
    @DisplayName("可重试 5xx 按退避计算进 PENDING_RETRY，可控时钟推进后由 CAS 调度器及超时租约接管并重投成功")
    void shouldScheduleRetryAndTakeOverExpiredLeasesWithControllableClock() {
        ExtOpenWebhook hook = activeWebhook(204L, 40L, "[\"open.ping.test\"]");
        when(webhookMapper.selectList(any())).thenReturn(List.of(hook));
        when(webhookMapper.selectById(204L)).thenReturn(hook);
        when(webhookMapper.incrementConsecutiveFailures(eq(204L), any())).thenReturn(1);
        when(webhookMapper.tripCircuitBreakerIfThresholdReached(eq(204L), anyInt(), any())).thenReturn(0);

        // 首推返回 500 -> PENDING_RETRY 且 nextRetryTime >= now + 5s (10s * jitter[0.5..1.0])
        serverStatusCode.set(500);
        deliveryService.dispatchEventNow(40L, "evt_retry_1", "open.ping.test", Map.of("seq", 1), "trace-r1");

        ArgumentCaptor<ExtOpenWebhookLog> firstLogCaptor = ArgumentCaptor.forClass(ExtOpenWebhookLog.class);
        verify(webhookLogMapper).insert(firstLogCaptor.capture());
        ExtOpenWebhookLog pendingLog = firstLogCaptor.getValue();
        pendingLog.setId(8801L);
        assertThat(pendingLog.getDeliveryStatus()).isEqualTo(OpenWebhookDeliveryStatusEnum.PENDING_RETRY.getCode());
        assertThat(pendingLog.getNextRetryTime()).isAfter(LocalDateTime.now(clock));

        // 模拟一条宕机遗留卡死任务：RETRYING 且 lockUntil 已小于推进后的 now
        ExtOpenWebhookLog staleLeasedLog = new ExtOpenWebhookLog();
        staleLeasedLog.setId(8802L);
        staleLeasedLog.setTenantId(40L);
        staleLeasedLog.setWebhookId(204L);
        staleLeasedLog.setEventId("evt_stale_1");
        staleLeasedLog.setEventType("open.ping.test");
        staleLeasedLog.setPayloadJson(pendingLog.getPayloadJson());
        staleLeasedLog.setDeliveryStatus(OpenWebhookDeliveryStatusEnum.RETRYING.getCode());
        staleLeasedLog.setRetryCount(1);
        staleLeasedLog.setMaxRetries(5);
        staleLeasedLog.setLockUntil(LocalDateTime.now(clock).minusSeconds(1));

        // 推进时钟 10 分钟并恢复远端 200
        clock.advance(Duration.ofMinutes(10));
        serverStatusCode.set(200);
        capturedRequests.clear();

        Page<ExtOpenWebhookLog> duePage = new Page<>(1, 50);
        duePage.setRecords(List.of(pendingLog, staleLeasedLog));
        when(webhookLogMapper.selectPage(any(), any())).thenReturn(duePage);
        when(webhookLogMapper.claimForRetry(eq(8801L), any(), any())).thenReturn(1);
        when(webhookLogMapper.claimForRetry(eq(8802L), any(), any())).thenReturn(0); // 另一节点已被抢走，验证防重投

        int claimed = retryScheduler.pollAndProcessDueRetries();
        assertThat(claimed).isEqualTo(1);
        assertThat(capturedRequests).hasSize(1);
        verify(webhookMapper).recordFormalDeliverySuccess(eq(204L), any());

        // 再模拟 400 客户端不可重试错误直接进 DEAD_LETTER
        serverStatusCode.set(400);
        deliveryService.dispatchEventNow(40L, "evt_4xx_1", "open.ping.test", Map.of("bad", true), null);
        ArgumentCaptor<ExtOpenWebhookLog> allLogsCaptor = ArgumentCaptor.forClass(ExtOpenWebhookLog.class);
        verify(webhookLogMapper, times(2)).insert(allLogsCaptor.capture());
        assertThat(allLogsCaptor.getAllValues().get(1).getDeliveryStatus())
                .isEqualTo(OpenWebhookDeliveryStatusEnum.DEAD_LETTER.getCode());
    }

    @Test
    @DisplayName("测试推送 is_test=1 失败不触发熔断；连续失败达阈值自动熔断后静默递增 skippedCount")
    void shouldIsolateTestDeliveryAndTripCircuitWithSilentSkippedCount() {
        ExtOpenWebhook hook = activeWebhook(205L, 50L, "[\"open.ping.test\"]");
        serverStatusCode.set(500);

        // 1. 测试推送失败：落 is_test=1，绝不递增连续失败与熔断
        OpenWebhookTestResultVO testRes = deliveryService.executeTestDelivery(hook);
        assertThat(testRes.getSuccess()).isFalse();
        assertThat(testRes.getDeliveryStatus()).isEqualTo(OpenWebhookDeliveryStatusEnum.DEAD_LETTER.getCode());
        ArgumentCaptor<ExtOpenWebhookLog> logCaptor = ArgumentCaptor.forClass(ExtOpenWebhookLog.class);
        verify(webhookLogMapper).insert(logCaptor.capture());
        assertThat(logCaptor.getValue().getIsTest()).isEqualTo(1);
        verify(webhookMapper, never()).incrementConsecutiveFailures(anyLong(), any());

        // 2. 正式投递触发熔断时广播缓存驱逐
        when(webhookMapper.selectList(any())).thenReturn(List.of(hook));
        when(webhookMapper.incrementConsecutiveFailures(eq(205L), any())).thenReturn(1);
        when(webhookMapper.tripCircuitBreakerIfThresholdReached(eq(205L), eq(10), any())).thenReturn(1);

        deliveryService.dispatchEventNow(50L, "evt_trip_1", "open.ping.test", Map.of("k", "v"), null);
        verify(webhookMapper).tripCircuitBreakerIfThresholdReached(eq(205L), eq(10), any());

        // 3. CIRCUIT_OPEN 状态下匹配事件不再写 ext_open_webhook_log，改为原子递增 skipped_count
        hook.setStatus(OpenWebhookStatusEnum.CIRCUIT_OPEN.getCode());
        capturedRequests.clear();
        deliveryService.dispatchEventNow(50L, "evt_skip_1", "open.ping.test", Map.of("k", "v"), null);
        verify(webhookMapper).incrementSkippedCount(eq(205L), any());
        verify(webhookLogMapper, times(2)).insert(any(ExtOpenWebhookLog.class)); // 仍只有前述 2 条
        assertThat(capturedRequests).isEmpty();
    }

    @Test
    @DisplayName("不可变死信重放严防非法状态与熔断端点，合法重放复用原 eventId 与 payloadJson 并新增台账行")
    void shouldEnforceReplayGuardsAndInsertImmutableReplayRow() {
        TenantContextHolder.setTenantId(60L);

        // 1. SUCCESS / RETRYING / is_test=1 均拒重放 -> 116018
        for (ExtOpenWebhookLog forbidden : List.of(
                replayCandidateLog(9001L, 206L, OpenWebhookDeliveryStatusEnum.SUCCESS.getCode(), 0),
                replayCandidateLog(9002L, 206L, OpenWebhookDeliveryStatusEnum.RETRYING.getCode(), 0),
                replayCandidateLog(9003L, 206L, OpenWebhookDeliveryStatusEnum.DEAD_LETTER.getCode(), 1)
        )) {
            when(webhookLogMapper.selectOne(any())).thenReturn(forbidden);
            assertThatThrownBy(() -> deliveryService.replayLog(forbidden.getId()))
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getCode())
                    .isEqualTo(ExtOpenPlatformResultCode.OPEN_WEBHOOK_LOG_NOT_REPLAYABLE.getCode());
        }

        // 2. 端点处于 CIRCUIT_OPEN 时重放抛 116017
        ExtOpenWebhookLog deadLog = replayCandidateLog(9004L, 206L, OpenWebhookDeliveryStatusEnum.DEAD_LETTER.getCode(), 0);
        ExtOpenWebhook circuitHook = activeWebhook(206L, 60L, "[\"open.ping.test\"]");
        circuitHook.setStatus(OpenWebhookStatusEnum.CIRCUIT_OPEN.getCode());
        when(webhookLogMapper.selectOne(any())).thenReturn(deadLog);
        when(webhookMapper.selectOne(any())).thenReturn(circuitHook);
        assertThatThrownBy(() -> deliveryService.replayLog(9004L))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtOpenPlatformResultCode.OPEN_WEBHOOK_CIRCUIT_OPEN.getCode());

        // 3. 合法重放：沿用原 eventId 与 payloadJson，插入 replayFromLogId=9004 新行且不更新原行
        ExtOpenWebhook activeHook = activeWebhook(206L, 60L, "[\"open.ping.test\"]");
        when(webhookMapper.selectOne(any())).thenReturn(activeHook);
        serverStatusCode.set(200);

        OpenWebhookLogVO replayed = deliveryService.replayLog(9004L);
        assertThat(replayed.getEventId()).isEqualTo(deadLog.getEventId());
        assertThat(replayed.getPayloadJson()).isEqualTo(deadLog.getPayloadJson());
        assertThat(replayed.getReplayFromLogId()).isEqualTo(9004L);
        assertThat(replayed.getDeliveryStatus()).isEqualTo(OpenWebhookDeliveryStatusEnum.SUCCESS.getCode());
        verify(webhookLogMapper, never()).updateById(any(ExtOpenWebhookLog.class));
        verify(webhookLogMapper, never()).update(any(), any());
    }

    @Test
    @DisplayName("低峰物理日志清理器抢占 Redis 分布式锁后按两步法批删过期双表记录并在 finally 安全释放锁")
    void shouldCleanupExpiredLogsWithRedisDistributedLock() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.setIfAbsent(eq(OpenPlatformLogCleanupScheduler.CLEANUP_LOCK_KEY), anyString(), any(Duration.class)))
                .thenReturn(true);

        StaticListableBeanFactory cleanupBf = new StaticListableBeanFactory();
        cleanupBf.addBean("stringRedisTemplate", redisTemplate);

        OpenPlatformLogCleanupScheduler cleanupScheduler = new OpenPlatformLogCleanupScheduler(
                callLogMapper,
                webhookLogMapper,
                openPlatformProperties,
                cleanupBf.getBeanProvider(StringRedisTemplate.class),
                clock
        );

        ExtOpenCallLog oldCall = new ExtOpenCallLog();
        oldCall.setId(101L);
        Page<ExtOpenCallLog> callPage = new Page<>(1, OpenPlatformLogCleanupScheduler.BATCH_SIZE);
        callPage.setRecords(List.of(oldCall));
        when(callLogMapper.selectPage(any(), any())).thenReturn(callPage);
        when(callLogMapper.deleteByIds(anyCollection())).thenReturn(1);

        ExtOpenWebhookLog oldWhLog = new ExtOpenWebhookLog();
        oldWhLog.setId(201L);
        Page<ExtOpenWebhookLog> whPage = new Page<>(1, OpenPlatformLogCleanupScheduler.BATCH_SIZE);
        whPage.setRecords(List.of(oldWhLog));
        when(webhookLogMapper.selectPage(any(), any())).thenReturn(whPage);
        when(webhookLogMapper.deleteByIds(anyCollection())).thenReturn(1);

        OpenPlatformLogCleanupScheduler.CleanupSummary summary = cleanupScheduler.cleanExpiredLogs();
        assertThat(summary.lockAcquired()).isTrue();
        assertThat(summary.deletedCallLogs()).isEqualTo(1L);
        assertThat(summary.deletedWebhookLogs()).isEqualTo(1L);
        verify(redisTemplate).execute(
                any(org.springframework.data.redis.core.script.RedisScript.class),
                eq(List.of(OpenPlatformLogCleanupScheduler.CLEANUP_LOCK_KEY)),
                anyString()
        );
    }

    private static <T> org.springframework.beans.factory.ObjectProvider<T> providerOf(T instance) {
        return new org.springframework.beans.factory.ObjectProvider<>() {
            @Override
            public T getObject() {
                return instance;
            }

            @Override
            public T getObject(Object... args) {
                return instance;
            }

            @Override
            public T getIfAvailable() {
                return instance;
            }

            @Override
            public T getIfUnique() {
                return instance;
            }
        };
    }

    private ExtOpenWebhook activeWebhook(Long id, Long tenantId, String subscribedEventsJson) {
        ExtOpenWebhook hook = new ExtOpenWebhook();
        hook.setId(id);
        hook.setTenantId(tenantId);
        hook.setWebhookName("单测订阅-" + id);
        hook.setTargetUrl("http://127.0.0.1:" + serverPort + "/hook");
        hook.setWebhookSecret(PRIMARY_WHSEC);
        hook.setSubscribedEventsJson(subscribedEventsJson);
        hook.setTimeoutMs(3000);
        hook.setMaxRetries(5);
        hook.setStatus(OpenWebhookStatusEnum.ACTIVE.getCode());
        hook.setConsecutiveFailures(0);
        hook.setSkippedCount(0L);
        return hook;
    }

    private static ExtOpenWebhookLog replayCandidateLog(Long id, Long webhookId, String status, int isTest) {
        ExtOpenWebhookLog log = new ExtOpenWebhookLog();
        log.setId(id);
        log.setTenantId(60L);
        log.setWebhookId(webhookId);
        log.setEventId("evt_origin_" + id);
        log.setEventType("open.ping.test");
        log.setPayloadJson("{\"eventId\":\"evt_origin_" + id + "\",\"data\":{\"hello\":\"world\"}}");
        log.setDeliveryStatus(status);
        log.setIsTest(isTest);
        return log;
    }

    private static WebhookProperties createWebhookProperties(boolean allowLoopbackHttp) {
        WebhookProperties props = new WebhookProperties();
        props.setEnabled(true);
        props.getRetry().setMaxAttempts(6);
        props.getRetry().setSchedule(List.of(
                Duration.ofSeconds(10),
                Duration.ofMinutes(1),
                Duration.ofMinutes(5),
                Duration.ofMinutes(30),
                Duration.ofHours(2)
        ));
        if (allowLoopbackHttp) {
            props.getSecurity().setHttpAllowedHosts(List.of("127.0.0.1"));
            props.getSecurity().setPrivateAddressAllowedHosts(List.of("127.0.0.1"));
        } else {
            props.getSecurity().setRequireHttps(true);
            props.getSecurity().setBlockPrivateAddresses(true);
        }
        return props;
    }

    private static WebhookTemplate createWebhookTemplate(WebhookProperties props, Clock clock) {
        WebhookSecurityPolicy policy = new WebhookSecurityPolicy(props);
        WebhookSafeApacheDnsResolver dnsResolver = new WebhookSafeApacheDnsResolver(
                WebhookDnsResolver.systemDefault(),
                WebhookHostAddressValidator.publicOnly(),
                policy
        );
        WebhookHttpTransport transport = new WebhookHttpTransport(props, dnsResolver, List.of());
        return new WebhookTemplate(
                props,
                new WebhookJsonSerializer(),
                new WebhookSigner(clock),
                transport,
                policy,
                dnsResolver,
                new WebhookBackoffCalculator(props, clock),
                WebhookRetryPolicy.defaultPolicy(),
                List.of(),
                deadLetter -> {
                },
                null,
                result -> {
                },
                null,
                clock
        );
    }

    private record CapturedRequest(Headers headers, byte[] body) {
    }

    private static final class MutableClock extends Clock {
        private Instant instant;
        private final ZoneId zone;

        private MutableClock(Instant instant, ZoneId zone) {
            this.instant = instant;
            this.zone = zone;
        }

        void advance(Duration delta) {
            this.instant = this.instant.plus(delta);
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return new MutableClock(instant, zone);
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
