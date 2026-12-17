package io.github.atengk.solid.ext.ai.quota;

import io.github.atengk.boot.ai.properties.AtengAiQuotaProperties;
import io.github.atengk.boot.ai.quota.AiQuotaPolicyResolver;
import io.github.atengk.boot.ai.quota.AiUsageSettlementListener;
import io.github.atengk.boot.ai.quota.QuotaWindow;
import io.github.atengk.boot.ai.quota.RedisAiQuotaChecker;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.util.List;
import java.util.concurrent.Executor;

/**
 * 基于 Redis 分布式桶的 {@code ext-ai} 扩展配额检查器，继承 {@link RedisAiQuotaChecker}
 * 并直接复用同源 Redis 键空间读取用户月度请求次数与 Token 消耗。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class ExtAiRedisQuotaChecker extends RedisAiQuotaChecker implements ExtAiQuotaUsageReader {

    public ExtAiRedisQuotaChecker(
            AtengAiQuotaProperties properties,
            StringRedisTemplate redisTemplate,
            Clock clock,
            AiQuotaPolicyResolver policyResolver,
            List<AiUsageSettlementListener> settlementListeners,
            Executor settlementExecutor
    ) {
        super(properties, redisTemplate, clock, policyResolver, settlementListeners, settlementExecutor);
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
