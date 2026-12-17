package io.github.atengk.solid.ext.ai.quota;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.ai.exception.AiException;
import io.github.atengk.boot.ai.quota.AiQuotaChecker;
import io.github.atengk.boot.ai.ratelimit.AiRateLimiter;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.ai.entity.ExtAiModel;
import io.github.atengk.solid.ext.ai.entity.ExtAiQuotaPolicy;
import io.github.atengk.solid.ext.ai.enums.AiQuotaScopeType;
import io.github.atengk.solid.ext.ai.enums.ExtAiResultCode;
import io.github.atengk.solid.ext.ai.mapper.ExtAiModelMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiQuotaPolicyMapper;
import io.github.atengk.solid.ext.ai.request.AiQuotaPolicyUpsertRequest;
import io.github.atengk.solid.ext.ai.support.AiContextSupport;
import io.github.atengk.solid.ext.ai.support.AiOperatorContext;
import io.github.atengk.solid.ext.ai.support.ExtAiCacheCoordinator;
import io.github.atengk.solid.ext.ai.vo.AiQuotaMySummaryVO;
import io.github.atengk.solid.ext.ai.vo.AiQuotaPolicyVO;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * AI 双层硬配额（租户总配额 + 单用户个人配额）预检、流取消估算结算、频控保护及策略管理核心服务。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RequiredArgsConstructor
public class AiQuotaEnforcementService {

    private final ExtAiQuotaPolicyMapper quotaPolicyMapper;
    private final ExtAiModelMapper modelMapper;
    private final ExtAiQuotaPolicyResolver policyResolver;
    private final AiQuotaChecker quotaChecker;
    private final ObjectProvider<AiRateLimiter> rateLimiterProvider;
    private final ExtAiCacheCoordinator cacheCoordinator;

