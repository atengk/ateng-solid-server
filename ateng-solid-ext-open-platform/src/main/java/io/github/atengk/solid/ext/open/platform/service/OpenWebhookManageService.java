package io.github.atengk.solid.ext.open.platform.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.mybatisplus.util.PageUtil;
import io.github.atengk.boot.webhook.template.WebhookTemplate;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.ext.open.platform.entity.ExtOpenApp;
import io.github.atengk.solid.ext.open.platform.entity.ExtOpenWebhook;
import io.github.atengk.solid.ext.open.platform.enums.ExtOpenPlatformResultCode;
import io.github.atengk.solid.ext.open.platform.enums.OpenWebhookStatusEnum;
import io.github.atengk.solid.ext.open.platform.mapper.ExtOpenAppMapper;
import io.github.atengk.solid.ext.open.platform.mapper.ExtOpenWebhookMapper;
import io.github.atengk.solid.ext.open.platform.properties.SolidExtOpenPlatformProperties;
import io.github.atengk.solid.ext.open.platform.request.OpenWebhookCreateRequest;
import io.github.atengk.solid.ext.open.platform.request.OpenWebhookPageQuery;
import io.github.atengk.solid.ext.open.platform.request.OpenWebhookStatusRequest;
import io.github.atengk.solid.ext.open.platform.request.OpenWebhookUpdateRequest;
import io.github.atengk.solid.ext.open.platform.request.SecretRotateRequest;
import io.github.atengk.solid.ext.open.platform.support.OpenPlatformCacheService;
import io.github.atengk.solid.ext.open.platform.support.OpenPlatformContextSupport;
import io.github.atengk.solid.ext.open.platform.support.OpenPlatformScopeRegistry;
import io.github.atengk.solid.ext.open.platform.support.OpenPlatformSecretSupport;
import io.github.atengk.solid.ext.open.platform.support.OpenWebhookSupport;
import io.github.atengk.solid.ext.open.platform.vo.OpenWebhookSecretCreatedVO;
import io.github.atengk.solid.ext.open.platform.vo.OpenWebhookTestResultVO;
import io.github.atengk.solid.ext.open.platform.vo.OpenWebhookVO;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 开放平台出站 Webhook 订阅端点治理服务，提供 CRUD、弱关联校验、SSRF 预检、双密钥平滑轮换与吊销、
 * 测试推送与手动重置熔断（零 Servlet 依赖）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@RequiredArgsConstructor
public class OpenWebhookManageService {

    private final ExtOpenWebhookMapper extOpenWebhookMapper;
    private final ExtOpenAppMapper extOpenAppMapper;
    private final OpenPlatformScopeRegistry scopeRegistry;
    private final OpenPlatformCacheService cacheService;
    private final WebhookTemplate webhookTemplate;
    private final OpenWebhookDeliveryService deliveryService;
    private final SolidExtOpenPlatformProperties properties;
    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;

    /**
     * 分页查询当前工作租户下的出站 Webhook 订阅端点（含关联应用名称与永久脱敏密钥）。
     *
     * @param query 分页与筛选参数
     * @return 脱敏订阅分页结果
     */
    public PageResult<OpenWebhookVO> pageWebhooks(OpenWebhookPageQuery query) {
        Long tenantId = requireTenantId();
        OpenWebhookPageQuery safeQuery = query != null ? query : new OpenWebhookPageQuery();
        Page<ExtOpenWebhook> pageRequest = PageUtil.toPage(
                safeQuery, ExtOpenWebhook.class, true, OpenPlatformContextSupport.DEFAULT_MAX_PAGE_SIZE
        );
        String statusFilter = OpenPlatformContextSupport.trimUpperToNull(safeQuery.getStatus());

        LambdaQueryWrapper<ExtOpenWebhook> wrapper = Wrappers.<ExtOpenWebhook>lambdaQuery()
                .eq(ExtOpenWebhook::getTenantId, tenantId)
                .eq(safeQuery.getAppId() != null, ExtOpenWebhook::getAppId, safeQuery.getAppId())
                .eq(statusFilter != null, ExtOpenWebhook::getStatus, statusFilter);
        OpenPlatformContextSupport.applyContainsLike(wrapper, ExtOpenWebhook::getWebhookName, safeQuery.getWebhookName());
        if (CollectionUtils.isEmpty(pageRequest.orders())) {
            wrapper.orderByDesc(ExtOpenWebhook::getCreateTime).orderByDesc(ExtOpenWebhook::getId);
        }

        Page<ExtOpenWebhook> page = TenantContextHolder.runWithTenant(
                tenantId,
                () -> extOpenWebhookMapper.selectPage(pageRequest, wrapper)
        );
        List<ExtOpenWebhook> records = page != null ? page.getRecords() : Collections.emptyList();
        Map<Long, String> appNameMap = batchLoadAppNames(tenantId, records);
        return OpenPlatformContextSupport.toPageResult(page, entity -> toVO(entity, appNameMap.get(entity.getAppId())));
    }

