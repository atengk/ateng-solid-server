package io.github.atengk.solid.ext.open.platform.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.mybatisplus.util.PageUtil;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.ext.open.platform.entity.ExtOpenApp;
import io.github.atengk.solid.ext.open.platform.entity.ExtOpenWebhook;
import io.github.atengk.solid.ext.open.platform.enums.ExtOpenPlatformResultCode;
import io.github.atengk.solid.ext.open.platform.mapper.ExtOpenAppMapper;
import io.github.atengk.solid.ext.open.platform.mapper.ExtOpenWebhookMapper;
import io.github.atengk.solid.ext.open.platform.properties.SolidExtOpenPlatformProperties;
import io.github.atengk.solid.ext.open.platform.request.OpenAppCreateRequest;
import io.github.atengk.solid.ext.open.platform.request.OpenAppPageQuery;
import io.github.atengk.solid.ext.open.platform.request.OpenAppStatusRequest;
import io.github.atengk.solid.ext.open.platform.request.OpenAppUpdateRequest;
import io.github.atengk.solid.ext.open.platform.request.SecretRotateRequest;
import io.github.atengk.solid.ext.open.platform.support.OpenPlatformCacheService;
import io.github.atengk.solid.ext.open.platform.support.OpenPlatformContextSupport;
import io.github.atengk.solid.ext.open.platform.support.OpenPlatformNonceRateLimitSupport;
import io.github.atengk.solid.ext.open.platform.support.OpenPlatformScopeRegistry;
import io.github.atengk.solid.ext.open.platform.support.OpenPlatformSecretSupport;
import io.github.atengk.solid.ext.open.platform.vo.OpenAppSecretCreatedVO;
import io.github.atengk.solid.ext.open.platform.vo.OpenAppVO;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

