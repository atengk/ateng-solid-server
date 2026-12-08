package io.github.atengk.solid.ext.job.local;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.job.local.enums.TriggerType;
import io.github.atengk.boot.job.local.model.JobContext;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.ext.job.local.enums.ExtJobLocalResultCode;
import io.github.atengk.solid.ext.job.local.handler.SolidDemoEchoJobHandler;
import io.github.atengk.solid.ext.job.local.spi.SolidLocalJobHandler;
import io.github.atengk.solid.ext.job.local.spi.SolidLocalJobHandlerRegistry;
import io.github.atengk.solid.ext.job.local.support.ExtJobLocalParamSupport;
import io.github.atengk.solid.ext.job.local.support.SolidTenantProvider;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.env.MockEnvironment;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 参数保留键剥离浅合并、{@link SolidTenantProvider} 租户发现与白名单处理器注册表及演示处理器单元测试。
 *
 * @author Ateng
 * @since 2026-12-08
 */
class ExtJobLocalParamAndTenantSupportTest {

    private final ExtJobLocalParamSupport paramSupport = new ExtJobLocalParamSupport(new ObjectMapper());

    @AfterEach
    void cleanContext() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
    }

    @Test
    @DisplayName("JSON 参数仅允许顶层对象且长度超限或非法类型应抛 114005，同时剥离保留键并浅合并")
    void shouldValidateStripReservedKeysAndShallowMerge() {
        assertThatThrownBy(() -> paramSupport.parseSanitizedMap("[1,2,3]", 1024))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtJobLocalResultCode.JOB_PARAMS_INVALID.getCode());

        assertThatThrownBy(() -> paramSupport.sanitizeAndNormalizeJson("{\"k\":\"123456\"}", 10))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtJobLocalResultCode.JOB_PARAMS_INVALID.getCode());

        String normalized = paramSupport.sanitizeAndNormalizeJson(
                "{\"traceId\":\"spoof\",\"userId\":\"999\",\"tenantId\":\"88\",\"a\":1,\"b\":\"base\"}",
                1024
        );
        assertThat(normalized)
                .doesNotContain("traceId")
                .doesNotContain("userId")
                .doesNotContain("tenantId")
                .contains("\"a\":1")
                .contains("\"b\":\"base\"");

        Map<String, Object> merged = paramSupport.mergeEffectiveParams(
                normalized,
                Map.of("traceId", "evil", "userId", "0", "tenantId", "99", "b", "override", "c", true)
        );
        assertThat(merged)
                .doesNotContainKeys("traceId", "userId", "tenantId")
                .containsEntry("a", 1)
                .containsEntry("b", "override")
                .containsEntry("c", true);
    }

    @Test
    @DisplayName("SolidTenantProvider 单租户返回平台租户 0，多租户实时委托可用租户清单")
    @SuppressWarnings("unchecked")
    void shouldResolveTenantIdsBasedOnMultiTenantToggle() {
        SolidTenantProperties tenantProps = new SolidTenantProperties();
        tenantProps.setEnabled(false);

        RemoteTenantService remoteTenantService = mock(RemoteTenantService.class);
        ObjectProvider<SolidTenantProperties> propsProvider = mock(ObjectProvider.class);
        ObjectProvider<RemoteTenantService> serviceProvider = mock(ObjectProvider.class);
        when(propsProvider.getIfAvailable()).thenReturn(tenantProps);
        when(serviceProvider.getIfAvailable()).thenReturn(remoteTenantService);

        SolidTenantProvider provider = new SolidTenantProvider(propsProvider, serviceProvider);

        assertThat(provider.getTenantIds()).containsExactly(SolidConstants.PLATFORM_TENANT_ID_STR);
        verifyNoInteractions(remoteTenantService);

        tenantProps.setEnabled(true);
        when(remoteTenantService.listAvailableTenantIds()).thenReturn(List.of(0L, 1001L, 1002L));

        assertThat(provider.getTenantIds()).containsExactly("0", "1001", "1002");
        verify(remoteTenantService).listAvailableTenantIds();
    }

    @Test
    @DisplayName("SolidLocalJobHandlerRegistry 遇重复编码须启动期 Fail-Fast")
    void shouldFailFastOnDuplicateHandlerCode() {
        SolidLocalJobHandler first = dummyHandler("dupCode");
        SolidLocalJobHandler second = dummyHandler("dupCode");

        assertThatThrownBy(() -> new SolidLocalJobHandlerRegistry(List.of(first, second)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("dupCode");
    }

    @Test
    @DisplayName("SolidDemoEchoJobHandler 应截断超长文本且在 prod 环境下强制忽略 simulateFailure")
    void shouldTruncateMessageAndIgnoreSimulateFailureInProd() throws Exception {
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        SolidDemoEchoJobHandler prodHandler = new SolidDemoEchoJobHandler(prodEnv);

        TenantContextHolder.setTenantId("0");
        UserContextHolder.set("100");
        JobContext ctx = JobContext.builder()
                .jobName("demo")
                .triggerType(TriggerType.MANUAL)
                .fireTime(Instant.now())
                .traceId("t-1")
                .build();

        String longMsg = "X".repeat(260);
        Object result = prodHandler.execute(ctx, Map.of("message", longMsg, "sleepMs", 0, "simulateFailure", true));
        assertThat(String.valueOf(result)).startsWith("echo=" + "X".repeat(200));
        assertThat(ctx.getLogs()).anyMatch(line -> line.contains("prod 环境已强制忽略 simulateFailure"));

        MockEnvironment devEnv = new MockEnvironment();
        devEnv.setActiveProfiles("dev");
        SolidDemoEchoJobHandler devHandler = new SolidDemoEchoJobHandler(devEnv);
        assertThatThrownBy(() -> devHandler.execute(ctx, Map.of("message", "boom", "simulateFailure", true)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("boom");
    }

    private static SolidLocalJobHandler dummyHandler(String code) {
        return new SolidLocalJobHandler() {
            @Override
            public String getHandlerCode() {
                return code;
            }

            @Override
            public String getDisplayName() {
                return code;
            }

            @Override
            public Object execute(JobContext context, Map<String, Object> effectiveParams) {
                return "ok";
            }
        };
    }
}
