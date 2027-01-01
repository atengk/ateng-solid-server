package io.github.atengk.solid.ext.job.autoconfigure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import io.github.atengk.job.core.handler.JobContext;
import io.github.atengk.job.core.handler.ShardReduceContext;
import io.github.atengk.job.core.handler.ShardTaskContext;
import io.github.atengk.job.core.model.JobResult;
import io.github.atengk.job.core.model.ShardResultItem;
import io.github.atengk.job.core.model.ShardResultPage;
import io.github.atengk.job.core.model.ShardSummaryStats;
import io.github.atengk.job.core.spi.JobJsonCodec;
import io.github.atengk.job.worker.spring.autoconfigure.AtengJobWorkerAutoConfiguration;
import io.github.atengk.solid.ext.job.handler.SolidJobDemoEchoHandler;
import io.github.atengk.solid.ext.job.handler.SolidJobDemoShardingHandler;
import io.github.atengk.solid.ext.job.handler.SolidJobDemoShowcaseHandlers;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ExtJobAutoConfiguration} 条件装配、宿主全局 {@code Long -> String} 序列化隔离（#165 验证）
 * 与内置零副作用示范处理器单元测试。
 *
 * @author Ateng
 * @since 2027-01-01
 */
class ExtJobAutoConfigurationAndDemoTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    AtengJobWorkerAutoConfiguration.class,
                    ExtJobAutoConfiguration.class
            ));

    @Test
    @DisplayName("默认关闭态应当零装配 ext-job 扩展与远程 Worker Bean")
    void shouldBackOffCompletelyWhenDisabled() {
        contextRunner
                .withPropertyValues("ateng.job.enabled=false")
                .run(context -> {
                    assertThat(context).doesNotHaveBean("extJobDescriptor");
                    assertThat(context).doesNotHaveBean("extJobFlywayRegistration");
                    assertThat(context).doesNotHaveBean(SolidJobDemoEchoHandler.class);
                    assertThat(context).doesNotHaveBean(SolidJobDemoShardingHandler.class);
                    assertThat(context).doesNotHaveBean(SolidJobDemoShowcaseHandlers.class);
                    assertThat(context).doesNotHaveBean(JobJsonCodec.class);
                });
    }

    @Test
    @DisplayName("宿主启用全局 Long->String ObjectMapper 时，ateng-job Worker JobJsonCodec 必须完全隔离保持数字序列化（#165）")
    void shouldIsolateWorkerJsonCodecFromHostLongToStringObjectMapper() {
        contextRunner
                .withUserConfiguration(HostLongToStringJacksonConfig.class)
                .withPropertyValues(
                        "ateng.solid.ext.job.enabled=true",
                        "ateng.solid.ext.job.mode=remote",
                        "ateng.solid.ext.job.worker-enabled=false",
                        "ateng.solid.ext.job.server-urls=http://127.0.0.1:28999",
                        "ateng.solid.ext.job.worker-auth-mode=NONE",
                        "ateng.solid.ext.job.demo-handlers-enabled=true",
                        "ateng.job.enabled=true",
                        "ateng.job.mode=remote",
                        "ateng.job.worker.enabled=false",
                        "ateng.job.remote.server-urls=http://127.0.0.1:28999",
                        "ateng.job.remote.auth.mode=NONE"
                )
                .run(context -> {
                    assertThat(context).hasBean("extJobDescriptor");
                    assertThat(context).hasBean("extJobFlywayRegistration");
                    assertThat(context).hasSingleBean(SolidJobDemoEchoHandler.class);
                    assertThat(context).hasSingleBean(SolidJobDemoShardingHandler.class);
                    assertThat(context).hasSingleBean(SolidJobDemoShowcaseHandlers.class);

                    ObjectMapper hostMapper = context.getBean(ObjectMapper.class);
                    JobJsonCodec workerCodec = context.getBean(JobJsonCodec.class);

                    NumericPayload sample = new NumericPayload(1234567890123456789L, 42);
                    // 宿主 ObjectMapper 会将 Long 写成字符串
                    assertThat(hostMapper.writeValueAsString(sample)).contains("\"id\":\"1234567890123456789\"");
                    // 上游 #165 修复后的 Worker JobJsonCodec 必须保持纯 JSON 数字，不受宿主全局配置污染
                    assertThat(workerCodec.toJson(sample)).contains("\"id\":1234567890123456789");
                });
    }

    @Test
    @DisplayName("内置零副作用回显与动态切片演示处理器应当正确执行并输出结构化日志与汇总结果")
    void shouldExecuteDemoEchoAndShardingHandlersCleanly() throws Exception {
        List<String> logs = new ArrayList<>();
        JobContext ctx = new JobContext(
                "exec-demo-1", "0", "solid.demo.echo", "solid-server", 1,
                System.currentTimeMillis(), null, new AtomicBoolean(false),
                (level, msg) -> logs.add(level + ":" + msg)
        );

        SolidJobDemoEchoHandler echoHandler = new SolidJobDemoEchoHandler();
        JobResult echoResult = echoHandler.execute(ctx, new SolidJobDemoEchoHandler.EchoParams("solid-ok", 2));
        assertThat(echoResult.success()).isTrue();
        assertThat(echoResult.output()).contains("\"echo\":\"solid-ok\"").contains("\"repeat\":2");
        assertThat(logs).anyMatch(line -> line.contains("echo: solid-ok"));

        SolidJobDemoShardingHandler shardingHandler = new SolidJobDemoShardingHandler();
        List<SolidJobDemoShardingHandler.DemoShardPayload> shards = shardingHandler.map(ctx, null);
        assertThat(shards).hasSize(3);

        List<ShardResultItem> shardItems = new ArrayList<>();
        for (int i = 0; i < shards.size(); i++) {
            ShardTaskContext<SolidJobDemoShardingHandler.DemoShardPayload> shardCtx = new ShardTaskContext<>(
                    ctx, "parent-1", "parent-1", i, shards.size(), shards.get(i), null
            );
            JobResult res = shardingHandler.process(shardCtx);
            assertThat(res.success()).isTrue();
            shardItems.add(new ShardResultItem(
                    "child-" + i, i, io.github.atengk.job.core.model.JobExecutionStatus.SUCCEEDED,
                    res.summary(), res.output(), null, null
            ));
        }

        JobJsonCodec cleanCodec = new io.github.atengk.job.worker.spring.json.WorkerJacksonJobJsonCodec(
                io.github.atengk.job.worker.spring.json.WorkerJacksonJobJsonCodec.createCleanObjectMapper()
        );
        ShardReduceContext reduceCtx = new ShardReduceContext(
                ctx, "parent-1", "parent-1",
                new ShardSummaryStats(3, 0, 0, 3, 0, 0, 0),
                200,
                cleanCodec,
                (cursor, limit) -> cursor < 0 ? new ShardResultPage(shardItems, 2, false) : ShardResultPage.empty(cursor)
        );
        JobResult reduced = shardingHandler.reduce(reduceCtx);
        assertThat(reduced.success()).isTrue();
        assertThat(reduced.output()).contains("\"shards\":3").contains("\"totalProcessed\":60");

        SolidJobDemoShowcaseHandlers showcase = new SolidJobDemoShowcaseHandlers();
        JobResult healthResult = showcase.checkNodeHealth(
                ctx, new SolidJobDemoShowcaseHandlers.HealthCheckParams("solid-demo-node", true)
        );
        assertThat(healthResult.success()).isTrue();
        assertThat(healthResult.output()).contains("\"status\":\"UP\"").contains("\"service\":\"solid-demo-node\"");

        JobResult progressResult = showcase.runStreamProgress(
                ctx, new SolidJobDemoShowcaseHandlers.StreamProgressParams("batch-01", 3, 0)
        );
        assertThat(progressResult.success()).isTrue();
        assertThat(progressResult.output()).contains("\"completedSteps\":3").contains("\"totalSteps\":3");

        JobResult failedFirstAttempt = showcase.runRetryReconcile(
                ctx, new SolidJobDemoShowcaseHandlers.ReconcileParams("2027-01-01", true, 88)
        );
        assertThat(failedFirstAttempt.success()).isFalse();
        assertThat(failedFirstAttempt.errorCode()).isEqualTo("SIMULATED_TRANSIENT_ERROR");

        JobContext secondAttemptCtx = new JobContext(
                "exec-demo-2", "0", SolidJobDemoShowcaseHandlers.RETRY_RECONCILE_HANDLER, "solid-server", 2,
                System.currentTimeMillis(), null, new AtomicBoolean(false),
                (level, msg) -> logs.add(level + ":" + msg)
        );
        JobResult recoveredSecondAttempt = showcase.runRetryReconcile(
                secondAttemptCtx, new SolidJobDemoShowcaseHandlers.ReconcileParams("2027-01-01", true, 88)
        );
        assertThat(recoveredSecondAttempt.success()).isTrue();
        assertThat(recoveredSecondAttempt.output()).contains("\"matchedCount\":88").contains("\"attempt\":2");
    }

    @Test
    @DisplayName("完整装配远程 Worker（含 @AtengJob 与 DynamicSharding 扫描及 Schema 推导）应当与 Spring Boot 3.3.13 完全兼容")
    void shouldBootFullWorkerAutoConfigurationOnSpringBoot33() throws Exception {
        com.sun.net.httpserver.HttpServer mockHub = com.sun.net.httpserver.HttpServer.create(
                new java.net.InetSocketAddress("127.0.0.1", 0), 0
        );
        java.util.concurrent.atomic.AtomicReference<String> registeredBody = new java.util.concurrent.atomic.AtomicReference<>();
        mockHub.createContext("/internal/worker/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String body = new String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            if (path.endsWith("/handlers/register")) {
                registeredBody.set(body);
                byte[] resp = "{\"registeredCount\":2,\"skippedCount\":0}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, resp.length);
                try (java.io.OutputStream out = exchange.getResponseBody()) {
                    out.write(resp);
                }
                return;
            }
            if (path.endsWith("/node/heartbeat") || path.endsWith("/node/deregister")) {
                exchange.sendResponseHeaders(204, -1);
                exchange.close();
                return;
            }
            byte[] resp = ("{\"executions\":[],\"serverNowMs\":" + System.currentTimeMillis() + "}")
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (java.io.OutputStream out = exchange.getResponseBody()) {
                out.write(resp);
            }
        });
        mockHub.start();
        String hubUrl = "http://127.0.0.1:" + mockHub.getAddress().getPort();
        try {
            contextRunner
                    .withUserConfiguration(HostLongToStringJacksonConfig.class)
                    .withPropertyValues(
                            "ateng.solid.ext.job.enabled=true",
                            "ateng.solid.ext.job.mode=remote",
                            "ateng.solid.ext.job.worker-enabled=true",
                            "ateng.solid.ext.job.worker-group=solid-server",
                            "ateng.solid.ext.job.server-urls=" + hubUrl,
                            "ateng.solid.ext.job.worker-auth-mode=HMAC_SHA256",
                            "ateng.solid.ext.job.worker-hmac-secret=test-hmac-secret-1234567890",
                            "ateng.solid.ext.job.demo-handlers-enabled=true",
                            "ateng.job.enabled=true",
                            "ateng.job.mode=remote",
                            "ateng.job.worker.enabled=true",
                            "ateng.job.worker-group=solid-server",
                            "ateng.job.http-job.enabled=false",
                            "ateng.job.remote.long-poll-wait=0s",
                            "ateng.job.remote.server-urls=" + hubUrl,
                            "ateng.job.remote.auth.mode=HMAC_SHA256",
                            "ateng.job.remote.auth.hmac.secret=test-hmac-secret-1234567890"
                    )
                    .run(context -> {
                        assertThat(context).hasNotFailed();
                        assertThat(context).hasSingleBean(io.github.atengk.job.core.client.JobClient.class);
                        assertThat(context).hasSingleBean(io.github.atengk.job.core.client.WorkflowClient.class);
                        assertThat(context).hasSingleBean(io.github.atengk.job.engine.JobEngine.class);
                        assertThat(context).hasSingleBean(io.github.atengk.job.worker.spring.autoconfigure.AtengJobWorkerLifecycle.class);
                        assertThat(registeredBody.get())
                                .contains(SolidJobDemoEchoHandler.HANDLER_NAME)
                                .contains(SolidJobDemoShardingHandler.HANDLER_NAME)
                                .contains(SolidJobDemoShowcaseHandlers.HEALTH_CHECK_HANDLER)
                                .contains(SolidJobDemoShowcaseHandlers.STREAM_PROGRESS_HANDLER)
                                .contains(SolidJobDemoShowcaseHandlers.RETRY_RECONCILE_HANDLER);
                        // 校验上游 #170：http-job.enabled=false 时绝不允许静默装配 HttpJobHandler
                        assertThat(context).doesNotHaveBean(io.github.atengk.job.core.http.HttpJobHandler.class);
                    });
        } finally {
            mockHub.stop(0);
        }
    }

    @Test
    @DisplayName("外置调度中心冷启动暂不可达时，远程 Worker 必须容错降级启动并在后台重试补报（#171）")
    void shouldStartGracefullyWhenExternalServerUnreachableOnBoot() throws Exception {
        // 申请并立刻释放一个本机临时端口，构造确定不可达的回环地址
        int unreachablePort;
        try (java.net.ServerSocket probe = new java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())) {
            unreachablePort = probe.getLocalPort();
        }
        String unreachableUrl = "http://127.0.0.1:" + unreachablePort;

        contextRunner
                .withUserConfiguration(HostLongToStringJacksonConfig.class)
                .withPropertyValues(
                        "ateng.solid.ext.job.enabled=true",
                        "ateng.solid.ext.job.mode=remote",
                        "ateng.solid.ext.job.worker-enabled=true",
                        "ateng.solid.ext.job.worker-group=solid-server",
                        "ateng.solid.ext.job.server-urls=" + unreachableUrl,
                        "ateng.solid.ext.job.worker-auth-mode=HMAC_SHA256",
                        "ateng.solid.ext.job.worker-hmac-secret=test-hmac-secret-1234567890",
                        "ateng.solid.ext.job.demo-handlers-enabled=true",
                        "ateng.job.enabled=true",
                        "ateng.job.mode=remote",
                        "ateng.job.worker.enabled=true",
                        "ateng.job.worker-group=solid-server",
                        "ateng.job.http-job.enabled=false",
                        "ateng.job.remote.server-urls=" + unreachableUrl,
                        "ateng.job.remote.connect-timeout=200ms",
                        "ateng.job.remote.request-timeout=500ms",
                        "ateng.job.remote.max-retries=0",
                        "ateng.job.remote.long-poll-wait=0s",
                        "ateng.job.remote.auth.mode=HMAC_SHA256",
                        "ateng.job.remote.auth.hmac.secret=test-hmac-secret-1234567890"
                )
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(io.github.atengk.job.engine.JobEngine.class);
                    assertThat(context).hasSingleBean(io.github.atengk.job.worker.spring.autoconfigure.AtengJobWorkerLifecycle.class);
                    assertThat(context.getBean(io.github.atengk.job.worker.spring.autoconfigure.AtengJobWorkerLifecycle.class)
                            .isRunning()).isTrue();
                    assertThat(context.getBean(io.github.atengk.job.engine.JobEngine.class)
                            .pendingRemoteRegistrationGroups()).containsExactly("solid-server");
                    assertThat(context).doesNotHaveBean(io.github.atengk.job.core.http.HttpJobHandler.class);
                });
    }

    @Test
    @DisplayName("内嵌模式（默认）应当注册宿主安全桥接、静态白名单并退让 BFF 代理控制器，且多租户按开关装配 TenantScopeResolver")
    void shouldAssembleEmbeddedSecurityBridgeAndBackOffProxyInEmbeddedMode() {
        contextRunner
                .withPropertyValues(
                        "ateng.solid.ext.job.enabled=true",
                        "ateng.solid.ext.job.mode=embedded",
                        "ateng.solid.tenant.enabled=true",
                        "ateng.job.enabled=false"
                )
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(io.github.atengk.job.admin.security.AtengJobAuthProvider.class);
                    assertThat(context).hasSingleBean(io.github.atengk.job.admin.security.TenantScopeResolver.class);
                    assertThat(context).hasSingleBean(io.github.atengk.boot.satoken.spi.SaTokenWhitelistProvider.class);
                    assertThat(context).doesNotHaveBean(io.github.atengk.solid.ext.job.controller.ExtJobConsoleProxyController.class);
                    assertThat(context).doesNotHaveBean(io.github.atengk.solid.ext.job.service.ExtJobConsoleProxyService.class);
                    assertThat(context.getBean(io.github.atengk.boot.satoken.spi.SaTokenWhitelistProvider.class).getWhitelist())
                            .contains("/admin/ext/job/console/ateng-job/", "/admin/ext/job/console/ateng-job/assets/**")
                            .noneMatch(path -> path.contains("/api/"));
                });

        contextRunner
                .withPropertyValues(
                        "ateng.solid.ext.job.enabled=true",
                        "ateng.solid.ext.job.mode=embedded",
                        "ateng.solid.tenant.enabled=false",
                        "ateng.job.enabled=false"
                )
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(io.github.atengk.job.admin.security.AtengJobAuthProvider.class);
                    assertThat(context).doesNotHaveBean(io.github.atengk.job.admin.security.TenantScopeResolver.class);
                });
    }

    @Test
    @DisplayName("宿主全包 @ComponentScan 扫描且 ext-job 关闭时，嵌套子配置绝不得误装配或报缺 Bean")
    void shouldBackOffCompletelyUnderHostComponentScanWhenDisabled() {
        // 默认 embedded 缺省态
        new ApplicationContextRunner()
                .withUserConfiguration(HostComponentScanFixture.class)
                .withPropertyValues(
                        "ateng.solid.ext.job.enabled=false",
                        "ateng.solid.ext.job.demo-handlers-enabled=true",
                        "ateng.solid.tenant.enabled=true"
                )
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean("extJobDescriptor");
                    assertThat(context).doesNotHaveBean(io.github.atengk.job.admin.security.AtengJobAuthProvider.class);
                    assertThat(context).doesNotHaveBean(io.github.atengk.job.admin.security.TenantScopeResolver.class);
                    assertThat(context).doesNotHaveBean(io.github.atengk.boot.satoken.spi.SaTokenWhitelistProvider.class);
                    assertThat(context).doesNotHaveBean(io.github.atengk.solid.ext.job.controller.ExtJobMetaController.class);
                    assertThat(context).doesNotHaveBean(io.github.atengk.solid.ext.job.controller.ExtJobConsoleProxyController.class);
                    assertThat(context).doesNotHaveBean(io.github.atengk.solid.ext.job.service.ExtJobConsoleProxyService.class);
                    assertThat(context).doesNotHaveBean(SolidJobDemoEchoHandler.class);
                    assertThat(context).doesNotHaveBean(SolidJobDemoShardingHandler.class);
                    assertThat(context).doesNotHaveBean(SolidJobDemoShowcaseHandlers.class);
                });

        // remote 显式态但主开关关闭
        new ApplicationContextRunner()
                .withUserConfiguration(HostComponentScanFixture.class)
                .withPropertyValues(
                        "ateng.solid.ext.job.enabled=false",
                        "ateng.solid.ext.job.mode=remote",
                        "ateng.solid.ext.job.demo-handlers-enabled=true"
                )
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean("extJobDescriptor");
                    assertThat(context).doesNotHaveBean(io.github.atengk.solid.ext.job.controller.ExtJobConsoleProxyController.class);
                    assertThat(context).doesNotHaveBean(io.github.atengk.solid.ext.job.service.ExtJobConsoleProxyService.class);
                    assertThat(context).doesNotHaveBean(SolidJobDemoEchoHandler.class);
                });
    }

    @Configuration(proxyBeanMethods = false)
    @ComponentScan("io.github.atengk.solid.ext.job")
    static class HostComponentScanFixture {
    }

    @Configuration(proxyBeanMethods = false)
    static class HostLongToStringJacksonConfig {
        @Bean
        ObjectMapper hostObjectMapper() {
            ObjectMapper mapper = new ObjectMapper();
            SimpleModule longToString = new SimpleModule();
            longToString.addSerializer(Long.class, ToStringSerializer.instance);
            longToString.addSerializer(Long.TYPE, ToStringSerializer.instance);
            mapper.registerModule(longToString);
            return mapper;
        }
    }

    record NumericPayload(long id, int count) {
    }
}