    /**
     * 查询当前工作租户下的单个出站 Webhook 订阅详情（绝不含签名密钥明文）。
     *
     * @param id 订阅端点主键
     * @return 脱敏订阅详情视图
     */
    public OpenWebhookVO getWebhookDetail(Long id) {
        Long tenantId = requireTenantId();
        ExtOpenWebhook entity = requireWebhookInTenant(tenantId, id);
        Map<Long, String> appNameMap = batchLoadAppNames(tenantId, List.of(entity));
        return toVO(entity, appNameMap.get(entity.getAppId()));
    }

    /**
     * 新增出站 Webhook 订阅端点，校验可选弱关联应用、目标 URL（SSRF 预检）、事件列表与自定义头，
     * 并一次性返回签发的明文 {@code whsec_} 主密钥。
     *
     * @param request 新增订阅请求参数
     * @return 含一次性明文密钥的响应视图
     */
    @Transactional(rollbackFor = Exception.class)
    public OpenWebhookSecretCreatedVO createWebhook(OpenWebhookCreateRequest request) {
        Long tenantId = requireTenantId();
        String webhookName = requireNonBlankName(request.getWebhookName());
        Long appId = validateOptionalAppIdInTenant(tenantId, request.getAppId());
        List<String> validEvents = scopeRegistry.validateEventTypes(request.getSubscribedEvents());
        Map<String, String> validatedHeaders = OpenWebhookSupport.validateAndNormalizeCustomHeaders(request.getCustomHeaders());
        String customHeadersJson = OpenWebhookSupport.serializeValidatedCustomHeaders(validatedHeaders);
        int timeoutMs = OpenWebhookSupport.validateTimeoutMs(request.getTimeoutMs());
        int maxRetries = OpenWebhookSupport.validateMaxRetries(
                request.getMaxRetries(), properties.getWebhook().getMaxRetries()
        );
        String rawSecret = webhookTemplate.generateSecret();
        String targetUrl = OpenWebhookSupport.validateEndpointWithTemplate(
                webhookTemplate, request.getTargetUrl(), rawSecret, validatedHeaders, timeoutMs
        );

        ExtOpenWebhook entity = new ExtOpenWebhook();
        entity.setTenantId(tenantId);
        entity.setAppId(appId);
        entity.setWebhookName(webhookName);
        entity.setTargetUrl(targetUrl);
        entity.setWebhookSecret(rawSecret);
        entity.setSubscribedEventsJson(OpenPlatformContextSupport.toJsonString(validEvents));
        entity.setCustomHeadersJson(customHeadersJson);
        entity.setTimeoutMs(timeoutMs);
        entity.setMaxRetries(maxRetries);
        entity.setStatus(OpenWebhookStatusEnum.ACTIVE.getCode());
        entity.setConsecutiveFailures(0);
        entity.setSkippedCount(0L);
        entity.setRemark(OpenPlatformContextSupport.trimToNull(request.getRemark()));

        TenantContextHolder.runWithTenant(tenantId, () -> extOpenWebhookMapper.insert(entity));
        cacheService.evictWebhooksByTenantAfterCommit(tenantId);

        return OpenWebhookSecretCreatedVO.builder()
                .id(entity.getId())
                .webhookName(entity.getWebhookName())
                .webhookSecret(rawSecret)
                .secondarySecretExpireTime(null)
                .createTime(entity.getCreateTime() != null ? entity.getCreateTime() : LocalDateTime.now())
                .build();
    }