    /**
     * 在调用大模型前执行限流与双层硬配额强预检（精准抛出 {@code 123021 ~ 123025}）。
     *
     * @param tenantId              工作租户主键
     * @param userId                调用用户主键（可空；大于 0 时同步校验单用户硬限）
     * @param modelId               实际调用模型主键（可空）
     * @param estimatedPromptTokens 本次输入估算 Token 数
     */
    public void checkQuotaBeforeCall(Long tenantId, Long userId, Long modelId, int estimatedPromptTokens) {
        if (tenantId == null || tenantId < 0L) {
            return;
        }
        String tenantKey = String.valueOf(tenantId);
        String userKey = userId != null && userId > 0L ? String.valueOf(userId) : null;
        String modelKey = modelId != null && modelId > 0L ? String.valueOf(modelId) : null;
        int safeEstimatedTokens = Math.max(0, estimatedPromptTokens);

        // 1. 若容器装配了底层限流器，先行执行 QPS/并发频控拦截（123025）
        AiRateLimiter rateLimiter = rateLimiterProvider != null ? rateLimiterProvider.getIfAvailable() : null;
        if (rateLimiter != null) {
            try {
                AiRateLimiter.acquireCompat(rateLimiter, tenantKey, userKey, modelKey, safeEstimatedTokens);
            } catch (AiException ex) {
                throw new BusinessException(ExtAiResultCode.AI_RATE_LIMIT_EXCEEDED, ex.getMessage(), ex);
            }
        }

        // 2. 脱离任何外层 ignoreTenant 干扰，严格核对零禁止态与双层日/月硬配额桶
        TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtAiQuotaPolicyResolver.ResolvedQuotaPolicy policy = policyResolver.resolveDetailed(tenantId, userId, modelId);

            // 2a. 租户全局日/月桶硬检查（123021 / 123022）
            checkBucketStrict(
                    policy.tenantDailyRequests(),
                    policy.tenantDailyTokens(),
                    quotaChecker.getDailyRequests(tenantKey),
                    quotaChecker.getDailyTokens(tenantKey),
                    safeEstimatedTokens,
                    ExtAiResultCode.AI_QUOTA_TENANT_REQUEST_EXCEEDED,
                    ExtAiResultCode.AI_QUOTA_TENANT_TOKEN_EXCEEDED
            );
            checkBucketStrict(
                    policy.tenantMonthlyRequests(),
                    policy.tenantMonthlyTokens(),
                    quotaChecker.getMonthlyRequests(tenantKey, null),
                    quotaChecker.getMonthlyTokens(tenantKey, null),
                    safeEstimatedTokens,
                    ExtAiResultCode.AI_QUOTA_TENANT_REQUEST_EXCEEDED,
                    ExtAiResultCode.AI_QUOTA_TENANT_TOKEN_EXCEEDED
            );

            // 2b. 租户内特定模型日/月桶硬检查（123021 / 123022）
            if (modelKey != null) {
                checkBucketStrict(
                        policy.modelDailyRequests(),
                        policy.modelDailyTokens(),
                        quotaChecker.getDailyRequests(tenantKey, modelKey),
                        quotaChecker.getDailyTokens(tenantKey, modelKey),
                        safeEstimatedTokens,
                        ExtAiResultCode.AI_QUOTA_TENANT_REQUEST_EXCEEDED,
                        ExtAiResultCode.AI_QUOTA_TENANT_TOKEN_EXCEEDED
                );
                checkBucketStrict(
                        policy.modelMonthlyRequests(),
                        policy.modelMonthlyTokens(),
                        quotaChecker.getMonthlyRequests(tenantKey, modelKey),
                        quotaChecker.getMonthlyTokens(tenantKey, modelKey),
                        safeEstimatedTokens,
                        ExtAiResultCode.AI_QUOTA_TENANT_REQUEST_EXCEEDED,
                        ExtAiResultCode.AI_QUOTA_TENANT_TOKEN_EXCEEDED
                );
            }

            // 2c. 单用户日/月桶硬检查（123023 / 123024）
            if (userKey != null) {
                checkBucketStrict(
                        policy.userDailyRequests(),
                        policy.userDailyTokens(),
                        quotaChecker.getUserDailyRequests(tenantKey, userKey),
                        quotaChecker.getUserDailyTokens(tenantKey, userKey),
                        safeEstimatedTokens,
                        ExtAiResultCode.AI_QUOTA_USER_REQUEST_EXCEEDED,
                        ExtAiResultCode.AI_QUOTA_USER_TOKEN_EXCEEDED
                );
                checkBucketStrict(
                        policy.userMonthlyRequests(),
                        policy.userMonthlyTokens(),
                        getUserMonthlyRequestsSafe(tenantKey, userKey),
                        getUserMonthlyTokensSafe(tenantKey, userKey),
                        safeEstimatedTokens,
                        ExtAiResultCode.AI_QUOTA_USER_REQUEST_EXCEEDED,
                        ExtAiResultCode.AI_QUOTA_USER_TOKEN_EXCEEDED
                );
            }

            // 2d. 协同调用底座 AiQuotaChecker 兜底复验
            try {
                quotaChecker.checkQuota(tenantKey, userKey, modelKey, safeEstimatedTokens);
            } catch (AiException ex) {
                throw translateSdkQuotaException(ex);
            }
        });
    }

    /**
     * 在一次模型对话完成后（含主动取消或端断线场景）执行用量记账与异步配额结算派发。
     *
     * @param tenantId         工作租户主键
     * @param userId           调用用户主键（可空）
     * @param modelId          实际模型主键（可空）
     * @param promptTokens     输入 Token 数
     * @param completionTokens 输出 Token 数
     * @param totalTokens      总 Token 数
     * @param cancelled        是否因主动取消或客户端断线中止
     */
    public void recordUsage(
            Long tenantId,
            Long userId,
            Long modelId,
            int promptTokens,
            int completionTokens,
            int totalTokens,
            boolean cancelled
    ) {
        if (tenantId == null || tenantId < 0L) {
            return;
        }
        String tenantKey = String.valueOf(tenantId);
        String userKey = userId != null && userId > 0L ? String.valueOf(userId) : null;
        String modelKey = modelId != null && modelId > 0L ? String.valueOf(modelId) : null;
        int safePrompt = Math.max(0, promptTokens);
        int safeCompletion = Math.max(0, completionTokens);
        int safeTotal = Math.max(0, totalTokens);

        TenantContextHolder.runWithTenant(tenantId, () ->
                quotaChecker.recordUsage(tenantKey, userKey, modelKey, safePrompt, safeCompletion, safeTotal, cancelled)
        );
    }

    /**
     * 查询当前工作租户全部配额策略规则（含租户默认与用户覆盖特例）。
     *
     * @param operator 当前操作人上下文
     * @return 配额策略视图列表
     */
    public List<AiQuotaPolicyVO> listPolicies(AiOperatorContext operator) {
        Long workTenantId = operator.workTenantId();
        LambdaQueryWrapper<ExtAiQuotaPolicy> wrapper = Wrappers.<ExtAiQuotaPolicy>lambdaQuery()
                .eq(ExtAiQuotaPolicy::getTenantId, workTenantId)
                .orderByAsc(ExtAiQuotaPolicy::getScopeType)
                .orderByAsc(ExtAiQuotaPolicy::getModelId)
                .orderByAsc(ExtAiQuotaPolicy::getTargetUserId)
                .orderByAsc(ExtAiQuotaPolicy::getId);

        List<ExtAiQuotaPolicy> rows = TenantContextHolder.runWithTenant(
                workTenantId,
                () -> quotaPolicyMapper.selectList(wrapper)
        );
        if (CollectionUtils.isEmpty(rows)) {
            return Collections.emptyList();
        }
        Map<Long, String> modelNames = resolveModelNames(rows);
        return rows.stream().map(row -> toPolicyVO(row, modelNames)).toList();
    }

    /**
     * 幂等新建或更新配额策略（按唯一键 {@code tenant_id + scope_type + target_user_id + model_id}）。
     *
     * @param request  配额策略配置请求体
     * @param operator 当前操作人上下文
     * @return 保存后的配额策略视图
     */
    @Transactional(rollbackFor = Exception.class)
    public AiQuotaPolicyVO upsertPolicy(AiQuotaPolicyUpsertRequest request, AiOperatorContext operator) {
        Long workTenantId = operator.workTenantId();
        AiQuotaScopeType scopeType = parseScopeTypeStrict(request.getScopeType());
        Long targetUserId = normalizeTargetUserId(scopeType, request.getTargetUserId());
        Long modelId = request.getModelId() != null ? request.getModelId() : 0L;
        if (modelId < 0L) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "目标模型主键不能为负数");
        }
        if (modelId > 0L) {
            ExtAiModel model = modelMapper.selectActiveByIdWithoutTenant(modelId);
            boolean visible = model != null && (Objects.equals(model.getTenantId(), workTenantId)
                    || (SolidConstants.PLATFORM_TENANT_ID.equals(model.getTenantId())
                    && Integer.valueOf(1).equals(model.getPlatformShared())));
            if (!visible) {
                throw new BusinessException(ExtAiResultCode.AI_MODEL_NOT_FOUND, "配额规则关联的模型不存在或无权访问");
            }
        }

        ExtAiQuotaPolicy existing = quotaPolicyMapper.selectByUniqueScope(
                workTenantId, scopeType.name(), targetUserId, modelId
        );
        if (existing == null) {
            ExtAiQuotaPolicy created = new ExtAiQuotaPolicy();
            created.setTenantId(workTenantId);
            created.setScopeType(scopeType.name());
            created.setTargetUserId(targetUserId);
            created.setModelId(modelId);
            applyPolicyFields(created, scopeType, request);
            try {
                TenantContextHolder.runWithTenant(workTenantId, () -> quotaPolicyMapper.insert(created));
            } catch (DuplicateKeyException ex) {
                ExtAiQuotaPolicy raced = quotaPolicyMapper.selectByUniqueScope(
                        workTenantId, scopeType.name(), targetUserId, modelId
                );
                if (raced == null) {
                    throw ex;
                }
                applyPolicyFields(raced, scopeType, request);
                TenantContextHolder.runWithTenant(workTenantId, () -> quotaPolicyMapper.updateById(raced));
                cacheCoordinator.evictQuotaAfterCommit(workTenantId);
                return toPolicyVO(raced, resolveModelNames(List.of(raced)));
            }
            cacheCoordinator.evictQuotaAfterCommit(workTenantId);
            return toPolicyVO(created, resolveModelNames(List.of(created)));
        }

        applyPolicyFields(existing, scopeType, request);
        TenantContextHolder.runWithTenant(workTenantId, () -> quotaPolicyMapper.updateById(existing));
        cacheCoordinator.evictQuotaAfterCommit(workTenantId);
        return toPolicyVO(existing, resolveModelNames(List.of(existing)));
    }

    /**
     * 物理删除单条配额策略记录（无软删痕迹，自然恢复租户默认且再覆盖零唯一键碰撞）。
     *
     * @param id       策略主键
     * @param operator 当前操作人上下文
     */
    @Transactional(rollbackFor = Exception.class)
    public void deletePolicy(Long id, AiOperatorContext operator) {
        if (id == null || id <= 0L) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "配额策略主键不能为空");
        }
        Long workTenantId = operator.workTenantId();
        int deleted = quotaPolicyMapper.physicalDeleteByIdAndTenant(id, workTenantId);
        if (deleted <= 0) {
            throw new BusinessException(CommonResultCode.NOT_FOUND, "配额策略不存在或无权操作");
        }
        cacheCoordinator.evictQuotaAfterCommit(workTenantId);
    }

    /**
     * 查询当前登录用户的个人及工作租户配额已用与生效上限汇总。
     *
     * @param modelId  可选模型主键（非空时同时叠加模型级单用户限额视图）
     * @param operator 当前操作人上下文
     * @return 配额消耗与上限概览视图
     */
    public AiQuotaMySummaryVO getMySummary(Long modelId, AiOperatorContext operator) {
        Long workTenantId = operator.workTenantId();
        Long userId = operator.userId();
        String tenantKey = String.valueOf(workTenantId);
        String userKey = String.valueOf(userId);
        Long normalizedModelId = modelId != null && modelId > 0L ? modelId : null;

        return TenantContextHolder.runWithTenant(workTenantId, () -> {
            ExtAiQuotaPolicyResolver.ResolvedQuotaPolicy policy = policyResolver.resolveDetailed(
                    workTenantId, userId, normalizedModelId
            );
            return AiQuotaMySummaryVO.builder()
                    .tenantId(workTenantId)
                    .userId(userId)
                    .modelId(normalizedModelId)
                    .userDailyRequestsUsed(quotaChecker.getUserDailyRequests(tenantKey, userKey))
                    .userDailyRequestsLimit(policy.userDailyRequests())
                    .userDailyTokensUsed(quotaChecker.getUserDailyTokens(tenantKey, userKey))
                    .userDailyTokensLimit(policy.userDailyTokens())
                    .userMonthlyRequestsUsed(getUserMonthlyRequestsSafe(tenantKey, userKey))
                    .userMonthlyRequestsLimit(policy.userMonthlyRequests())
                    .userMonthlyTokensUsed(getUserMonthlyTokensSafe(tenantKey, userKey))
                    .userMonthlyTokensLimit(policy.userMonthlyTokens())
                    .tenantDailyRequestsUsed(quotaChecker.getDailyRequests(tenantKey))
                    .tenantDailyRequestsLimit(policy.tenantDailyRequests())
                    .tenantDailyTokensUsed(quotaChecker.getDailyTokens(tenantKey))
                    .tenantDailyTokensLimit(policy.tenantDailyTokens())
                    .tenantMonthlyRequestsUsed(quotaChecker.getMonthlyRequests(tenantKey, null))
                    .tenantMonthlyRequestsLimit(policy.tenantMonthlyRequests())
                    .tenantMonthlyTokensUsed(quotaChecker.getMonthlyTokens(tenantKey, null))
                    .tenantMonthlyTokensLimit(policy.tenantMonthlyTokens())
                    .build();
        });
    }

    private long getUserMonthlyRequestsSafe(String tenantKey, String userKey) {
        if (quotaChecker instanceof ExtAiQuotaUsageReader reader) {
            return reader.getUserMonthlyRequests(tenantKey, userKey);
        }
        return 0L;
    }

    private long getUserMonthlyTokensSafe(String tenantKey, String userKey) {
        if (quotaChecker instanceof ExtAiQuotaUsageReader reader) {
            return reader.getUserMonthlyTokens(tenantKey, userKey);
        }
        return 0L;
    }

    private static void checkBucketStrict(
            Long requestLimit,
            Long tokenLimit,
            long usedRequests,
            long usedTokens,
            int estimatedPromptTokens,
            ExtAiResultCode requestExceededCode,
            ExtAiResultCode tokenExceededCode
    ) {
        if (requestLimit != null) {
            if (requestLimit <= 0L || usedRequests >= requestLimit) {
                throw new BusinessException(requestExceededCode);
            }
        }
        if (tokenLimit != null) {
            if (tokenLimit <= 0L || usedTokens >= tokenLimit || usedTokens + estimatedPromptTokens > tokenLimit) {
                throw new BusinessException(tokenExceededCode);
            }
        }
    }

    private static BusinessException translateSdkQuotaException(AiException ex) {
        String msg = ex.getMessage() != null ? ex.getMessage() : "";
        boolean isToken = msg.contains("Token") || msg.contains("token");
        boolean isUser = msg.contains("用户");
        if (isUser) {
            return new BusinessException(
                    isToken ? ExtAiResultCode.AI_QUOTA_USER_TOKEN_EXCEEDED : ExtAiResultCode.AI_QUOTA_USER_REQUEST_EXCEEDED,
                    msg,
                    ex
            );
        }
        return new BusinessException(
                isToken ? ExtAiResultCode.AI_QUOTA_TENANT_TOKEN_EXCEEDED : ExtAiResultCode.AI_QUOTA_TENANT_REQUEST_EXCEEDED,
                msg,
                ex
        );
    }

    private static void applyPolicyFields(
            ExtAiQuotaPolicy target,
            AiQuotaScopeType scopeType,
            AiQuotaPolicyUpsertRequest request
    ) {
        target.setDailyRequestLimit(request.getDailyRequestLimit());
        target.setDailyTokenLimit(request.getDailyTokenLimit());
        target.setMonthlyRequestLimit(request.getMonthlyRequestLimit());
        target.setMonthlyTokenLimit(request.getMonthlyTokenLimit());
        if (scopeType == AiQuotaScopeType.TENANT_DEFAULT) {
            target.setUserDefaultDailyRequestLimit(request.getUserDefaultDailyRequestLimit());
            target.setUserDefaultDailyTokenLimit(request.getUserDefaultDailyTokenLimit());
            target.setUserDefaultMonthlyRequestLimit(request.getUserDefaultMonthlyRequestLimit());
            target.setUserDefaultMonthlyTokenLimit(request.getUserDefaultMonthlyTokenLimit());
        } else {
            target.setUserDefaultDailyRequestLimit(null);
            target.setUserDefaultDailyTokenLimit(null);
            target.setUserDefaultMonthlyRequestLimit(null);
            target.setUserDefaultMonthlyTokenLimit(null);
        }
        target.setStatus(request.getStatus() != null ? request.getStatus() : 0);
        target.setRemark(AiContextSupport.trimToNull(request.getRemark()));
    }

    private static AiQuotaScopeType parseScopeTypeStrict(String raw) {
        String trimmed = AiContextSupport.trimToNull(raw);
        if (trimmed == null) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "策略作用域不能为空");
        }
        String upper = trimmed.toUpperCase(Locale.ROOT);
        for (AiQuotaScopeType type : AiQuotaScopeType.values()) {
            if (type.name().equals(upper)) {
                return type;
            }
        }
        throw new BusinessException(CommonResultCode.BAD_REQUEST, "不支持的策略作用域: " + raw + "，仅允许 TENANT_DEFAULT / USER_OVERRIDE");
    }

    private static Long normalizeTargetUserId(AiQuotaScopeType scopeType, Long targetUserId) {
        if (scopeType == AiQuotaScopeType.TENANT_DEFAULT) {
            return 0L;
        }
        if (targetUserId == null || targetUserId <= 0L) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "USER_OVERRIDE 策略必须指定合法的目标用户主键");
        }
        return targetUserId;
    }

    private Map<Long, String> resolveModelNames(List<ExtAiQuotaPolicy> rows) {
        Map<Long, String> names = new HashMap<>();
        for (ExtAiQuotaPolicy row : rows) {
            Long mid = row.getModelId();
            if (mid != null && mid > 0L && !names.containsKey(mid)) {
                ExtAiModel model = modelMapper.selectActiveByIdWithoutTenant(mid);
                names.put(mid, model != null ? model.getModelName() : String.valueOf(mid));
            }
        }
        return names;
    }

    private static AiQuotaPolicyVO toPolicyVO(ExtAiQuotaPolicy entity, Map<Long, String> modelNames) {
        Long mid = entity.getModelId() != null ? entity.getModelId() : 0L;
        String modelName = mid > 0L ? modelNames.getOrDefault(mid, String.valueOf(mid)) : "全部模型汇总";
        return AiQuotaPolicyVO.builder()
                .id(entity.getId())
                .tenantId(entity.getTenantId())
                .scopeType(entity.getScopeType())
                .targetUserId(entity.getTargetUserId())
                .modelId(mid)
                .modelName(modelName)
                .dailyRequestLimit(entity.getDailyRequestLimit())
                .dailyTokenLimit(entity.getDailyTokenLimit())
                .monthlyRequestLimit(entity.getMonthlyRequestLimit())
                .monthlyTokenLimit(entity.getMonthlyTokenLimit())
                .userDefaultDailyRequestLimit(entity.getUserDefaultDailyRequestLimit())
                .userDefaultDailyTokenLimit(entity.getUserDefaultDailyTokenLimit())
                .userDefaultMonthlyRequestLimit(entity.getUserDefaultMonthlyRequestLimit())
                .userDefaultMonthlyTokenLimit(entity.getUserDefaultMonthlyTokenLimit())
                .status(entity.getStatus())
                .remark(entity.getRemark())
                .updateTime(entity.getUpdateTime())
                .build();
    }
}
