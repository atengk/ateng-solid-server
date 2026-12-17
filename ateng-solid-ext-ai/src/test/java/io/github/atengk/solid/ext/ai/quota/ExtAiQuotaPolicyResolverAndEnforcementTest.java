package io.github.atengk.solid.ext.ai.quota;

import io.github.atengk.boot.ai.properties.AtengAiQuotaProperties;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.ai.entity.ExtAiModel;
import io.github.atengk.solid.ext.ai.entity.ExtAiQuotaPolicy;
import io.github.atengk.solid.ext.ai.enums.AiQuotaScopeType;
import io.github.atengk.solid.ext.ai.enums.ExtAiResultCode;
import io.github.atengk.solid.ext.ai.mapper.ExtAiModelMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiQuotaPolicyMapper;
import io.github.atengk.solid.ext.ai.properties.SolidExtAiProperties;
import io.github.atengk.solid.ext.ai.request.AiQuotaPolicyUpsertRequest;
import io.github.atengk.solid.ext.ai.support.AiOperatorContext;
import io.github.atengk.solid.ext.ai.support.ExtAiCacheCoordinator;
import io.github.atengk.solid.ext.ai.vo.AiQuotaPolicyVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link ExtAiQuotaPolicyResolver} 与 {@link AiQuotaEnforcementService} 双层硬配额合并、
 * 0 禁止 / {@code null} 不限 / 超限 123021~123024 与物理删恢复默认值单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class ExtAiQuotaPolicyResolverAndEnforcementTest {

    @Test
    @DisplayName("USER_OVERRIDE 应覆盖 TENANT_DEFAULT，NULL 不限、0 硬禁止、正数超限精确抛 123021~123024")
    void shouldMergePoliciesAndEnforceExactErrorCodes() {
        ExtAiQuotaPolicyMapper policyMapper = mock(ExtAiQuotaPolicyMapper.class);
        ExtAiModelMapper modelMapper = mock(ExtAiModelMapper.class);
        SolidExtAiProperties props = new SolidExtAiProperties();

        ExtAiQuotaPolicy tenantGlobal = new ExtAiQuotaPolicy();
        tenantGlobal.setTenantId(100L);
        tenantGlobal.setScopeType(AiQuotaScopeType.TENANT_DEFAULT.name());
        tenantGlobal.setTargetUserId(0L);
        tenantGlobal.setModelId(0L);
        tenantGlobal.setDailyRequestLimit(3L);
        tenantGlobal.setDailyTokenLimit(1000L);
        tenantGlobal.setUserDefaultDailyRequestLimit(1L);
        tenantGlobal.setUserDefaultDailyTokenLimit(200L);
        tenantGlobal.setStatus(0);

        // 用户 1002 特例：不限每日次数（null），每日 Token 严格限 150
        ExtAiQuotaPolicy user1002Override = new ExtAiQuotaPolicy();
        user1002Override.setTenantId(100L);
        user1002Override.setScopeType(AiQuotaScopeType.USER_OVERRIDE.name());
        user1002Override.setTargetUserId(1002L);
        user1002Override.setModelId(0L);
        user1002Override.setDailyRequestLimit(null);
        user1002Override.setDailyTokenLimit(150L);
        user1002Override.setStatus(0);

        // 用户 1003 特例：每日请求明确 0 禁止
        ExtAiQuotaPolicy user1003Zero = new ExtAiQuotaPolicy();
        user1003Zero.setTenantId(100L);
        user1003Zero.setScopeType(AiQuotaScopeType.USER_OVERRIDE.name());
        user1003Zero.setTargetUserId(1003L);
        user1003Zero.setModelId(0L);
        user1003Zero.setDailyRequestLimit(0L);
        user1003Zero.setStatus(0);

        when(policyMapper.selectActiveByTenant(100L))
                .thenReturn(List.of(tenantGlobal, user1002Override, user1003Zero));

        ExtAiQuotaPolicyResolver resolver = new ExtAiQuotaPolicyResolver(policyMapper, props);
        AtengAiQuotaProperties sdkProps = new AtengAiQuotaProperties();
        sdkProps.setEnabled(true);
        sdkProps.setIsolateByModel(true);
        CopyOnWriteArrayList<Boolean> cancelledFlags = new CopyOnWriteArrayList<>();
        ExtAiInMemoryQuotaChecker checker = new ExtAiInMemoryQuotaChecker(
                sdkProps,
                Clock.fixed(Instant.parse("2026-12-17T08:00:00Z"), ZoneOffset.UTC),
                resolver,
                List.of(evt -> cancelledFlags.add(evt.cancelled())),
                Runnable::run
        );
        AiQuotaEnforcementService service = new AiQuotaEnforcementService(
                policyMapper,
                modelMapper,
                resolver,
                checker,
                new StaticListableBeanFactory().getBeanProvider(io.github.atengk.boot.ai.ratelimit.AiRateLimiter.class),
                mock(ExtAiCacheCoordinator.class)
        );

        // 1. 用户 1003 请求上限=0 立即抛 123023
        assertThatThrownBy(() -> service.checkQuotaBeforeCall(100L, 1003L, 50L, 10))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getResultCode())
                .isEqualTo(ExtAiResultCode.AI_QUOTA_USER_REQUEST_EXCEEDED);

        // 2. 用户 1001 走租户默认单人 1 次/日：首次通过并记 120 Tokens (cancelled=true)
        service.checkQuotaBeforeCall(100L, 1001L, 50L, 50);
        service.recordUsage(100L, 1001L, 50L, 40, 80, 120, true);
        assertThat(cancelledFlags).contains(Boolean.TRUE);

        // 用户 1001 第 2 次即触发 123023（个人次数超限）
        assertThatThrownBy(() -> service.checkQuotaBeforeCall(100L, 1001L, 50L, 10))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getResultCode())
                .isEqualTo(ExtAiResultCode.AI_QUOTA_USER_REQUEST_EXCEEDED);

        // 3. 用户 1002 特例无次数限，但预估 160 > 150 Token 上限触发 123024
        assertThatThrownBy(() -> service.checkQuotaBeforeCall(100L, 1002L, 50L, 160))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getResultCode())
                .isEqualTo(ExtAiResultCode.AI_QUOTA_USER_TOKEN_EXCEEDED);

        // 用户 1002 先合法消费 2 次，此时租户总请求已达 3 次（1001: 1次 + 1002: 2次），第 4 次触发 123021（租户请求超限）
        service.checkQuotaBeforeCall(100L, 1002L, 50L, 50);
        service.recordUsage(100L, 1002L, 50L, 20, 30, 50, false);
        service.checkQuotaBeforeCall(100L, 1002L, 50L, 50);
        service.recordUsage(100L, 1002L, 50L, 20, 30, 50, false);
        assertThatThrownBy(() -> service.checkQuotaBeforeCall(100L, 1002L, 50L, 10))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getResultCode())
                .isEqualTo(ExtAiResultCode.AI_QUOTA_TENANT_REQUEST_EXCEEDED);
    }

    @Test
    @DisplayName("物理删除用户特例策略后应立即驱逐缓存并可再次幂等覆写")
    void shouldRestoreDefaultAfterPhysicalDeleteAndSupportReUpsert() {
        ExtAiQuotaPolicyMapper policyMapper = mock(ExtAiQuotaPolicyMapper.class);
        ExtAiModelMapper modelMapper = mock(ExtAiModelMapper.class);
        SolidExtAiProperties props = new SolidExtAiProperties();

        ExtAiQuotaPolicy tenantDefault = new ExtAiQuotaPolicy();
        tenantDefault.setId(1L);
        tenantDefault.setTenantId(100L);
        tenantDefault.setScopeType(AiQuotaScopeType.TENANT_DEFAULT.name());
        tenantDefault.setTargetUserId(0L);
        tenantDefault.setModelId(0L);
        tenantDefault.setUserDefaultDailyRequestLimit(5L);
        tenantDefault.setStatus(0);

        ExtAiQuotaPolicy userOverride = new ExtAiQuotaPolicy();
        userOverride.setId(2L);
        userOverride.setTenantId(100L);
        userOverride.setScopeType(AiQuotaScopeType.USER_OVERRIDE.name());
        userOverride.setTargetUserId(200L);
        userOverride.setModelId(0L);
        userOverride.setDailyRequestLimit(99L);
        userOverride.setStatus(0);

        when(policyMapper.selectActiveByTenant(100L))
                .thenReturn(List.of(tenantDefault, userOverride))
                .thenReturn(List.of(tenantDefault));
        when(policyMapper.physicalDeleteByIdAndTenant(2L, 100L)).thenReturn(1);
        when(policyMapper.selectByUniqueScope(eq(100L), eq(AiQuotaScopeType.USER_OVERRIDE.name()), eq(200L), eq(50L)))
                .thenReturn(null);
        ExtAiModel chatModel = new ExtAiModel();
        chatModel.setId(50L);
        chatModel.setTenantId(100L);
        chatModel.setModelName("MockChat");
        when(modelMapper.selectActiveByIdWithoutTenant(50L)).thenReturn(chatModel);

        ExtAiQuotaPolicyResolver resolver = new ExtAiQuotaPolicyResolver(policyMapper, props);
        ExtAiCacheCoordinator coordinator = new ExtAiCacheCoordinator(
                new StaticListableBeanFactory().getBeanProvider(io.github.atengk.boot.ai.registry.AiModelRegistry.class),
                new StaticListableBeanFactory().getBeanProvider(io.github.atengk.boot.ai.registry.EmbeddingModelRegistry.class),
                new StaticListableBeanFactory().getBeanProvider(io.github.atengk.boot.ai.prompt.PromptRegistry.class),
                new StaticListableBeanFactory().getBeanProvider(org.springframework.data.redis.core.StringRedisTemplate.class),
                new StaticListableBeanFactory().getBeanProvider(io.github.atengk.solid.ext.ai.rag.DbBoundedVectorIndexCache.class),
                new StaticListableBeanFactory() {{
                    addBean("resolver", resolver);
                }}.getBeanProvider(ExtAiQuotaPolicyResolver.class)
        );
        AiQuotaEnforcementService service = new AiQuotaEnforcementService(
                policyMapper,
                modelMapper,
                resolver,
                mock(io.github.atengk.boot.ai.quota.AiQuotaChecker.class),
                new StaticListableBeanFactory().getBeanProvider(io.github.atengk.boot.ai.ratelimit.AiRateLimiter.class),
                coordinator
        );

        assertThat(resolver.resolveDetailed(100L, 200L, 0L).userDailyRequests()).isEqualTo(99L);
        AiOperatorContext operator = new AiOperatorContext(100L, 100L, 1L, "admin", "管理员", false);
        service.deletePolicy(2L, operator);

        // 驱逐缓存后回读即恢复租户默认单人限额 5
        assertThat(resolver.resolveDetailed(100L, 200L, 0L).userDailyRequests()).isEqualTo(5L);

        // 再次针对同一用户配置策略无唯一键冲突
        AiQuotaPolicyUpsertRequest upsert = new AiQuotaPolicyUpsertRequest();
        upsert.setScopeType(AiQuotaScopeType.USER_OVERRIDE.name());
        upsert.setTargetUserId(200L);
        upsert.setModelId(50L);
        upsert.setDailyRequestLimit(10L);
        when(policyMapper.insert(any(ExtAiQuotaPolicy.class))).thenReturn(1);
        AiQuotaPolicyVO saved = service.upsertPolicy(upsert, operator);
        assertThat(saved.getDailyRequestLimit()).isEqualTo(10L);
    }
}
