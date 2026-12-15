package io.github.atengk.solid.ext.sso.server.storage.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.util.TransactionUtil;
import io.github.atengk.solid.ext.sso.server.api.dto.SsoConsentRuntimeDTO;
import io.github.atengk.solid.ext.sso.server.api.event.SsoRuntimeSyncEvent;
import io.github.atengk.solid.ext.sso.server.api.result.ExtSsoServerResultCode;
import io.github.atengk.solid.ext.sso.server.storage.entity.ExtSsoClient;
import io.github.atengk.solid.ext.sso.server.storage.entity.ExtSsoUserConsent;
import io.github.atengk.solid.ext.sso.server.storage.mapper.ExtSsoClientMapper;
import io.github.atengk.solid.ext.sso.server.storage.mapper.ExtSsoUserConsentMapper;
import io.github.atengk.solid.ext.sso.server.storage.request.SsoGrantPageQuery;
import io.github.atengk.solid.ext.sso.server.storage.support.SsoClientValidationSupport;
import io.github.atengk.solid.ext.sso.server.storage.support.SsoRuntimeSyncPublisher;
import io.github.atengk.solid.ext.sso.server.storage.support.SsoStorageAccessSupport;
import io.github.atengk.solid.ext.sso.server.storage.support.SsoStorageAccessSupport.AdminActor;
import io.github.atengk.solid.ext.sso.server.storage.support.SsoStorageAccessSupport.OwnerActor;
import io.github.atengk.solid.ext.sso.server.storage.vo.SsoGrantVO;
import io.github.atengk.solid.ext.sso.server.storage.vo.SsoPersonalGrantVO;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 用户授权同意记录治理、增量并集合并、个人自助撤权及删人联动清理服务。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class SsoGrantService {

    private final ExtSsoUserConsentMapper consentMapper;
    private final ExtSsoClientMapper clientMapper;
    private final SsoStorageAccessSupport accessSupport;
    private final SsoRuntimeSyncPublisher runtimeSyncPublisher;
    private final TransactionTemplate transactionTemplate;

    /**
     * 按归属租户、用户与客户端精确查询历史授权同意记录。
     *
     * @param ownerTenantId 用户真实归属租户主键
     * @param userId        用户主键
     * @param clientId      客户端业务标识
     * @return 运行时授权 DTO；未记录时返回 {@code null}
     */
    public SsoConsentRuntimeDTO findConsent(Long ownerTenantId, Long userId, String clientId) {
        if (ownerTenantId == null || userId == null || !StringUtils.hasText(clientId)) {
            return null;
        }
        String normalizedClientId = clientId.trim();
        ExtSsoUserConsent row = TenantContextHolder.runWithTenant(ownerTenantId, () -> consentMapper.selectOne(
                Wrappers.<ExtSsoUserConsent>lambdaQuery()
                        .eq(ExtSsoUserConsent::getTenantId, ownerTenantId)
                        .eq(ExtSsoUserConsent::getUserId, userId)
                        .eq(ExtSsoUserConsent::getClientId, normalizedClientId)
        ));
        if (row == null) {
            return null;
        }
        return SsoConsentRuntimeDTO.builder()
                .id(row.getId())
                .tenantId(row.getTenantId())
                .userId(row.getUserId())
                .clientId(row.getClientId())
                .grantedScopes(SsoClientValidationSupport.fromJsonArray(row.getGrantedScopesJson()))
                .grantedTime(row.getGrantedTime())
                .build();
    }

    /**
     * 保存并增量并集合并用户授权同意范围（保留既有已同意 Scope）。
     *
     * @param ownerTenantId  用户真实归属租户主键
     * @param userId         用户主键
     * @param clientId       客户端业务标识
     * @param approvedScopes 本次批准的 Scope 集合
     */
    public void saveMergedConsent(
            Long ownerTenantId,
            Long userId,
            String clientId,
            List<String> approvedScopes
    ) {
        if (ownerTenantId == null || userId == null || !StringUtils.hasText(clientId)) {
            throw new BusinessException(ExtSsoServerResultCode.AUTH_SCOPE_INVALID, "授权主体或客户端不能为空");
        }
        String normalizedClientId = clientId.trim();
        Set<String> incoming = normalizeNonBlankSet(approvedScopes);
        if (incoming.isEmpty()) {
            throw new BusinessException(ExtSsoServerResultCode.AUTH_SCOPE_INVALID, "批准的 Scope 不能为空");
        }

        transactionTemplate.executeWithoutResult(status ->
                TenantContextHolder.runWithTenant(ownerTenantId, () -> {
                    ExtSsoUserConsent existing = consentMapper.selectOne(
                            Wrappers.<ExtSsoUserConsent>lambdaQuery()
                                    .eq(ExtSsoUserConsent::getTenantId, ownerTenantId)
                                    .eq(ExtSsoUserConsent::getUserId, userId)
                                    .eq(ExtSsoUserConsent::getClientId, normalizedClientId)
                    );
                    LocalDateTime now = LocalDateTime.now();
                    if (existing == null) {
                        ExtSsoUserConsent record = new ExtSsoUserConsent();
                        record.setTenantId(ownerTenantId);
                        record.setUserId(userId);
                        record.setClientId(normalizedClientId);
                        record.setGrantedScopesJson(SsoClientValidationSupport.toJsonArray(List.copyOf(incoming)));
                        record.setGrantedTime(now);
                        consentMapper.insert(record);
                    } else {
                        Set<String> merged = new LinkedHashSet<>(
                                SsoClientValidationSupport.fromJsonArray(existing.getGrantedScopesJson()));
                        merged.addAll(incoming);
                        consentMapper.update(
                                new ExtSsoUserConsent(),
                                Wrappers.<ExtSsoUserConsent>lambdaUpdate()
                                        .eq(ExtSsoUserConsent::getTenantId, ownerTenantId)
                                        .eq(ExtSsoUserConsent::getId, existing.getId())
                                        .set(ExtSsoUserConsent::getGrantedScopesJson,
                                                SsoClientValidationSupport.toJsonArray(List.copyOf(merged)))
                                        .set(ExtSsoUserConsent::getGrantedTime, now)
                        );
                    }
                })
        );
    }

    /**
     * 按归属租户、用户与客户端物理撤销授权同意记录并广播 {@code CONSENT_REVOKE}。
     *
     * @param ownerTenantId 用户真实归属租户主键
     * @param userId        用户主键
     * @param clientId      客户端业务标识
     */
    public void revokeConsent(Long ownerTenantId, Long userId, String clientId) {
        if (ownerTenantId == null || userId == null || !StringUtils.hasText(clientId)) {
            return;
        }
        String normalizedClientId = clientId.trim();
        transactionTemplate.executeWithoutResult(status -> {
            TenantContextHolder.runWithTenant(ownerTenantId, () -> consentMapper.delete(
                    Wrappers.<ExtSsoUserConsent>lambdaQuery()
                            .eq(ExtSsoUserConsent::getTenantId, ownerTenantId)
                            .eq(ExtSsoUserConsent::getUserId, userId)
                            .eq(ExtSsoUserConsent::getClientId, normalizedClientId)
            ));
            TransactionUtil.executeAfterCommit(() -> runtimeSyncPublisher.publish(
                    SsoRuntimeSyncEvent.consentRevoke(ownerTenantId, userId, normalizedClientId)));
        });
    }

    /**
     * 管理台分页查询当前生效租户下的用户授权同意记录（批量回填跨租户平台客户端展示信息）。
     *
     * @param query 查询参数
     * @return 分页结果
     */
    public PageResult<SsoGrantVO> pageGrants(SsoGrantPageQuery query) {
        AdminActor actor = accessSupport.requireAdminActor();
        long current = query != null ? query.safeCurrent() : 1L;
        long size = query != null ? query.safeSize() : 10L;
        String clientId = query != null && StringUtils.hasText(query.getClientId()) ? query.getClientId().trim() : null;
        Long userId = query != null ? query.getUserId() : null;

        Page<ExtSsoUserConsent> page = TenantContextHolder.runWithTenant(actor.effectiveTenantId(), () -> {
            LambdaQueryWrapper<ExtSsoUserConsent> wrapper = Wrappers.<ExtSsoUserConsent>lambdaQuery()
                    .eq(ExtSsoUserConsent::getTenantId, actor.effectiveTenantId())
                    .eq(clientId != null, ExtSsoUserConsent::getClientId, clientId)
                    .eq(userId != null, ExtSsoUserConsent::getUserId, userId)
                    .orderByDesc(ExtSsoUserConsent::getGrantedTime);
            return consentMapper.selectPage(new Page<>(current, size), wrapper);
        });
        if (page == null || CollectionUtils.isEmpty(page.getRecords())) {
            return PageResult.empty(current, size);
        }
        Map<String, ExtSsoClient> clientMap = loadClientsByIds(
                page.getRecords().stream().map(ExtSsoUserConsent::getClientId).toList());
        List<SsoGrantVO> records = page.getRecords().stream()
                .map(row -> {
                    ExtSsoClient client = clientMap.get(row.getClientId());
                    return SsoGrantVO.builder()
                            .id(row.getId())
                            .tenantId(row.getTenantId())
                            .userId(row.getUserId())
                            .clientId(row.getClientId())
                            .clientName(client != null ? client.getClientName() : row.getClientId())
                            .logoUrl(client != null ? client.getLogoUrl() : null)
                            .grantedScopes(SsoClientValidationSupport.fromJsonArray(row.getGrantedScopesJson()))
                            .grantedTime(row.getGrantedTime())
                            .build();
                })
                .toList();
        return PageResult.of(records, page.getTotal(), page.getCurrent(), page.getSize(), page.getPages());
    }

    /**
     * 管理台按主键强制撤销当前生效租户下的授权记录并级联吊销活跃令牌家族。
     *
     * @param id 授权记录主键
     */
    public void revokeGrantById(Long id) {
        if (id == null || id <= 0L) {
            throw new BusinessException(ExtSsoServerResultCode.CONSENT_NOT_FOUND);
        }
        AdminActor actor = accessSupport.requireAdminActor();
        deleteAndBroadcast(actor.effectiveTenantId(), null, id);
    }

    /**
     * 个人中心查询当前登录用户本人（强绑定 {@code ownerTenantId}）的已授权应用列表。
     *
     * @return 已授权应用清单（无数据时返回空集合）
     */
    public List<SsoPersonalGrantVO> listMyGrants() {
        OwnerActor owner = accessSupport.requireAuthenticatedOwner();
        List<ExtSsoUserConsent> rows = TenantContextHolder.runWithTenant(owner.ownerTenantId(), () ->
                consentMapper.selectList(
                        Wrappers.<ExtSsoUserConsent>lambdaQuery()
                                .eq(ExtSsoUserConsent::getTenantId, owner.ownerTenantId())
                                .eq(ExtSsoUserConsent::getUserId, owner.userId())
                                .orderByDesc(ExtSsoUserConsent::getGrantedTime)
                )
        );
        if (CollectionUtils.isEmpty(rows)) {
            return Collections.emptyList();
        }
        Map<String, ExtSsoClient> clientMap = loadClientsByIds(
                rows.stream().map(ExtSsoUserConsent::getClientId).toList());
        return rows.stream()
                .map(row -> {
                    ExtSsoClient client = clientMap.get(row.getClientId());
                    return SsoPersonalGrantVO.builder()
                            .id(row.getId())
                            .clientId(row.getClientId())
                            .clientName(client != null ? client.getClientName() : row.getClientId())
                            .logoUrl(client != null ? client.getLogoUrl() : null)
                            .description(client != null ? client.getDescription() : null)
                            .grantedScopes(SsoClientValidationSupport.fromJsonArray(row.getGrantedScopesJson()))
                            .grantedTime(row.getGrantedTime())
                            .build();
                })
                .toList();
    }

    /**
     * 个人中心自助撤销本人（强绑定 {@code ownerTenantId}）指定应用的授权记录并级联吊销活跃令牌。
     *
     * @param id 授权记录主键
     */
    public void revokeMyGrant(Long id) {
        if (id == null || id <= 0L) {
            throw new BusinessException(ExtSsoServerResultCode.CONSENT_NOT_FOUND);
        }
        OwnerActor owner = accessSupport.requireAuthenticatedOwner();
        deleteAndBroadcast(owner.ownerTenantId(), owner.userId(), id);
    }

    /**
     * 同物理事务清理被逻辑删除用户的授权记录，并在事务提交后广播 {@code SUBJECT_REVOKE}。
     *
     * @param tenantId 归属租户主键
     * @param userIds  被删除用户主键集合
     */
    public void deleteConsentsForDeletedUsers(Long tenantId, Collection<Long> userIds) {
        if (tenantId == null || CollectionUtils.isEmpty(userIds)) {
            return;
        }
        List<Long> validIds = userIds.stream().filter(Objects::nonNull).distinct().toList();
        if (validIds.isEmpty()) {
            return;
        }
        TenantContextHolder.runWithTenant(tenantId, () -> consentMapper.delete(
                Wrappers.<ExtSsoUserConsent>lambdaQuery()
                        .eq(ExtSsoUserConsent::getTenantId, tenantId)
                        .in(ExtSsoUserConsent::getUserId, validIds)
        ));
        TransactionUtil.executeAfterCommit(() -> {
            for (Long uid : validIds) {
                runtimeSyncPublisher.publish(SsoRuntimeSyncEvent.subjectRevoke(tenantId, uid));
            }
        });
    }

    private void deleteAndBroadcast(Long tenantId, Long requiredUserId, Long consentId) {
        transactionTemplate.executeWithoutResult(status -> {
            ExtSsoUserConsent existing = TenantContextHolder.runWithTenant(tenantId, () ->
                    consentMapper.selectOne(
                            Wrappers.<ExtSsoUserConsent>lambdaQuery()
                                    .eq(ExtSsoUserConsent::getTenantId, tenantId)
                                    .eq(requiredUserId != null, ExtSsoUserConsent::getUserId, requiredUserId)
                                    .eq(ExtSsoUserConsent::getId, consentId)
                    )
            );
            if (existing == null) {
                throw new BusinessException(ExtSsoServerResultCode.CONSENT_NOT_FOUND);
            }
            TenantContextHolder.runWithTenant(tenantId, () -> consentMapper.deleteById(existing.getId()));
            TransactionUtil.executeAfterCommit(() -> runtimeSyncPublisher.publish(
                    SsoRuntimeSyncEvent.consentRevoke(
                            existing.getTenantId(), existing.getUserId(), existing.getClientId())));
        });
    }

    private Map<String, ExtSsoClient> loadClientsByIds(Collection<String> rawClientIds) {
        Set<String> clientIds = rawClientIds.stream()
                .filter(StringUtils::hasText)
                .map(String::trim)
                .collect(Collectors.toSet());
        if (clientIds.isEmpty()) {
            return Collections.emptyMap();
        }
        // 跨租户免过滤批量读取，确保普通租户授权了平台共享客户端时仍能展示名称与图标
        List<ExtSsoClient> clients = TenantContextHolder.runWithoutTenant(() -> clientMapper.selectList(
                Wrappers.<ExtSsoClient>lambdaQuery()
                        .select(ExtSsoClient::getClientId, ExtSsoClient::getClientName,
                                ExtSsoClient::getLogoUrl, ExtSsoClient::getDescription)
                        .in(ExtSsoClient::getClientId, clientIds)
        ));
        if (CollectionUtils.isEmpty(clients)) {
            return Collections.emptyMap();
        }
        Map<String, ExtSsoClient> map = new LinkedHashMap<>(clients.size());
        for (ExtSsoClient client : clients) {
            if (client != null && client.getClientId() != null) {
                map.putIfAbsent(client.getClientId(), client);
            }
        }
        return map;
    }

    private static Set<String> normalizeNonBlankSet(List<String> values) {
        if (CollectionUtils.isEmpty(values)) {
            return Collections.emptySet();
        }
        Set<String> normalized = new LinkedHashSet<>(values.size());
        for (String item : values) {
            if (StringUtils.hasText(item)) {
                normalized.add(item.trim());
            }
        }
        return normalized;
    }
}
