package io.github.atengk.solid.ext.ai.quota;

import io.github.atengk.boot.ai.quota.AiQuotaPolicy;
import io.github.atengk.boot.ai.quota.AiQuotaPolicyResolver;
import io.github.atengk.solid.ext.ai.entity.ExtAiQuotaPolicy;
import io.github.atengk.solid.ext.ai.enums.AiQuotaScopeType;
import io.github.atengk.solid.ext.ai.mapper.ExtAiQuotaPolicyMapper;
import io.github.atengk.solid.ext.ai.properties.SolidExtAiProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 基于 {@code ext_ai_quota_policy} 的多租户双层硬配额动态解析器（{@code USER_OVERRIDE} 优先于 {@code TENANT_DEFAULT}；
 * 保留字段 {@code null} 不限、{@code 0} 禁止、{@code > 0} 硬限语义，支持本地 TTL 缓存与集群热驱逐）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RequiredArgsConstructor
public class ExtAiQuotaPolicyResolver implements AiQuotaPolicyResolver {

    private final ExtAiQuotaPolicyMapper quotaPolicyMapper;
    private final SolidExtAiProperties properties;
    private final ConcurrentHashMap<Long, CachedTenantPolicies> tenantPolicyCache = new ConcurrentHashMap<>();

    /**
     * 解析面向 {@code ateng-boot-ai} 注册表的标准化 {@link AiQuotaPolicy}（其中 {@code null} 映射为 {@code -1L} 表示不限）。
     *
     * @param tenantId  租户主键字符串
     * @param userId    用户主键字符串（可空）
     * @param modelName 模型主键或注册表键（如 {@code "123"} 或 {@code "m:123"}）
     * @return 解析后的策略对象
     */
    @Override
    public AiQuotaPolicy resolve(String tenantId, String userId, String modelName) {
        Long tid = parseNonNegativeLong(tenantId);
        if (tid == null) {
            return AiQuotaPolicy.empty();
        }
        Long uid = parsePositiveLong(userId);
        Long mid = parseModelId(modelName);
        ResolvedQuotaPolicy detailed = resolveDetailed(tid, uid, mid);
        return AiQuotaPolicy.builder()
                .tenantDailyRequests(toSdkLimit(detailed.tenantDailyRequests()))
                .tenantDailyTokens(toSdkLimit(detailed.tenantDailyTokens()))
                .tenantMonthlyRequests(toSdkLimit(detailed.tenantMonthlyRequests()))
                .tenantMonthlyTokens(toSdkLimit(detailed.tenantMonthlyTokens()))
                .modelDailyRequests(toSdkLimit(detailed.modelDailyRequests()))
                .modelDailyTokens(toSdkLimit(detailed.modelDailyTokens()))
                .modelMonthlyRequests(toSdkLimit(detailed.modelMonthlyRequests()))
                .modelMonthlyTokens(toSdkLimit(detailed.modelMonthlyTokens()))
                .userDailyRequests(toSdkLimit(detailed.userDailyRequests()))
                .userDailyTokens(toSdkLimit(detailed.userDailyTokens()))
                .userMonthlyRequests(toSdkLimit(detailed.userMonthlyRequests()))
                .userMonthlyTokens(toSdkLimit(detailed.userMonthlyTokens()))
                .build();
    }