    /**
     * 编辑当前工作租户下的出站 Webhook 订阅端点并同步执行 URL SSRF 预检，提交后驱逐集群缓存。
     *
     * @param id      订阅端点主键
     * @param request 编辑请求参数
     */
    @Transactional(rollbackFor = Exception.class)
    public void updateWebhook(Long id, OpenWebhookUpdateRequest request) {
        Long tenantId = requireTenantId();
        ExtOpenWebhook existing = requireWebhookInTenant(tenantId, id);
        String webhookName = requireNonBlankName(request.getWebhookName());
        Long appId = validateOptionalAppIdInTenant(tenantId, request.getAppId());
        List<String> validEvents = scopeRegistry.validateEventTypes(request.getSubscribedEvents());
        Map<String, String> validatedHeaders = OpenWebhookSupport.validateAndNormalizeCustomHeaders(request.getCustomHeaders());
        String customHeadersJson = OpenWebhookSupport.serializeValidatedCustomHeaders(validatedHeaders);
        int timeoutMs = OpenWebhookSupport.validateTimeoutMs(request.getTimeoutMs());
        int maxRetries = OpenWebhookSupport.validateMaxRetries(
                request.getMaxRetries(), properties.getWebhook().getMaxRetries()
        );
        String sampleSecret = StringUtils.hasText(existing.getWebhookSecret())
                ? existing.getWebhookSecret()
                : webhookTemplate.generateSecret();
        String targetUrl = OpenWebhookSupport.validateEndpointWithTemplate(
                webhookTemplate, request.getTargetUrl(), sampleSecret, validatedHeaders, timeoutMs
        );

        existing.setAppId(appId);
        existing.setWebhookName(webhookName);
        existing.setTargetUrl(targetUrl);
        existing.setSubscribedEventsJson(OpenPlatformContextSupport.toJsonString(validEvents));
        existing.setCustomHeadersJson(customHeadersJson);
        existing.setTimeoutMs(timeoutMs);
        existing.setMaxRetries(maxRetries);
        existing.setRemark(OpenPlatformContextSupport.trimToNull(request.getRemark()));

        int affected = TenantContextHolder.runWithTenant(tenantId, () -> extOpenWebhookMapper.updateById(existing));
        if (affected != 1) {
            throw new BusinessException(ExtOpenPlatformResultCode.OPEN_CONFIG_PARAM_INVALID, "Webhook 订阅更新失败，请刷新重试");
        }
        cacheService.evictWebhooksByTenantAfterCommit(tenantId);
    }

