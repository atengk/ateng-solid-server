package io.github.atengk.solid.ext.sso.server.storage.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.util.PasswordUtil;
import io.github.atengk.boot.core.util.TransactionUtil;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.ext.sso.server.api.dto.SsoClientRuntimeDTO;
import io.github.atengk.solid.ext.sso.server.api.event.SsoRuntimeSyncEvent;
import io.github.atengk.solid.ext.sso.server.api.properties.SolidExtSsoServerProperties;
import io.github.atengk.solid.ext.sso.server.api.result.ExtSsoServerResultCode;
import io.github.atengk.solid.ext.sso.server.storage.entity.ExtSsoClient;
import io.github.atengk.solid.ext.sso.server.storage.mapper.ExtSsoClientMapper;
import io.github.atengk.solid.ext.sso.server.storage.request.SsoClientCreateRequest;
import io.github.atengk.solid.ext.sso.server.storage.request.SsoClientPageQuery;
import io.github.atengk.solid.ext.sso.server.storage.request.SsoClientUpdateRequest;
import io.github.atengk.solid.ext.sso.server.storage.support.SsoClientValidationSupport;
import io.github.atengk.solid.ext.sso.server.storage.support.SsoRuntimeSyncPublisher;
import io.github.atengk.solid.ext.sso.server.storage.support.SsoStorageAccessSupport;
import io.github.atengk.solid.ext.sso.server.storage.support.SsoStorageAccessSupport.AdminActor;
import io.github.atengk.solid.ext.sso.server.storage.vo.SsoClientSecretOnceVO;
import io.github.atengk.solid.ext.sso.server.storage.vo.SsoClientVO;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * 统一身份源客户端应用治理、主副双密钥宽限轮换与运行时零密钥查询服务。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class SsoClientService {

    private static final int FLAG_OFF = 0;
    private static final int FLAG_ON = 1;

    private final ExtSsoClientMapper clientMapper;
    private final SolidExtSsoServerProperties properties;
    private final SsoStorageAccessSupport accessSupport;
    private final SsoCorsOriginsProjector corsOriginsProjector;
    private final SsoRuntimeSyncPublisher runtimeSyncPublisher;
    private final TransactionTemplate transactionTemplate;

    /**
     * 分页查询当前生效租户下的客户端应用列表（仅返回脱敏掩码，零哈希）。
     *
     * @param query 查询参数
     * @return 标准分页结果
     */
    public PageResult<SsoClientVO> pageClients(SsoClientPageQuery query) {
        AdminActor actor = accessSupport.requireAdminActor();
        long current = query != null ? query.safeCurrent() : 1L;
        long size = query != null ? query.safeSize() : 10L;
        String keyword = query != null && StringUtils.hasText(query.getKeyword()) ? query.getKeyword().trim() : null;
        String clientType = query != null && StringUtils.hasText(query.getClientType())
                ? query.getClientType().trim().toUpperCase()
                : null;
        Integer status = query != null ? query.getStatus() : null;

        Page<ExtSsoClient> page = TenantContextHolder.runWithTenant(actor.effectiveTenantId(), () -> {
            LambdaQueryWrapper<ExtSsoClient> wrapper = Wrappers.<ExtSsoClient>lambdaQuery()
                    .eq(ExtSsoClient::getTenantId, actor.effectiveTenantId())
                    .and(keyword != null, w -> w.like(ExtSsoClient::getClientId, keyword)
                            .or().like(ExtSsoClient::getClientName, keyword))
                    .eq(clientType != null, ExtSsoClient::getClientType, clientType)
                    .eq(status != null, ExtSsoClient::getStatus, status)
                    .orderByDesc(ExtSsoClient::getCreateTime);
            return clientMapper.selectPage(new Page<>(current, size), wrapper);
        });
        if (page == null || CollectionUtils.isEmpty(page.getRecords())) {
            return PageResult.empty(current, size);
        }
        List<SsoClientVO> records = page.getRecords().stream().map(SsoClientService::toClientVO).toList();
        return PageResult.of(records, page.getTotal(), page.getCurrent(), page.getSize(), page.getPages());
    }

    /**
     * 获取当前生效租户下指定客户端详情（零哈希）。
     *
     * @param id 客户端主键
     * @return 客户端视图对象
     */
    public SsoClientVO getClientDetail(Long id) {
        AdminActor actor = accessSupport.requireAdminActor();
        return toClientVO(requireTenantClient(actor.effectiveTenantId(), id));
    }

    /**
     * 新增客户端应用（{@code CONFIDENTIAL} 客户端在事务外完成 PBKDF2 慢哈希，仅本次返回一次性 {@code plainSecret}）。
     *
     * @param request 新增请求参数
     * @return 创建结果与可选一次性明文密钥
     */
    public SsoClientSecretOnceVO createClient(SsoClientCreateRequest request) {
        AdminActor actor = accessSupport.requireAdminActor();
        Long tenantId = actor.effectiveTenantId();

        String clientId = SsoClientValidationSupport.normalizeOrGenerateClientId(request.getClientId());
        String clientType = SsoClientValidationSupport.normalizeClientType(request.getClientType());
        boolean allowCrossTenant = Boolean.TRUE.equals(request.getAllowCrossTenant());
        SsoClientValidationSupport.validateCrossTenantRule(tenantId, allowCrossTenant);

        List<String> authMethods = SsoClientValidationSupport.normalizeAuthMethods(
                clientType, request.getTokenEndpointAuthMethods());
        List<String> grantTypes = SsoClientValidationSupport.normalizeGrantTypes(
                clientType, request.getAuthorizedGrantTypes());
        boolean allowHttp = properties.isAllowInsecureHttpRedirect();
        Set<String> allowedCustomSchemes = properties.resolveNormalizedAllowedCustomSchemes();
        List<String> redirectUris = SsoClientValidationSupport.normalizeExactUris(
                request.getRedirectUris(), true, allowHttp, "redirectUris", clientType, allowedCustomSchemes);
        List<String> postLogoutUris = SsoClientValidationSupport.normalizeExactUris(
                request.getPostLogoutRedirectUris(), false, allowHttp, "postLogoutRedirectUris", clientType,
                allowedCustomSchemes);
        List<String> allowedOrigins = SsoClientValidationSupport.normalizeAllowedOrigins(
                request.getAllowedOrigins(), allowHttp, clientType, allowedCustomSchemes);
        List<String> allowedScopes = SsoClientValidationSupport.normalizeScopes(request.getAllowedScopes());
        String logoUrl = SsoClientValidationSupport.normalizeLogoUrl(request.getLogoUrl());
        SsoClientValidationSupport.validateTtlBounds(
                request.getAccessTokenTtlSeconds(),
                request.getIdTokenTtlSeconds(),
                request.getRefreshTokenTtlSeconds()
        );
        assertClientIdGloballyUnique(clientId);

        boolean confidential = SsoClientValidationSupport.CLIENT_TYPE_CONFIDENTIAL.equals(clientType);
        String plainSecret = confidential ? SsoClientValidationSupport.generateClientSecret() : null;
        String secretHash = confidential ? PasswordUtil.hash(plainSecret) : null;
        String secretMask = confidential ? SsoClientValidationSupport.maskSecret(plainSecret) : null;

        boolean requirePkce = !confidential || !Boolean.FALSE.equals(request.getRequirePkce());
        ExtSsoClient entity = new ExtSsoClient();
        entity.setTenantId(tenantId);
        entity.setClientId(clientId);
        entity.setClientName(request.getClientName().trim());
        entity.setClientType(clientType);
        entity.setClientSecretHash(secretHash);
        entity.setSecretMask(secretMask);
        entity.setTokenEndpointAuthMethodsJson(SsoClientValidationSupport.toJsonArray(authMethods));
        entity.setAuthorizedGrantTypesJson(SsoClientValidationSupport.toJsonArray(grantTypes));
        entity.setRedirectUrisJson(SsoClientValidationSupport.toJsonArray(redirectUris));
        entity.setPostLogoutRedirectUrisJson(SsoClientValidationSupport.toJsonArray(postLogoutUris));
        entity.setAllowedOriginsJson(SsoClientValidationSupport.toJsonArray(allowedOrigins));
        entity.setAllowedScopesJson(SsoClientValidationSupport.toJsonArray(allowedScopes));
        entity.setRequirePkce(requirePkce ? FLAG_ON : FLAG_OFF);
        entity.setAutoApprove(Boolean.TRUE.equals(request.getAutoApprove()) ? FLAG_ON : FLAG_OFF);
        entity.setAllowCrossTenant(allowCrossTenant ? FLAG_ON : FLAG_OFF);
        entity.setAccessTokenTtlSeconds(request.getAccessTokenTtlSeconds());
        entity.setIdTokenTtlSeconds(request.getIdTokenTtlSeconds());
        entity.setRefreshTokenTtlSeconds(request.getRefreshTokenTtlSeconds());
        entity.setStatus(CommonStatusEnum.NORMAL.getCode());
        entity.setLogoUrl(logoUrl);
        entity.setDescription(trimToNull(request.getDescription()));

        try {
            transactionTemplate.executeWithoutResult(status -> {
                TenantContextHolder.runWithTenant(tenantId, () -> clientMapper.insert(entity));
                scheduleAfterCommitSync(SsoRuntimeSyncEvent.clientEvict(clientId));
            });
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(ExtSsoServerResultCode.CLIENT_ID_DUPLICATE, ex);
        }
        return SsoClientSecretOnceVO.builder()
                .client(toClientVO(entity))
                .plainSecret(plainSecret)
                .build();
    }

    /**
     * 编辑客户端配置（锁定 {@code clientId} 与 {@code clientType} 不可修改，支持乐观锁防并发覆盖）。
     *
     * @param id      客户端主键
     * @param request 编辑参数
     * @return 更新后的安全视图对象
     */
    public SsoClientVO updateClient(Long id, SsoClientUpdateRequest request) {
        AdminActor actor = accessSupport.requireAdminActor();
        Long tenantId = actor.effectiveTenantId();

        ExtSsoClient updated = transactionTemplate.execute(status -> {
            ExtSsoClient existing = requireTenantClient(tenantId, id);
            String clientType = existing.getClientType();
            boolean allowCrossTenant = Boolean.TRUE.equals(request.getAllowCrossTenant());
            SsoClientValidationSupport.validateCrossTenantRule(tenantId, allowCrossTenant);

            List<String> authMethods = SsoClientValidationSupport.normalizeAuthMethods(
                    clientType, request.getTokenEndpointAuthMethods());
            List<String> grantTypes = SsoClientValidationSupport.normalizeGrantTypes(
                    clientType, request.getAuthorizedGrantTypes());
            boolean allowHttp = properties.isAllowInsecureHttpRedirect();
            Set<String> allowedCustomSchemes = properties.resolveNormalizedAllowedCustomSchemes();
            List<String> redirectUris = SsoClientValidationSupport.normalizeExactUris(
                    request.getRedirectUris(), true, allowHttp, "redirectUris", clientType, allowedCustomSchemes);
            List<String> postLogoutUris = SsoClientValidationSupport.normalizeExactUris(
                    request.getPostLogoutRedirectUris(), false, allowHttp, "postLogoutRedirectUris", clientType,
                    allowedCustomSchemes);
            List<String> allowedOrigins = SsoClientValidationSupport.normalizeAllowedOrigins(
                    request.getAllowedOrigins(), allowHttp, clientType, allowedCustomSchemes);
            List<String> allowedScopes = SsoClientValidationSupport.normalizeScopes(request.getAllowedScopes());
            String logoUrl = SsoClientValidationSupport.normalizeLogoUrl(request.getLogoUrl());
            SsoClientValidationSupport.validateTtlBounds(
                    request.getAccessTokenTtlSeconds(),
                    request.getIdTokenTtlSeconds(),
                    request.getRefreshTokenTtlSeconds()
            );

            boolean confidential = SsoClientValidationSupport.CLIENT_TYPE_CONFIDENTIAL.equals(clientType);
            boolean requirePkce = !confidential || !Boolean.FALSE.equals(request.getRequirePkce());
            existing.setClientName(request.getClientName().trim());
            existing.setTokenEndpointAuthMethodsJson(SsoClientValidationSupport.toJsonArray(authMethods));
            existing.setAuthorizedGrantTypesJson(SsoClientValidationSupport.toJsonArray(grantTypes));
            existing.setRedirectUrisJson(SsoClientValidationSupport.toJsonArray(redirectUris));
            existing.setPostLogoutRedirectUrisJson(SsoClientValidationSupport.toJsonArray(postLogoutUris));
            existing.setAllowedOriginsJson(SsoClientValidationSupport.toJsonArray(allowedOrigins));
            existing.setAllowedScopesJson(SsoClientValidationSupport.toJsonArray(allowedScopes));
            existing.setRequirePkce(requirePkce ? FLAG_ON : FLAG_OFF);
            existing.setAutoApprove(Boolean.TRUE.equals(request.getAutoApprove()) ? FLAG_ON : FLAG_OFF);
            existing.setAllowCrossTenant(allowCrossTenant ? FLAG_ON : FLAG_OFF);
            existing.setAccessTokenTtlSeconds(request.getAccessTokenTtlSeconds());
            existing.setIdTokenTtlSeconds(request.getIdTokenTtlSeconds());
            existing.setRefreshTokenTtlSeconds(request.getRefreshTokenTtlSeconds());
            existing.setLogoUrl(logoUrl);
            existing.setDescription(trimToNull(request.getDescription()));
            if (request.getVersion() != null) {
                existing.setVersion(request.getVersion());
            }

            int rows = TenantContextHolder.runWithTenant(tenantId, () -> clientMapper.updateById(existing));
            if (rows == 0) {
                throw new BusinessException(CommonResultCode.CONFLICT, "客户端配置已被其他操作修改，请刷新重试");
            }
            scheduleAfterCommitSync(SsoRuntimeSyncEvent.clientEvict(existing.getClientId()));
            return existing;
        });
        return toClientVO(updated);
    }

    /**
     * 切换客户端启停状态；停用时提交后立即刷新 CORS 投影并广播 {@code CLIENT_REVOKE} 级联吊销活跃令牌。
     *
     * @param id     客户端主键
     * @param status 目标状态（0=正常，1=停用）
     */
    public void updateClientStatus(Long id, Integer status) {
        if (!CommonStatusEnum.NORMAL.getCode().equals(status)
                && !CommonStatusEnum.DISABLED.getCode().equals(status)) {
            throw new BusinessException(ExtSsoServerResultCode.CLIENT_CONFIG_INVALID, "status 仅允许 0（正常）或 1（停用）");
        }
        AdminActor actor = accessSupport.requireAdminActor();
        Long tenantId = actor.effectiveTenantId();

        transactionTemplate.executeWithoutResult(tx -> {
            ExtSsoClient existing = requireTenantClient(tenantId, id);
            TenantContextHolder.runWithTenant(tenantId, () -> clientMapper.update(
                    new ExtSsoClient(),
                    Wrappers.<ExtSsoClient>lambdaUpdate()
                            .eq(ExtSsoClient::getTenantId, tenantId)
                            .eq(ExtSsoClient::getId, id)
                            .set(ExtSsoClient::getStatus, status)
            ));
            boolean disabling = CommonStatusEnum.DISABLED.getCode().equals(status);
            SsoRuntimeSyncEvent event = disabling
                    ? SsoRuntimeSyncEvent.clientRevoke(existing.getClientId())
                    : SsoRuntimeSyncEvent.clientEvict(existing.getClientId());
            scheduleAfterCommitSync(event);
        });
    }

    /**
     * 逻辑删除客户端应用并广播驱逐与吊销事件。
     *
     * @param id 客户端主键
     */
    public void deleteClient(Long id) {
        AdminActor actor = accessSupport.requireAdminActor();
        Long tenantId = actor.effectiveTenantId();

        transactionTemplate.executeWithoutResult(tx -> {
            ExtSsoClient existing = requireTenantClient(tenantId, id);
            TenantContextHolder.runWithTenant(tenantId, () -> clientMapper.deleteById(existing.getId()));
            scheduleAfterCommitSync(SsoRuntimeSyncEvent.clientRevoke(existing.getClientId()));
        });
    }

    /**
     * 轮换机密客户端密钥，按宽限小时数保留旧主密钥至副密钥槽位（{@code 0} 表示立即作废旧密钥）。
     *
     * @param id         客户端主键
     * @param graceHours 副密钥宽限小时数（允许 {@code 0/1/6/24/72}）
     * @return 更新后的客户端信息与一次性新明文密钥
     */
    public SsoClientSecretOnceVO rotateClientSecret(Long id, Integer graceHours) {
        AdminActor actor = accessSupport.requireAdminActor();
        Long tenantId = actor.effectiveTenantId();
        int effectiveGraceHours = SsoClientValidationSupport.validateGraceHours(
                graceHours, properties.getDefaultSecretGraceHours());

        // 事务外生成并计算 PBKDF2 慢哈希，避免长耗时加密计算占用数据库连接
        String plainSecret = SsoClientValidationSupport.generateClientSecret();
        String newHash = PasswordUtil.hash(plainSecret);
        String newMask = SsoClientValidationSupport.maskSecret(plainSecret);

        ExtSsoClient updated = transactionTemplate.execute(tx -> {
            ExtSsoClient existing = requireTenantClient(tenantId, id);
            if (!SsoClientValidationSupport.CLIENT_TYPE_CONFIDENTIAL.equals(existing.getClientType())) {
                throw new BusinessException(ExtSsoServerResultCode.SECRET_ROTATE_NOT_SUPPORTED);
            }
            String secHash = effectiveGraceHours > 0 ? existing.getClientSecretHash() : null;
            String secMask = effectiveGraceHours > 0 ? existing.getSecretMask() : null;
            LocalDateTime secExpire = effectiveGraceHours > 0
                    ? LocalDateTime.now().plusHours(effectiveGraceHours)
                    : null;

            LambdaUpdateWrapper<ExtSsoClient> wrapper = Wrappers.<ExtSsoClient>lambdaUpdate()
                    .eq(ExtSsoClient::getTenantId, tenantId)
                    .eq(ExtSsoClient::getId, id)
                    .set(ExtSsoClient::getClientSecretHash, newHash)
                    .set(ExtSsoClient::getSecretMask, newMask)
                    .set(ExtSsoClient::getSecondarySecretHash, secHash)
                    .set(ExtSsoClient::getSecondarySecretMask, secMask)
                    .set(ExtSsoClient::getSecondarySecretExpireTime, secExpire);
            TenantContextHolder.runWithTenant(tenantId, () -> clientMapper.update(new ExtSsoClient(), wrapper));

            existing.setSecretMask(newMask);
            existing.setSecondarySecretMask(secMask);
            existing.setSecondarySecretExpireTime(secExpire);
            TransactionUtil.executeAfterCommit(
                    () -> runtimeSyncPublisher.publish(SsoRuntimeSyncEvent.clientEvict(existing.getClientId())));
            return existing;
        });
        return SsoClientSecretOnceVO.builder()
                .client(toClientVO(updated))
                .plainSecret(plainSecret)
                .build();
    }

    /**
     * 立即作废机密客户端的宽限期副密钥。
     *
     * @param id 客户端主键
     * @return 更新后的安全视图对象
     */
    public SsoClientVO revokeSecondarySecret(Long id) {
        AdminActor actor = accessSupport.requireAdminActor();
        Long tenantId = actor.effectiveTenantId();

        ExtSsoClient updated = transactionTemplate.execute(tx -> {
            ExtSsoClient existing = requireTenantClient(tenantId, id);
            if (!SsoClientValidationSupport.CLIENT_TYPE_CONFIDENTIAL.equals(existing.getClientType())) {
                throw new BusinessException(ExtSsoServerResultCode.SECRET_ROTATE_NOT_SUPPORTED);
            }
            LambdaUpdateWrapper<ExtSsoClient> wrapper = Wrappers.<ExtSsoClient>lambdaUpdate()
                    .eq(ExtSsoClient::getTenantId, tenantId)
                    .eq(ExtSsoClient::getId, id)
                    .set(ExtSsoClient::getSecondarySecretHash, null)
                    .set(ExtSsoClient::getSecondarySecretMask, null)
                    .set(ExtSsoClient::getSecondarySecretExpireTime, null);
            TenantContextHolder.runWithTenant(tenantId, () -> clientMapper.update(new ExtSsoClient(), wrapper));
            existing.setSecondarySecretMask(null);
            existing.setSecondarySecretExpireTime(null);
            TransactionUtil.executeAfterCommit(
                    () -> runtimeSyncPublisher.publish(SsoRuntimeSyncEvent.clientEvict(existing.getClientId())));
            return existing;
        });
        return toClientVO(updated);
    }

    /**
     * 运行时零密钥查询客户端公开元数据（跨租户全局定位）。
     *
     * @param clientId 客户端业务标识
     * @return 零密钥运行时 DTO；不存在时返回 {@code null}
     */
    public SsoClientRuntimeDTO getClientByClientId(String clientId) {
        if (!StringUtils.hasText(clientId)) {
            return null;
        }
        String normalized = clientId.trim();
        ExtSsoClient entity = TenantContextHolder.runWithoutTenant(() -> clientMapper.selectOne(
                Wrappers.<ExtSsoClient>lambdaQuery().eq(ExtSsoClient::getClientId, normalized)
        ));
        if (entity == null) {
            return null;
        }
        return SsoClientRuntimeDTO.builder()
                .id(entity.getId())
                .tenantId(entity.getTenantId())
                .clientId(entity.getClientId())
                .clientName(entity.getClientName())
                .clientType(entity.getClientType())
                .tokenEndpointAuthMethods(SsoClientValidationSupport.fromJsonArray(entity.getTokenEndpointAuthMethodsJson()))
                .authorizedGrantTypes(SsoClientValidationSupport.fromJsonArray(entity.getAuthorizedGrantTypesJson()))
                .redirectUris(SsoClientValidationSupport.fromJsonArray(entity.getRedirectUrisJson()))
                .postLogoutRedirectUris(SsoClientValidationSupport.fromJsonArray(entity.getPostLogoutRedirectUrisJson()))
                .allowedOrigins(SsoClientValidationSupport.fromJsonArray(entity.getAllowedOriginsJson()))
                .allowedScopes(SsoClientValidationSupport.fromJsonArray(entity.getAllowedScopesJson()))
                .requirePkce(Integer.valueOf(FLAG_ON).equals(entity.getRequirePkce()))
                .autoApprove(Integer.valueOf(FLAG_ON).equals(entity.getAutoApprove()))
                .allowCrossTenant(Integer.valueOf(FLAG_ON).equals(entity.getAllowCrossTenant()))
                .accessTokenTtlSeconds(entity.getAccessTokenTtlSeconds())
                .idTokenTtlSeconds(entity.getIdTokenTtlSeconds())
                .refreshTokenTtlSeconds(entity.getRefreshTokenTtlSeconds())
                .enabled(CommonStatusEnum.NORMAL.getCode().equals(entity.getStatus()))
                .logoUrl(entity.getLogoUrl())
                .description(entity.getDescription())
                .build();
    }

    /**
     * 在当前存储进程内以恒定时间 PBKDF2 慢哈希核验主密钥或未过期副密钥。
     *
     * @param clientId  客户端业务标识
     * @param rawSecret 原始明文密钥
     * @return 校验通过返回 {@code true}
     */
    public boolean verifyClientSecret(String clientId, String rawSecret) {
        if (!StringUtils.hasText(clientId) || !StringUtils.hasText(rawSecret)) {
            return false;
        }
        String normalized = clientId.trim();
        ExtSsoClient client = TenantContextHolder.runWithoutTenant(() -> clientMapper.selectOne(
                Wrappers.<ExtSsoClient>lambdaQuery().eq(ExtSsoClient::getClientId, normalized)
        ));
        if (client == null
                || !CommonStatusEnum.NORMAL.getCode().equals(client.getStatus())
                || !SsoClientValidationSupport.CLIENT_TYPE_CONFIDENTIAL.equals(client.getClientType())) {
            PasswordUtil.constantTimeDummyCheck(rawSecret);
            return false;
        }
        if (PasswordUtil.matches(rawSecret, client.getClientSecretHash())) {
            return true;
        }
        String secondaryHash = client.getSecondarySecretHash();
        LocalDateTime expireTime = client.getSecondarySecretExpireTime();
        if (StringUtils.hasText(secondaryHash) && expireTime != null && expireTime.isAfter(LocalDateTime.now())) {
            return PasswordUtil.matches(rawSecret, secondaryHash);
        }
        return false;
    }

    private void assertClientIdGloballyUnique(String clientId) {
        Long count = TenantContextHolder.runWithoutTenant(() -> clientMapper.selectCount(
                Wrappers.<ExtSsoClient>lambdaQuery().eq(ExtSsoClient::getClientId, clientId)
        ));
        if (count != null && count > 0L) {
            throw new BusinessException(ExtSsoServerResultCode.CLIENT_ID_DUPLICATE);
        }
    }

    private ExtSsoClient requireTenantClient(Long tenantId, Long id) {
        if (id == null || id <= 0L) {
            throw new BusinessException(ExtSsoServerResultCode.CLIENT_NOT_FOUND);
        }
        ExtSsoClient client = TenantContextHolder.runWithTenant(tenantId, () -> clientMapper.selectOne(
                Wrappers.<ExtSsoClient>lambdaQuery()
                        .eq(ExtSsoClient::getTenantId, tenantId)
                        .eq(ExtSsoClient::getId, id)
        ));
        if (client == null) {
            throw new BusinessException(ExtSsoServerResultCode.CLIENT_NOT_FOUND);
        }
        return client;
    }

    private void scheduleAfterCommitSync(SsoRuntimeSyncEvent clientEvent) {
        TransactionUtil.executeAfterCommit(() -> {
            corsOriginsProjector.refreshCorsOriginsProjection(true);
            runtimeSyncPublisher.publish(clientEvent);
        });
    }

    private static String trimToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private static SsoClientVO toClientVO(ExtSsoClient entity) {
        return SsoClientVO.builder()
                .id(entity.getId())
                .tenantId(entity.getTenantId())
                .clientId(entity.getClientId())
                .clientName(entity.getClientName())
                .clientType(entity.getClientType())
                .secretMask(entity.getSecretMask())
                .secondarySecretMask(entity.getSecondarySecretMask())
                .secondarySecretExpireTime(entity.getSecondarySecretExpireTime())
                .tokenEndpointAuthMethods(SsoClientValidationSupport.fromJsonArray(entity.getTokenEndpointAuthMethodsJson()))
                .authorizedGrantTypes(SsoClientValidationSupport.fromJsonArray(entity.getAuthorizedGrantTypesJson()))
                .redirectUris(SsoClientValidationSupport.fromJsonArray(entity.getRedirectUrisJson()))
                .postLogoutRedirectUris(SsoClientValidationSupport.fromJsonArray(entity.getPostLogoutRedirectUrisJson()))
                .allowedOrigins(SsoClientValidationSupport.fromJsonArray(entity.getAllowedOriginsJson()))
                .allowedScopes(SsoClientValidationSupport.fromJsonArray(entity.getAllowedScopesJson()))
                .requirePkce(Integer.valueOf(FLAG_ON).equals(entity.getRequirePkce()))
                .autoApprove(Integer.valueOf(FLAG_ON).equals(entity.getAutoApprove()))
                .allowCrossTenant(Integer.valueOf(FLAG_ON).equals(entity.getAllowCrossTenant()))
                .accessTokenTtlSeconds(entity.getAccessTokenTtlSeconds())
                .idTokenTtlSeconds(entity.getIdTokenTtlSeconds())
                .refreshTokenTtlSeconds(entity.getRefreshTokenTtlSeconds())
                .status(entity.getStatus())
                .logoUrl(entity.getLogoUrl())
                .description(entity.getDescription())
                .version(entity.getVersion())
                .createTime(entity.getCreateTime())
                .updateTime(entity.getUpdateTime())
                .build();
    }
}