    /**
     * 解析精确双层配额策略（保留 {@code null}=不限 / {@code 0}=禁止 / {@code >0}=硬限语义）。
     *
     * @param tenantId 工作租户主键
     * @param userId   调用用户主键（{@code null} 或 {@code <= 0} 时仅返回租户/模型级限额）
     * @param modelId  目标模型主键（可空）
     * @return 详细策略合并快照
     */
    public ResolvedQuotaPolicy resolveDetailed(Long tenantId, Long userId, Long modelId) {
        if (tenantId == null || tenantId < 0L) {
            return ResolvedQuotaPolicy.unlimited();
        }
        List<ExtAiQuotaPolicy> rows = getCachedTenantPolicies(tenantId);
        if (rows.isEmpty()) {
            return ResolvedQuotaPolicy.unlimited();
        }

        ExtAiQuotaPolicy tenantGlobal = null;
        ExtAiQuotaPolicy tenantModel = null;
        ExtAiQuotaPolicy userGlobal = null;
        ExtAiQuotaPolicy userModel = null;
        boolean hasUser = userId != null && userId > 0L;
        boolean hasModel = modelId != null && modelId > 0L;

        for (ExtAiQuotaPolicy row : rows) {
            if (row == null || !Integer.valueOf(0).equals(row.getStatus())) {
                continue;
            }
            Long rowModelId = row.getModelId() != null ? row.getModelId() : 0L;
            if (AiQuotaScopeType.TENANT_DEFAULT.name().equals(row.getScopeType())) {
                if (rowModelId == 0L) {
                    tenantGlobal = row;
                } else if (hasModel && rowModelId.equals(modelId)) {
                    tenantModel = row;
                }
            } else if (hasUser && AiQuotaScopeType.USER_OVERRIDE.name().equals(row.getScopeType())
                    && userId.equals(row.getTargetUserId())) {
                if (rowModelId == 0L) {
                    userGlobal = row;
                } else if (hasModel && rowModelId.equals(modelId)) {
                    userModel = row;
                }
            }
        }

        Long tenantDailyReq = tenantGlobal != null ? tenantGlobal.getDailyRequestLimit() : null;
        Long tenantDailyTok = tenantGlobal != null ? tenantGlobal.getDailyTokenLimit() : null;
        Long tenantMonthlyReq = tenantGlobal != null ? tenantGlobal.getMonthlyRequestLimit() : null;
        Long tenantMonthlyTok = tenantGlobal != null ? tenantGlobal.getMonthlyTokenLimit() : null;

        Long modelDailyReq = tenantModel != null ? tenantModel.getDailyRequestLimit() : null;
        Long modelDailyTok = tenantModel != null ? tenantModel.getDailyTokenLimit() : null;
        Long modelMonthlyReq = tenantModel != null ? tenantModel.getMonthlyRequestLimit() : null;
        Long modelMonthlyTok = tenantModel != null ? tenantModel.getMonthlyTokenLimit() : null;

        Long userDailyReq = null;
        Long userDailyTok = null;
        Long userMonthlyReq = null;
        Long userMonthlyTok = null;

        if (hasUser) {
            if (userModel != null) {
                userDailyReq = userModel.getDailyRequestLimit();
                userDailyTok = userModel.getDailyTokenLimit();
                userMonthlyReq = userModel.getMonthlyRequestLimit();
                userMonthlyTok = userModel.getMonthlyTokenLimit();
            } else if (userGlobal != null) {
                userDailyReq = userGlobal.getDailyRequestLimit();
                userDailyTok = userGlobal.getDailyTokenLimit();
                userMonthlyReq = userGlobal.getMonthlyRequestLimit();
                userMonthlyTok = userGlobal.getMonthlyTokenLimit();
            } else {
                userDailyReq = firstNonNull(
                        tenantModel != null ? tenantModel.getUserDefaultDailyRequestLimit() : null,
                        tenantGlobal != null ? tenantGlobal.getUserDefaultDailyRequestLimit() : null
                );
                userDailyTok = firstNonNull(
                        tenantModel != null ? tenantModel.getUserDefaultDailyTokenLimit() : null,
                        tenantGlobal != null ? tenantGlobal.getUserDefaultDailyTokenLimit() : null
                );
                userMonthlyReq = firstNonNull(
                        tenantModel != null ? tenantModel.getUserDefaultMonthlyRequestLimit() : null,
                        tenantGlobal != null ? tenantGlobal.getUserDefaultMonthlyRequestLimit() : null
                );
                userMonthlyTok = firstNonNull(
                        tenantModel != null ? tenantModel.getUserDefaultMonthlyTokenLimit() : null,
                        tenantGlobal != null ? tenantGlobal.getUserDefaultMonthlyTokenLimit() : null
                );
            }
        }

        return new ResolvedQuotaPolicy(
                tenantDailyReq, tenantDailyTok, tenantMonthlyReq, tenantMonthlyTok,
                modelDailyReq, modelDailyTok, modelMonthlyReq, modelMonthlyTok,
                userDailyReq, userDailyTok, userMonthlyReq, userMonthlyTok
        );
    }

    /**
     * 驱逐指定租户的配额策略本地缓存（策略增删改与集群 Pub/Sub 同步调用）。
     *
     * @param tenantId 目标租户主键（为空时清空全部）
     */
    public void evictTenant(Long tenantId) {
        if (tenantId == null) {
            tenantPolicyCache.clear();
            return;
        }
        tenantPolicyCache.remove(tenantId);
    }

    private List<ExtAiQuotaPolicy> getCachedTenantPolicies(Long tenantId) {
        long nowSec = Instant.now().getEpochSecond();
        CachedTenantPolicies cached = tenantPolicyCache.get(tenantId);
        if (cached != null && nowSec < cached.expireAtEpochSec()) {
            return cached.policies();
        }
        List<ExtAiQuotaPolicy> loaded = quotaPolicyMapper.selectActiveByTenant(tenantId);
        List<ExtAiQuotaPolicy> snapshot = CollectionUtils.isEmpty(loaded)
                ? Collections.emptyList()
                : List.copyOf(loaded);
        int ttlSeconds = properties != null && properties.getCacheTtlSeconds() > 0
                ? properties.getCacheTtlSeconds()
                : 60;
        tenantPolicyCache.put(tenantId, new CachedTenantPolicies(snapshot, nowSec + ttlSeconds));
        return snapshot;
    }

    private static long toSdkLimit(Long limit) {
        return limit != null ? limit : -1L;
    }

    private static Long firstNonNull(Long primary, Long fallback) {
        return primary != null ? primary : fallback;
    }

    private static Long parseNonNegativeLong(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        try {
            long val = Long.parseLong(raw.trim());
            return val >= 0L ? val : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static Long parsePositiveLong(String raw) {
        Long val = parseNonNegativeLong(raw);
        return val != null && val > 0L ? val : null;
    }

    private static Long parseModelId(String modelName) {
        if (!StringUtils.hasText(modelName)) {
            return null;
        }
        String trimmed = modelName.trim();
        if (trimmed.startsWith("m:") || trimmed.startsWith("M:")) {
            trimmed = trimmed.substring(2).trim();
        }
        return parsePositiveLong(trimmed);
    }

    private record CachedTenantPolicies(List<ExtAiQuotaPolicy> policies, long expireAtEpochSec) {
    }

    /**
     * 精确保留 {@code null}(不限)、{@code 0}(禁止)、{@code >0}(硬上限) 三态语义的合并配额快照。
     */
    public record ResolvedQuotaPolicy(
            Long tenantDailyRequests,
            Long tenantDailyTokens,
            Long tenantMonthlyRequests,
            Long tenantMonthlyTokens,
            Long modelDailyRequests,
            Long modelDailyTokens,
            Long modelMonthlyRequests,
            Long modelMonthlyTokens,
            Long userDailyRequests,
            Long userDailyTokens,
            Long userMonthlyRequests,
            Long userMonthlyTokens
    ) {

        /**
         * 构造全部维度不限的空策略快照。
         */
        public static ResolvedQuotaPolicy unlimited() {
            return new ResolvedQuotaPolicy(
                    null, null, null, null,
                    null, null, null, null,
                    null, null, null, null
            );
        }
    }
}