    /**
     * 人工切换订阅端点启停状态（仅允许 {@code ACTIVE} / {@code DISABLED}；
     * 处于 {@code CIRCUIT_OPEN} 熔断态时禁止直接置为 {@code ACTIVE}，须通过 {@code reset-circuit} 复位）。
     *
     * @param id      订阅端点主键
     * @param request 目标状态请求
     */
    @Transactional(rollbackFor = Exception.class)
    public void updateStatus(Long id, OpenWebhookStatusRequest request) {
        Long tenantId = requireTenantId();
        String targetStatus = request != null
                ? OpenPlatformContextSupport.trimUpperToNull(request.getStatus())
                : null;
        if (!OpenWebhookStatusEnum.ACTIVE.getCode().equals(targetStatus)
                && !OpenWebhookStatusEnum.DISABLED.getCode().equals(targetStatus)) {
            throw new BusinessException(
                    ExtOpenPlatformResultCode.OPEN_CONFIG_PARAM_INVALID,
                    "Webhook 状态仅支持切换为 ACTIVE 或 DISABLED"
            );
        }
        ExtOpenWebhook existing = requireWebhookInTenant(tenantId, id);
        String currentStatus = OpenPlatformContextSupport.trimUpperToNull(existing.getStatus());
        if (OpenWebhookStatusEnum.CIRCUIT_OPEN.getCode().equals(currentStatus)
                && OpenWebhookStatusEnum.ACTIVE.getCode().equals(targetStatus)) {
            throw new BusinessException(ExtOpenPlatformResultCode.OPEN_WEBHOOK_CIRCUIT_OPEN);
        }
        existing.setStatus(targetStatus);
        int affected = TenantContextHolder.runWithTenant(tenantId, () -> extOpenWebhookMapper.updateById(existing));
        if (affected != 1) {
            throw new BusinessException(ExtOpenPlatformResultCode.OPEN_CONFIG_PARAM_INVALID, "Webhook 状态更新失败，请刷新重试");
        }
        cacheService.evictWebhooksByTenantAfterCommit(tenantId);
    }

    /**
     * 逻辑删除当前工作租户下的出站 Webhook 订阅端点并驱逐集群缓存。
     *
     * @param id 订阅端点主键
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteWebhook(Long id) {
        Long tenantId = requireTenantId();
        ExtOpenWebhook existing = requireWebhookInTenant(tenantId, id);
        int affected = TenantContextHolder.runWithTenant(tenantId, () -> extOpenWebhookMapper.deleteById(existing.getId()));
        if (affected != 1) {
            throw new BusinessException(ExtOpenPlatformResultCode.OPEN_WEBHOOK_NOT_FOUND);
        }
        cacheService.evictWebhooksByTenantAfterCommit(tenantId);
    }

    /**
     * 执行 Webhook 双密钥平滑轮换（支持 0/1/6/24/72h 宽限期），仅本次返回新 {@code whsec_} 明文。
     *
     * @param id      订阅端点主键
     * @param request 轮换请求参数（可空）
     * @return 新一次性明文主密钥视图
     */
    @Transactional(rollbackFor = Exception.class)
    public OpenWebhookSecretCreatedVO rotateSecret(Long id, SecretRotateRequest request) {
        Long tenantId = requireTenantId();
        ExtOpenWebhook existing = requireWebhookInTenant(tenantId, id);
        int graceHours = OpenPlatformSecretSupport.resolveGracePeriodHours(
                request != null ? request.getGracePeriodHours() : null,
                properties.getDefaultGracePeriodHours()
        );

        LocalDateTime now = LocalDateTime.now();
        String newSecret = webhookTemplate.generateSecret();
        LocalDateTime secondaryExpireTime = graceHours > 0 ? now.plusHours(graceHours) : null;

        if (graceHours > 0) {
            existing.setSecondarySecret(existing.getWebhookSecret());
            existing.setSecondarySecretExpireTime(secondaryExpireTime);
        } else {
            existing.setSecondarySecret(null);
            existing.setSecondarySecretExpireTime(null);
        }
        existing.setWebhookSecret(newSecret);

        int affected = TenantContextHolder.runWithTenant(tenantId, () -> extOpenWebhookMapper.updateById(existing));
        if (affected != 1) {
            throw new BusinessException(ExtOpenPlatformResultCode.OPEN_CONFIG_PARAM_INVALID, "Webhook 密钥轮换并发冲突，请刷新重试");
        }
        cacheService.evictWebhooksByTenantAfterCommit(tenantId);

        return OpenWebhookSecretCreatedVO.builder()
                .id(existing.getId())
                .webhookName(existing.getWebhookName())
                .webhookSecret(newSecret)
                .secondarySecretExpireTime(secondaryExpireTime)
                .createTime(now)
                .build();
    }

