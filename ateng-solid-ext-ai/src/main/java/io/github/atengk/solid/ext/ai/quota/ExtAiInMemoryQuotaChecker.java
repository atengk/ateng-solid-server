package io.github.atengk.solid.ext.ai.quota;

import io.github.atengk.boot.ai.properties.AtengAiQuotaProperties;
import io.github.atengk.boot.ai.quota.AiQuotaPolicyResolver;
import io.github.atengk.boot.ai.quota.AiUsageSettlementListener;
import io.github.atengk.boot.ai.quota.DefaultAiQuotaChecker;
import io.github.atengk.boot.ai.quota.QuotaWindow;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.util.List;
import java.util.concurrent.Executor;

/**
 * 基于内存桶的 {@code ext-ai} 扩展配额检查器（无 Redis 时降级回退），继承 {@link DefaultAiQuotaChecker}
 * 并向双层配额概览与执行服务暴露用户月度用量。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class ExtAiInMemoryQuotaChecker extends DefaultAiQuotaChecker implements ExtAiQuotaUsageReader {

    public ExtAiInMemoryQuotaChecker(
            AtengAiQuotaProperties properties,
            Clock clock,
            AiQuotaPolicyResolver policyResolver,
            List<AiUsageSettlementListener> settlementListeners,
            Executor settlementExecutor
    ) {
        super(properties, clock, policyResolver, settlementListeners, settlementExecutor);
    }

    @Override
    public long getUserMonthlyRequests(String tenantId, String userId) {
        String resolvedUser = resolveUserId(userId);
        if (!StringUtils.hasText(resolvedUser)) {
            return 0L;
        }
        String resolvedTenant = resolveTenantId(tenantId);
        String scope = buildUserScope(resolvedTenant, resolvedUser, QuotaWindow.MONTHLY);
        String bucket = QuotaWindow.MONTHLY.formatBucket(this.clock);
        return getRequestsInternal(scope, bucket, QuotaWindow.MONTHLY);
    }

    @Override
    public long getUserMonthlyTokens(String tenantId, String userId) {
        String resolvedUser = resolveUserId(userId);
        if (!StringUtils.hasText(resolvedUser)) {
            return 0L;
        }
        String resolvedTenant = resolveTenantId(tenantId);
        String scope = buildUserScope(resolvedTenant, resolvedUser, QuotaWindow.MONTHLY);
        String bucket = QuotaWindow.MONTHLY.formatBucket(this.clock);
        return getTokensInternal(scope, bucket, QuotaWindow.MONTHLY);
    }
}