/**
 * 开放平台入站应用管理服务，提供应用 CRUD、双密钥平滑轮换与吊销、软删解绑 Webhook 及集群热缓存驱逐（零 Servlet 依赖）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
public class OpenAppManageService {

    private final ExtOpenAppMapper extOpenAppMapper;
    private final ExtOpenWebhookMapper extOpenWebhookMapper;
    private final OpenPlatformScopeRegistry scopeRegistry;
    private final OpenPlatformCacheService cacheService;
    private final SolidExtOpenPlatformProperties properties;
    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;
    private final OpenPlatformNonceRateLimitSupport nonceRateLimitSupport;

    public OpenAppManageService(
            ExtOpenAppMapper extOpenAppMapper,
            ExtOpenWebhookMapper extOpenWebhookMapper,
            OpenPlatformScopeRegistry scopeRegistry,
            OpenPlatformCacheService cacheService,
            SolidExtOpenPlatformProperties properties,
            ObjectProvider<SolidTenantProperties> tenantPropertiesProvider
    ) {
        this(
                extOpenAppMapper,
                extOpenWebhookMapper,
                scopeRegistry,
                cacheService,
                properties,
                tenantPropertiesProvider,
                null
        );
    }

    public OpenAppManageService(
            ExtOpenAppMapper extOpenAppMapper,
            ExtOpenWebhookMapper extOpenWebhookMapper,
            OpenPlatformScopeRegistry scopeRegistry,
            OpenPlatformCacheService cacheService,
            SolidExtOpenPlatformProperties properties,
            ObjectProvider<SolidTenantProperties> tenantPropertiesProvider,
            OpenPlatformNonceRateLimitSupport nonceRateLimitSupport
    ) {
        this.extOpenAppMapper = extOpenAppMapper;
        this.extOpenWebhookMapper = extOpenWebhookMapper;
        this.scopeRegistry = scopeRegistry;
        this.cacheService = cacheService;
        this.properties = properties;
        this.tenantPropertiesProvider = tenantPropertiesProvider;
        this.nonceRateLimitSupport = nonceRateLimitSupport;
    }

    /**
     * 分页检索当前工作租户下的开放应用（返回永久脱敏摘要，绝不含明文密钥）。
     *
     * @param query 分页与筛选参数
     * @return 脱敏应用分页结果
     */
    public PageResult<OpenAppVO> pageApps(OpenAppPageQuery query) {
        Long tenantId = requireTenantId();
        OpenAppPageQuery safeQuery = query != null ? query : new OpenAppPageQuery();
        Page<ExtOpenApp> pageRequest = PageUtil.toPage(
                safeQuery, ExtOpenApp.class, true, OpenPlatformContextSupport.DEFAULT_MAX_PAGE_SIZE
        );

        LambdaQueryWrapper<ExtOpenApp> wrapper = Wrappers.<ExtOpenApp>lambdaQuery()
                .eq(ExtOpenApp::getTenantId, tenantId)
                .eq(safeQuery.getStatus() != null, ExtOpenApp::getStatus, safeQuery.getStatus());
        OpenPlatformContextSupport.applyContainsLike(wrapper, ExtOpenApp::getAppName, safeQuery.getAppName());
        OpenPlatformContextSupport.applyContainsLike(wrapper, ExtOpenApp::getAppKey, safeQuery.getAppKey());
        if (CollectionUtils.isEmpty(pageRequest.orders())) {
            wrapper.orderByDesc(ExtOpenApp::getCreateTime).orderByDesc(ExtOpenApp::getId);
        }

        Page<ExtOpenApp> page = TenantContextHolder.runWithTenant(
                tenantId,
                () -> extOpenAppMapper.selectPage(pageRequest, wrapper)
        );
        return OpenPlatformContextSupport.toPageResult(page, OpenAppManageService::toVO);
    }

    /**
     * 查询当前工作租户下的单个开放应用脱敏详情。
     *
     * @param id 应用主键
     * @return 脱敏应用详情视图
     */
    public OpenAppVO getAppDetail(Long id) {
        Long tenantId = requireTenantId();
        return toVO(requireAppInTenant(tenantId, id));
    }

    /**
     * 创建开放平台入站应用并签发高熵 {@code ak_}/{@code sk_} 凭据（仅本次响应返回明文密钥）。
     *
     * @param request 新增应用请求参数
     * @return 含一次性明文密钥的响应视图
     */
    @Transactional(rollbackFor = Exception.class)
    public OpenAppSecretCreatedVO createApp(OpenAppCreateRequest request) {
        Long tenantId = requireTenantId();
        List<String> validScopes = scopeRegistry.validateScopes(request.getScopes());
        String normalizedWhitelist = OpenPlatformSecretSupport.validateAndNormalizeIpWhitelist(
                request.getIpWhitelist()
        );
        String appName = requireNonBlankName(request.getAppName());
        String rawSecret = OpenPlatformSecretSupport.generateAppSecret();
        String appKey = generateUniqueAppKey();

        ExtOpenApp entity = new ExtOpenApp();
        entity.setTenantId(tenantId);
        entity.setAppName(appName);
        entity.setAppKey(appKey);
        entity.setAppSecret(rawSecret);
        entity.setSignAlgorithm(OpenPlatformSecretSupport.SIGN_ALGORITHM_HMAC_SHA256);
        entity.setScopesJson(OpenPlatformContextSupport.toJsonString(validScopes));
        entity.setIpWhitelist(normalizedWhitelist);
        entity.setRateLimitPerMinute(request.getRateLimitPerMinute());
        entity.setStatus(CommonStatusEnum.NORMAL.getCode());
        entity.setExpireTime(request.getExpireTime());
        entity.setRemark(OpenPlatformContextSupport.trimToNull(request.getRemark()));
        entity.setVersion(0);

        TenantContextHolder.runWithTenant(tenantId, () -> extOpenAppMapper.insert(entity));
        cacheService.evictAppAfterCommit(appKey);

        return OpenAppSecretCreatedVO.builder()
                .id(entity.getId())
                .appName(entity.getAppName())
                .appKey(entity.getAppKey())
                .appSecret(rawSecret)
                .secondarySecretExpireTime(null)
                .createTime(entity.getCreateTime() != null ? entity.getCreateTime() : LocalDateTime.now())
                .build();
    }

    /**
     * 编辑当前租户下开放应用基础配置（不可修改 {@code appKey}），提交后驱逐集群热点缓存。
     *
     * @param id      应用主键
     * @param request 编辑请求参数
     */
    @Transactional(rollbackFor = Exception.class)
    public void updateApp(Long id, OpenAppUpdateRequest request) {
        Long tenantId = requireTenantId();
        ExtOpenApp existing = requireAppInTenant(tenantId, id);
        Integer previousRateLimit = existing.getRateLimitPerMinute();
        List<String> validScopes = scopeRegistry.validateScopes(request.getScopes());
        String normalizedWhitelist = OpenPlatformSecretSupport.validateAndNormalizeIpWhitelist(
                request.getIpWhitelist()
        );

        existing.setAppName(requireNonBlankName(request.getAppName()));
        existing.setScopesJson(OpenPlatformContextSupport.toJsonString(validScopes));
        existing.setIpWhitelist(normalizedWhitelist);
        existing.setRateLimitPerMinute(request.getRateLimitPerMinute());
        existing.setExpireTime(request.getExpireTime());
        existing.setRemark(OpenPlatformContextSupport.trimToNull(request.getRemark()));

        int affected = TenantContextHolder.runWithTenant(tenantId, () -> extOpenAppMapper.updateById(existing));
        if (affected != 1) {
            throw new BusinessException(ExtOpenPlatformResultCode.OPEN_CONFIG_PARAM_INVALID, "应用数据并发变更，请刷新重试");
        }
        cacheService.evictAppAfterCommit(existing.getAppKey());
        if (nonceRateLimitSupport != null && !Objects.equals(previousRateLimit, request.getRateLimitPerMinute())) {
            nonceRateLimitSupport.resetRateLimitAfterCommit(existing.getAppKey());
        }
    }

    /**
     * 切换当前租户下开放应用启停状态（0 正常 / 1 停用），立即驱逐缓存，不影响关联出站 Webhook 订阅。
     *
     * @param id      应用主键
     * @param request 状态切换请求
     */
    @Transactional(rollbackFor = Exception.class)
    public void updateStatus(Long id, OpenAppStatusRequest request) {
        Long tenantId = requireTenantId();
        Integer targetStatus = request != null ? request.getStatus() : null;
        if (!Objects.equals(targetStatus, CommonStatusEnum.NORMAL.getCode())
                && !Objects.equals(targetStatus, CommonStatusEnum.DISABLED.getCode())) {
            throw new BusinessException(
                    ExtOpenPlatformResultCode.OPEN_CONFIG_PARAM_INVALID,
                    "应用状态仅支持 0（正常）或 1（停用）"
            );
        }
        ExtOpenApp existing = requireAppInTenant(tenantId, id);
        existing.setStatus(targetStatus);
        int affected = TenantContextHolder.runWithTenant(tenantId, () -> extOpenAppMapper.updateById(existing));
        if (affected != 1) {
            throw new BusinessException(ExtOpenPlatformResultCode.OPEN_CONFIG_PARAM_INVALID, "应用状态更新失败，请刷新重试");
        }
        cacheService.evictAppAfterCommit(existing.getAppKey());
    }

    /**
     * 逻辑删除当前租户下的开放应用，同事务自动解绑弱关联 Webhook 的 {@code app_id} 并驱逐集群缓存。
     *
     * @param id 应用主键
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteApp(Long id) {
        Long tenantId = requireTenantId();
        ExtOpenApp existing = requireAppInTenant(tenantId, id);

        // 1. 弱关联解绑：保留已存在的出站 Webhook 订阅，仅将 app_id 置空
        TenantContextHolder.runWithTenant(tenantId, () -> extOpenWebhookMapper.update(
                null,
                Wrappers.<ExtOpenWebhook>lambdaUpdate()
                        .set(ExtOpenWebhook::getAppId, null)
                        .eq(ExtOpenWebhook::getTenantId, tenantId)
                        .eq(ExtOpenWebhook::getAppId, existing.getId())
        ));

        // 2. 逻辑删除开放应用并驱动集群热驱逐
        int affected = TenantContextHolder.runWithTenant(tenantId, () -> extOpenAppMapper.deleteById(existing.getId()));
        if (affected != 1) {
            throw new BusinessException(ExtOpenPlatformResultCode.OPEN_APP_NOT_FOUND);
        }
        cacheService.evictAppAfterCommit(existing.getAppKey());
        cacheService.evictWebhooksByTenantAfterCommit(tenantId);
        if (nonceRateLimitSupport != null) {
            nonceRateLimitSupport.resetRateLimitAfterCommit(existing.getAppKey());
        }
    }

    /**
     * 执行双密钥平滑轮换：可选保留 0/1/6/24/72 小时宽限期副密钥，仅本次返回新明文 {@code appSecret}。
     *
     * @param id      应用主键
     * @param request 轮换参数（宽限小时数可空，默认取配置值）
     * @return 含新一次性明文主密钥与副密钥失效时间的响应视图
     */
    @Transactional(rollbackFor = Exception.class)
    public OpenAppSecretCreatedVO rotateSecret(Long id, SecretRotateRequest request) {
        Long tenantId = requireTenantId();
        ExtOpenApp existing = requireAppInTenant(tenantId, id);
        int graceHours = OpenPlatformSecretSupport.resolveGracePeriodHours(
                request != null ? request.getGracePeriodHours() : null,
                properties.getDefaultGracePeriodHours()
        );

        LocalDateTime now = LocalDateTime.now();
        String newSecret = OpenPlatformSecretSupport.generateAppSecret();
        LocalDateTime secondaryExpireTime = graceHours > 0 ? now.plusHours(graceHours) : null;

        if (graceHours > 0) {
            existing.setSecondarySecret(existing.getAppSecret());
            existing.setSecondarySecretExpireTime(secondaryExpireTime);
        } else {
            existing.setSecondarySecret(null);
            existing.setSecondarySecretExpireTime(null);
        }
        existing.setAppSecret(newSecret);

        int affected = TenantContextHolder.runWithTenant(tenantId, () -> extOpenAppMapper.updateById(existing));
        if (affected != 1) {
            throw new BusinessException(ExtOpenPlatformResultCode.OPEN_CONFIG_PARAM_INVALID, "密钥轮换并发冲突，请刷新重试");
        }
        cacheService.evictAppAfterCommit(existing.getAppKey());

        return OpenAppSecretCreatedVO.builder()
                .id(existing.getId())
                .appName(existing.getAppName())
                .appKey(existing.getAppKey())
                .appSecret(newSecret)
                .secondarySecretExpireTime(secondaryExpireTime)
                .createTime(now)
                .build();
    }

    /**
     * 立即吊销正在宽限期内的副密钥并驱逐集群缓存，吊销后使用旧副密钥发起的请求即刻拒绝。
     *
     * @param id 应用主键
     */
    @Transactional(rollbackFor = Exception.class)
    public void revokeSecondarySecret(Long id) {
        Long tenantId = requireTenantId();
        ExtOpenApp existing = requireAppInTenant(tenantId, id);
        existing.setSecondarySecret(null);
        existing.setSecondarySecretExpireTime(null);
        int affected = TenantContextHolder.runWithTenant(tenantId, () -> extOpenAppMapper.updateById(existing));
        if (affected != 1) {
            throw new BusinessException(ExtOpenPlatformResultCode.OPEN_CONFIG_PARAM_INVALID, "吊销副密钥并发冲突，请刷新重试");
        }
        cacheService.evictAppAfterCommit(existing.getAppKey());
    }

    /**
     * 将持久层应用实体映射为永久脱敏的管理台视图对象。
     *
     * @param entity 开放应用实体
     * @return 脱敏应用视图
     */
    public static OpenAppVO toVO(ExtOpenApp entity) {
        if (entity == null) {
            return null;
        }
        LocalDateTime secondaryExpire = entity.getSecondarySecretExpireTime();
        boolean hasSecondary = StringUtils.hasText(entity.getSecondarySecret())
                && (secondaryExpire == null || secondaryExpire.isAfter(LocalDateTime.now()));
        return OpenAppVO.builder()
                .id(entity.getId())
                .tenantId(entity.getTenantId())
                .appName(entity.getAppName())
                .appKey(entity.getAppKey())
                .secretMasked(OpenPlatformSecretSupport.maskSecret(entity.getAppSecret()))
                .hasSecondarySecret(hasSecondary)
                .secondarySecretExpireTime(hasSecondary ? secondaryExpire : null)
                .signAlgorithm(entity.getSignAlgorithm())
                .scopes(OpenPlatformContextSupport.parseStringListJson(entity.getScopesJson()))
                .ipWhitelist(entity.getIpWhitelist())
                .rateLimitPerMinute(entity.getRateLimitPerMinute())
                .status(entity.getStatus())
                .expireTime(entity.getExpireTime())
                .lastCallTime(entity.getLastCallTime())
                .remark(entity.getRemark())
                .createBy(entity.getCreateBy())
                .createTime(entity.getCreateTime())
                .updateTime(entity.getUpdateTime())
                .build();
    }

    private Long requireTenantId() {
        return OpenPlatformContextSupport.requireEffectiveTenantId(tenantPropertiesProvider.getIfAvailable());
    }

    private ExtOpenApp requireAppInTenant(Long tenantId, Long id) {
        if (id == null || id <= 0L) {
            throw new BusinessException(ExtOpenPlatformResultCode.OPEN_APP_NOT_FOUND);
        }
        ExtOpenApp entity = TenantContextHolder.runWithTenant(tenantId, () -> extOpenAppMapper.selectOne(
                Wrappers.<ExtOpenApp>lambdaQuery()
                        .eq(ExtOpenApp::getTenantId, tenantId)
                        .eq(ExtOpenApp::getId, id)
        ));
        if (entity == null) {
            throw new BusinessException(ExtOpenPlatformResultCode.OPEN_APP_NOT_FOUND);
        }
        return entity;
    }

    private String generateUniqueAppKey() {
        for (int attempt = 0; attempt < 5; attempt++) {
            String candidate = OpenPlatformSecretSupport.generateAppKey();
            ExtOpenApp conflict = TenantContextHolder.runWithoutTenant(() -> extOpenAppMapper.selectOne(
                    Wrappers.<ExtOpenApp>lambdaQuery()
                            .select(ExtOpenApp::getId)
                            .eq(ExtOpenApp::getAppKey, candidate)
                            .last("LIMIT 1")
            ));
            if (conflict == null) {
                return candidate;
            }
        }
        throw new BusinessException(ExtOpenPlatformResultCode.OPEN_CONFIG_PARAM_INVALID, "生成唯一 AppKey 失败，请重试");
    }

    private static String requireNonBlankName(String appName) {
        String trimmed = OpenPlatformContextSupport.trimToNull(appName);
        if (trimmed == null) {
            throw new BusinessException(ExtOpenPlatformResultCode.OPEN_CONFIG_PARAM_INVALID, "应用名称不能为空");
        }
        return trimmed;
    }
}