    /**
     * 立即吊销处于宽限期内的 Webhook 副密钥并广播集群缓存驱逐。
     *
     * @param id 订阅端点主键
     */
    @Transactional(rollbackFor = Exception.class)
    public void revokeSecondarySecret(Long id) {
        Long tenantId = requireTenantId();
        ExtOpenWebhook existing = requireWebhookInTenant(tenantId, id);
        existing.setSecondarySecret(null);
        existing.setSecondarySecretExpireTime(null);
        int affected = TenantContextHolder.runWithTenant(tenantId, () -> extOpenWebhookMapper.updateById(existing));
        if (affected != 1) {
            throw new BusinessException(ExtOpenPlatformResultCode.OPEN_CONFIG_PARAM_INVALID, "吊销 Webhook 副密钥失败，请刷新重试");
        }
        cacheService.evictWebhooksByTenantAfterCommit(tenantId);
    }

    /**
     * 触发管理台测试推送（{@code open.ping.test}, {@code is_test = 1}），同步返回真实送达或拦截诊断详情。
     *
     * @param id 订阅端点主键
     * @return {@link OpenWebhookTestResultVO}
     */
    public OpenWebhookTestResultVO testWebhook(Long id) {
        Long tenantId = requireTenantId();
        ExtOpenWebhook existing = requireWebhookInTenant(tenantId, id);
        return deliveryService.executeTestDelivery(existing);
    }

    /**
     * 手动重置处于 {@code CIRCUIT_OPEN} 熔断态的订阅端点，清零连续失败与静默跳过计数并广播集群驱逐。
     *
     * @param id 订阅端点主键
     */
    @Transactional(rollbackFor = Exception.class)
    public void resetCircuit(Long id) {
        Long tenantId = requireTenantId();
        ExtOpenWebhook existing = requireWebhookInTenant(tenantId, id);
        if (!OpenWebhookStatusEnum.CIRCUIT_OPEN.getCode().equals(
                OpenPlatformContextSupport.trimUpperToNull(existing.getStatus()))) {
            throw new BusinessException(
                    ExtOpenPlatformResultCode.OPEN_CONFIG_PARAM_INVALID,
                    "当前 Webhook 订阅未处于熔断状态，无需重置"
            );
        }
        existing.setStatus(OpenWebhookStatusEnum.ACTIVE.getCode());
        existing.setConsecutiveFailures(0);
        existing.setSkippedCount(0L);
        existing.setCircuitOpenedTime(null);
        int affected = TenantContextHolder.runWithTenant(tenantId, () -> extOpenWebhookMapper.updateById(existing));
        if (affected != 1) {
            throw new BusinessException(ExtOpenPlatformResultCode.OPEN_CONFIG_PARAM_INVALID, "重置 Webhook 熔断失败，请刷新重试");
        }
        cacheService.evictWebhooksByTenantAfterCommit(tenantId);
    }

    /**
     * 将订阅端点持久层实体映射为永久脱敏管理台视图。
     *
     * @param entity  订阅端点实体
     * @param appName 关联开放应用名称（可空）
     * @return 脱敏视图对象
     */
    public static OpenWebhookVO toVO(ExtOpenWebhook entity, String appName) {
        if (entity == null) {
            return null;
        }
        LocalDateTime secondaryExpire = entity.getSecondarySecretExpireTime();
        boolean hasSecondary = StringUtils.hasText(entity.getSecondarySecret())
                && (secondaryExpire == null || secondaryExpire.isAfter(LocalDateTime.now()));
        return OpenWebhookVO.builder()
                .id(entity.getId())
                .tenantId(entity.getTenantId())
                .appId(entity.getAppId())
                .appName(appName)
                .webhookName(entity.getWebhookName())
                .targetUrl(entity.getTargetUrl())
                .targetUrlMasked(OpenWebhookSupport.maskTargetUrl(entity.getTargetUrl()))
                .secretMasked(OpenPlatformSecretSupport.maskSecret(entity.getWebhookSecret()))
                .hasSecondarySecret(hasSecondary)
                .secondarySecretExpireTime(hasSecondary ? secondaryExpire : null)
                .subscribedEvents(OpenPlatformContextSupport.parseStringListJson(entity.getSubscribedEventsJson()))
                .customHeaders(OpenWebhookSupport.parseCustomHeadersJson(entity.getCustomHeadersJson()))
                .timeoutMs(entity.getTimeoutMs())
                .maxRetries(entity.getMaxRetries())
                .status(entity.getStatus())
                .consecutiveFailures(entity.getConsecutiveFailures())
                .skippedCount(entity.getSkippedCount())
                .lastSkippedTime(entity.getLastSkippedTime())
                .circuitOpenedTime(entity.getCircuitOpenedTime())
                .lastDeliveryTime(entity.getLastDeliveryTime())
                .remark(entity.getRemark())
                .createBy(entity.getCreateBy())
                .createTime(entity.getCreateTime())
                .updateTime(entity.getUpdateTime())
                .build();
    }

    private Long requireTenantId() {
        return OpenPlatformContextSupport.requireEffectiveTenantId(tenantPropertiesProvider.getIfAvailable());
    }

    private ExtOpenWebhook requireWebhookInTenant(Long tenantId, Long id) {
        if (id == null || id <= 0L) {
            throw new BusinessException(ExtOpenPlatformResultCode.OPEN_WEBHOOK_NOT_FOUND);
        }
        ExtOpenWebhook entity = TenantContextHolder.runWithTenant(tenantId, () -> extOpenWebhookMapper.selectOne(
                Wrappers.<ExtOpenWebhook>lambdaQuery()
                        .eq(ExtOpenWebhook::getTenantId, tenantId)
                        .eq(ExtOpenWebhook::getId, id)
        ));
        if (entity == null) {
            throw new BusinessException(ExtOpenPlatformResultCode.OPEN_WEBHOOK_NOT_FOUND);
        }
        return entity;
    }

    private Long validateOptionalAppIdInTenant(Long tenantId, Long appId) {
        if (appId == null) {
            return null;
        }
        if (appId <= 0L) {
            throw new BusinessException(ExtOpenPlatformResultCode.OPEN_WEBHOOK_APP_BIND_INVALID);
        }
        ExtOpenApp app = TenantContextHolder.runWithTenant(tenantId, () -> extOpenAppMapper.selectOne(
                Wrappers.<ExtOpenApp>lambdaQuery()
                        .select(ExtOpenApp::getId)
                        .eq(ExtOpenApp::getTenantId, tenantId)
                        .eq(ExtOpenApp::getId, appId)
        ));
        if (app == null) {
            throw new BusinessException(ExtOpenPlatformResultCode.OPEN_WEBHOOK_APP_BIND_INVALID);
        }
        return appId;
    }

    private Map<Long, String> batchLoadAppNames(Long tenantId, List<ExtOpenWebhook> webhooks) {
        if (CollectionUtils.isEmpty(webhooks)) {
            return Collections.emptyMap();
        }
        Set<Long> appIds = webhooks.stream()
                .map(ExtOpenWebhook::getAppId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (appIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<ExtOpenApp> apps = TenantContextHolder.runWithTenant(tenantId, () -> extOpenAppMapper.selectList(
                Wrappers.<ExtOpenApp>lambdaQuery()
                        .select(ExtOpenApp::getId, ExtOpenApp::getAppName)
                        .eq(ExtOpenApp::getTenantId, tenantId)
                        .in(ExtOpenApp::getId, appIds)
        ));
        if (CollectionUtils.isEmpty(apps)) {
            return Collections.emptyMap();
        }
        return apps.stream().collect(Collectors.toMap(
                ExtOpenApp::getId,
                ExtOpenApp::getAppName,
                (left, right) -> left
        ));
    }

    private static String requireNonBlankName(String webhookName) {
        String trimmed = OpenPlatformContextSupport.trimToNull(webhookName);
        if (trimmed == null) {
            throw new BusinessException(ExtOpenPlatformResultCode.OPEN_CONFIG_PARAM_INVALID, "Webhook 订阅名称不能为空");
        }
        return trimmed;
    }
}
