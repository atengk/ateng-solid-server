package io.github.atengk.solid.ext.auth.social.storage.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.ext.auth.social.api.command.BindSocialAccountCommand;
import io.github.atengk.solid.ext.auth.social.api.command.TouchSocialLoginCommand;
import io.github.atengk.solid.ext.auth.social.api.dto.SocialBindingDTO;
import io.github.atengk.solid.ext.auth.social.api.result.ExtAuthSocialResultCode;
import io.github.atengk.solid.ext.auth.social.api.service.RemoteSocialBindingService;
import io.github.atengk.solid.ext.auth.social.storage.entity.ExtUserSocial;
import io.github.atengk.solid.ext.auth.social.storage.mapper.ExtUserSocialMapper;
import io.github.atengk.solid.ext.auth.social.storage.vo.SocialBindingVO;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * 第三方社交账号绑定持久层核心服务，实现 {@link RemoteSocialBindingService} 跨切片契约、
 * 个人中心绑定查询与自解绑管理，以及系统用户逻辑删除事件联动软删清理。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@RequiredArgsConstructor
public class SocialBindingStorageService implements RemoteSocialBindingService {

    private static final String SYSTEM_OPERATOR = "SYSTEM";
    private static final int MAX_SCOPE_LENGTH = 255;
    private static final int MAX_ID_FIELD_LENGTH = 191;
    private static final int MAX_DISPLAY_NAME_LENGTH = 128;
    private static final int MAX_AVATAR_URL_LENGTH = 512;
    private static final String UK_IDENTITY_DELETED = "uk_ext_user_social_identity_deleted";
    private static final String UK_USER_PROVIDER_DELETED = "uk_ext_user_social_user_provider_deleted";

    private final ExtUserSocialMapper extUserSocialMapper;

    @Override
    public SocialBindingDTO findByIdentity(
            Long tenantId,
            String providerKey,
            String externalScope,
            String externalUserId
    ) {
        if (tenantId == null || !StringUtils.hasText(providerKey) || !StringUtils.hasText(externalUserId)) {
            return null;
        }
        String normalizedProviderKey = normalizeProviderKey(providerKey);
        String normalizedScope = normalizeScope(externalScope);
        String normalizedUserId = externalUserId.trim();

        ExtUserSocial entity = TenantContextHolder.runWithTenant(tenantId, () ->
                selectByIdentity(tenantId, normalizedProviderKey, normalizedScope, normalizedUserId)
        );
        return toDTO(entity);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SocialBindingDTO bind(BindSocialAccountCommand command) {
        if (command == null) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "社交绑定命令不能为空");
        }
        Long tenantId = requireNonNegativeTenantId(command.getTenantId());
        Long userId = requirePositiveUserId(command.getUserId());
        String providerKey = normalizeRequiredProviderKey(command.getProviderKey());
        String providerType = normalizeRequiredProviderType(command.getProviderType());
        String externalScope = normalizeScope(command.getExternalScope());
        String externalUserId = normalizeRequiredExternalId(command.getExternalUserId(), "外部用户主标识不能为空");
        String externalUnionId = trimToMaxLength(command.getExternalUnionId(), MAX_ID_FIELD_LENGTH);
        String externalOpenId = trimToMaxLength(command.getExternalOpenId(), MAX_ID_FIELD_LENGTH);
        String externalUsername = trimToMaxLength(command.getExternalUsername(), MAX_DISPLAY_NAME_LENGTH);
        String externalNickname = trimToMaxLength(command.getExternalNickname(), MAX_DISPLAY_NAME_LENGTH);
        String safeAvatar = sanitizeAvatarUrl(command.getExternalAvatar());
        LocalDateTime effectiveTime = command.getLoginTime() != null ? command.getLoginTime() : LocalDateTime.now();

        return TenantContextHolder.runWithTenant(tenantId, () -> {
            // 1. 先查同租户外部身份是否已绑：同人走幂等快照刷新，他人直接拒绝防抢绑
            ExtUserSocial existingByIdentity = selectByIdentity(tenantId, providerKey, externalScope, externalUserId);
            if (existingByIdentity != null) {
                if (!Objects.equals(existingByIdentity.getUserId(), userId)) {
                    throw new BusinessException(
                            ExtAuthSocialResultCode.SOCIAL_ACCOUNT_ALREADY_BOUND,
                            "该第三方账号已被其他后台账号绑定"
                    );
                }
                refreshBindingSnapshot(
                        tenantId,
                        existingByIdentity.getId(),
                        externalUnionId,
                        externalOpenId,
                        externalUsername,
                        externalNickname,
                        safeAvatar,
                        effectiveTime
                );
                return toDTO(selectByIdInTenant(tenantId, existingByIdentity.getId()));
            }

            // 2. 再查同租户当前用户在指定渠道是否已绑其他外部账号
            ExtUserSocial existingByUser = selectByUserAndProvider(tenantId, userId, providerKey);
            if (existingByUser != null) {
                throw new BusinessException(
                        ExtAuthSocialResultCode.SOCIAL_CHANNEL_ALREADY_BOUND,
                        "当前账号已绑定该渠道的其他第三方账号，请先解绑"
                );
            }

            // 3. 插入新绑定并在唯一索引并发冲突时无二次查询直译明确业务码
            ExtUserSocial entity = new ExtUserSocial();
            entity.setTenantId(tenantId);
            entity.setUserId(userId);
            entity.setProviderKey(providerKey);
            entity.setProviderType(providerType);
            entity.setExternalScope(externalScope);
            entity.setExternalUserId(externalUserId);
            entity.setExternalUnionId(externalUnionId);
            entity.setExternalOpenId(externalOpenId);
            entity.setExternalUsername(externalUsername);
            entity.setExternalNickname(externalNickname);
            entity.setExternalAvatar(safeAvatar);
            entity.setBoundTime(effectiveTime);
            entity.setLastLoginTime(effectiveTime);
            entity.setCreateBy(SYSTEM_OPERATOR);
            entity.setCreateTime(effectiveTime);
            entity.setUpdateBy(SYSTEM_OPERATOR);
            entity.setUpdateTime(effectiveTime);
            entity.setDeleted(0L);

            try {
                extUserSocialMapper.insert(entity);
            } catch (DuplicateKeyException ex) {
                throw translateDuplicateBindingException(ex);
            }
            return toDTO(entity);
        });
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void touchLoginSnapshot(TouchSocialLoginCommand command) {
        if (command == null || command.getTenantId() == null || command.getBindingId() == null) {
            return;
        }
        Long tenantId = command.getTenantId();
        LocalDateTime loginTime = command.getLastLoginTime() != null ? command.getLastLoginTime() : LocalDateTime.now();
        String safeUsername = trimToMaxLength(command.getExternalUsername(), MAX_DISPLAY_NAME_LENGTH);
        String safeNickname = trimToMaxLength(command.getExternalNickname(), MAX_DISPLAY_NAME_LENGTH);
        String safeAvatar = sanitizeAvatarUrl(command.getExternalAvatar());

        TenantContextHolder.runWithTenant(tenantId, () -> {
            LambdaUpdateWrapper<ExtUserSocial> wrapper = Wrappers.<ExtUserSocial>lambdaUpdate()
                    .eq(ExtUserSocial::getTenantId, tenantId)
                    .eq(ExtUserSocial::getId, command.getBindingId())
                    .set(ExtUserSocial::getExternalUsername, safeUsername)
                    .set(ExtUserSocial::getExternalNickname, safeNickname)
                    .set(ExtUserSocial::getExternalAvatar, safeAvatar)
                    .set(ExtUserSocial::getLastLoginTime, loginTime)
                    .set(ExtUserSocial::getUpdateTime, LocalDateTime.now());
            extUserSocialMapper.update(null, wrapper);
        });
    }

    /**
     * 查询当前登录主体真实归属租户下的全部有效社交账号绑定（严格按 {@code ownerTenantId} 隔离，无绑定时返回空集合）。
     *
     * @param ownerTenantId 登录人真实归属租户主键
     * @param userId        当前登录用户主键
     * @return 按首次绑定时间升序排列的社交绑定视图列表
     */
    public List<SocialBindingVO> listMyBindings(Long ownerTenantId, Long userId) {
        Long tenantId = requireNonNegativeTenantId(ownerTenantId);
        Long validUserId = requirePositiveUserId(userId);

        List<ExtUserSocial> rows = TenantContextHolder.runWithTenant(tenantId, () ->
                extUserSocialMapper.selectList(
                        Wrappers.<ExtUserSocial>lambdaQuery()
                                .eq(ExtUserSocial::getTenantId, tenantId)
                                .eq(ExtUserSocial::getUserId, validUserId)
                                .orderByAsc(ExtUserSocial::getBoundTime)
                                .orderByAsc(ExtUserSocial::getId)
                )
        );
        if (CollectionUtils.isEmpty(rows)) {
            return Collections.emptyList();
        }
        return rows.stream().map(SocialBindingStorageService::toVO).toList();
    }

    /**
     * 在当前登录主体真实归属租户下解绑指定渠道社交账号（不涉及 {@code sys_user} 变更，支持停用历史渠道自解绑）。
     *
     * @param ownerTenantId 登录人真实归属租户主键
     * @param userId        当前登录用户主键
     * @param providerKey   社交渠道配置键
     */
    @Transactional(rollbackFor = Exception.class)
    public void unbindMyBinding(Long ownerTenantId, Long userId, String providerKey) {
        Long tenantId = requireNonNegativeTenantId(ownerTenantId);
        Long validUserId = requirePositiveUserId(userId);
        String normalizedKey = normalizeRequiredProviderKey(providerKey);

        TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtUserSocial existing = selectByUserAndProvider(tenantId, validUserId, normalizedKey);
            if (existing == null) {
                throw new BusinessException(
                        ExtAuthSocialResultCode.SOCIAL_BINDING_NOT_FOUND,
                        "未找到对应的社交账号绑定记录"
                );
            }
            int affected = extUserSocialMapper.deleteByIds(List.of(existing.getId()));
            if (affected <= 0) {
                throw new BusinessException(
                        ExtAuthSocialResultCode.SOCIAL_BINDING_NOT_FOUND,
                        "未找到对应的社交账号绑定记录"
                );
            }
        });
    }

    /**
     * 响应系统用户批量删除事件，在同一物理事务与工作租户隔离内逻辑软删已删除用户的社交绑定记录。
     *
     * @param tenantId 被删除用户所属租户主键
     * @param userIds  被删除用户主键列表
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteBindingsForDeletedUsers(Long tenantId, List<Long> userIds) {
        if (tenantId == null || tenantId < 0L || CollectionUtils.isEmpty(userIds)) {
            return;
        }
        List<Long> validUserIds = userIds.stream()
                .filter(id -> id != null && id > 0L)
                .distinct()
                .toList();
        if (validUserIds.isEmpty()) {
            return;
        }
        TenantContextHolder.runWithTenant(tenantId, () -> {
            List<Long> bindingIds = extUserSocialMapper.selectList(
                            Wrappers.<ExtUserSocial>lambdaQuery()
                                    .select(ExtUserSocial::getId)
                                    .eq(ExtUserSocial::getTenantId, tenantId)
                                    .in(ExtUserSocial::getUserId, validUserIds)
                    ).stream()
                    .map(ExtUserSocial::getId)
                    .filter(Objects::nonNull)
                    .toList();
            if (!bindingIds.isEmpty()) {
                extUserSocialMapper.deleteByIds(bindingIds);
            }
        });
    }

    private ExtUserSocial selectByIdentity(
            Long tenantId,
            String providerKey,
            String externalScope,
            String externalUserId
    ) {
        return extUserSocialMapper.selectOne(
                Wrappers.<ExtUserSocial>lambdaQuery()
                        .eq(ExtUserSocial::getTenantId, tenantId)
                        .eq(ExtUserSocial::getProviderKey, providerKey)
                        .eq(ExtUserSocial::getExternalScope, externalScope)
                        .eq(ExtUserSocial::getExternalUserId, externalUserId)
        );
    }

    private ExtUserSocial selectByUserAndProvider(Long tenantId, Long userId, String providerKey) {
        return extUserSocialMapper.selectOne(
                Wrappers.<ExtUserSocial>lambdaQuery()
                        .eq(ExtUserSocial::getTenantId, tenantId)
                        .eq(ExtUserSocial::getUserId, userId)
                        .eq(ExtUserSocial::getProviderKey, providerKey)
        );
    }

    private ExtUserSocial selectByIdInTenant(Long tenantId, Long id) {
        return extUserSocialMapper.selectOne(
                Wrappers.<ExtUserSocial>lambdaQuery()
                        .eq(ExtUserSocial::getTenantId, tenantId)
                        .eq(ExtUserSocial::getId, id)
        );
    }

    private void refreshBindingSnapshot(
            Long tenantId,
            Long bindingId,
            String externalUnionId,
            String externalOpenId,
            String externalUsername,
            String externalNickname,
            String safeAvatar,
            LocalDateTime loginTime
    ) {
        LambdaUpdateWrapper<ExtUserSocial> wrapper = Wrappers.<ExtUserSocial>lambdaUpdate()
                .eq(ExtUserSocial::getTenantId, tenantId)
                .eq(ExtUserSocial::getId, bindingId)
                .set(ExtUserSocial::getExternalUnionId, externalUnionId)
                .set(ExtUserSocial::getExternalOpenId, externalOpenId)
                .set(ExtUserSocial::getExternalUsername, externalUsername)
                .set(ExtUserSocial::getExternalNickname, externalNickname)
                .set(ExtUserSocial::getExternalAvatar, safeAvatar)
                .set(ExtUserSocial::getLastLoginTime, loginTime)
                .set(ExtUserSocial::getUpdateTime, LocalDateTime.now());
        extUserSocialMapper.update(null, wrapper);
    }

    private static BusinessException translateDuplicateBindingException(DuplicateKeyException ex) {
        String messages = collectThrowableMessagesLower(ex);
        if (messages.contains(UK_USER_PROVIDER_DELETED)) {
            return new BusinessException(
                    ExtAuthSocialResultCode.SOCIAL_CHANNEL_ALREADY_BOUND,
                    "当前账号已绑定该渠道的其他第三方账号，请先解绑",
                    ex
            );
        }
        if (messages.contains(UK_IDENTITY_DELETED)) {
            return new BusinessException(
                    ExtAuthSocialResultCode.SOCIAL_ACCOUNT_ALREADY_BOUND,
                    "该第三方账号已被其他后台账号绑定",
                    ex
            );
        }
        return new BusinessException(
                ExtAuthSocialResultCode.SOCIAL_ACCOUNT_ALREADY_BOUND,
                "该第三方账号已被其他后台账号绑定",
                ex
        );
    }

    private static String collectThrowableMessagesLower(Throwable throwable) {
        StringBuilder sb = new StringBuilder();
        Throwable cursor = throwable;
        while (cursor != null) {
            if (cursor.getMessage() != null) {
                sb.append(cursor.getMessage().toLowerCase(Locale.ROOT)).append('\n');
            }
            cursor = cursor.getCause();
        }
        return sb.toString();
    }

    private static Long requireNonNegativeTenantId(Long tenantId) {
        if (tenantId == null || tenantId < 0L) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "租户主键不合法");
        }
        return tenantId;
    }

    private static Long requirePositiveUserId(Long userId) {
        if (userId == null || userId <= 0L) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "用户主键必须为正整数");
        }
        return userId;
    }

    private static String normalizeRequiredProviderKey(String providerKey) {
        if (!StringUtils.hasText(providerKey)) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "社交渠道标识不能为空");
        }
        String normalized = normalizeProviderKey(providerKey);
        if (normalized.length() > 64) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "社交渠道标识长度不能超过 64 位");
        }
        return normalized;
    }

    private static String normalizeProviderKey(String providerKey) {
        return providerKey.trim().toLowerCase(Locale.ROOT);
    }

    private static String normalizeRequiredProviderType(String providerType) {
        if (!StringUtils.hasText(providerType)) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "社交平台类型不能为空");
        }
        String normalized = providerType.trim().toUpperCase(Locale.ROOT);
        if (normalized.length() > 32) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "社交平台类型长度不能超过 32 位");
        }
        return normalized;
    }

    private static String normalizeScope(String externalScope) {
        if (!StringUtils.hasText(externalScope)) {
            return "";
        }
        String trimmed = externalScope.trim();
        return trimmed.length() > MAX_SCOPE_LENGTH ? trimmed.substring(0, MAX_SCOPE_LENGTH) : trimmed;
    }

    private static String normalizeRequiredExternalId(String externalUserId, String errorMsg) {
        if (!StringUtils.hasText(externalUserId)) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, errorMsg);
        }
        String trimmed = externalUserId.trim();
        if (trimmed.length() > MAX_ID_FIELD_LENGTH) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "外部身份标识长度超出上限");
        }
        return trimmed;
    }

    private static String trimToMaxLength(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() > maxLength ? trimmed.substring(0, maxLength) : trimmed;
    }

    /**
     * 严格过滤外部头像 URL，仅允许 {@code http://} 或 {@code https://} 协议且截断至 512 字符，非法协议直接抛弃防存储型 XSS。
     *
     * @param rawAvatar 原始第三方头像链接
     * @return 安全头像链接或 {@code null}
     */
    static String sanitizeAvatarUrl(String rawAvatar) {
        if (!StringUtils.hasText(rawAvatar)) {
            return null;
        }
        String trimmed = rawAvatar.trim();
        for (int i = 0; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (ch == '\r' || ch == '\n' || ch < 0x20) {
                return null;
            }
        }
        try {
            URI uri = URI.create(trimmed);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || host == null || host.isBlank()) {
                return null;
            }
            if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
                return null;
            }
        } catch (IllegalArgumentException ex) {
            return null;
        }
        return trimmed.length() > MAX_AVATAR_URL_LENGTH ? trimmed.substring(0, MAX_AVATAR_URL_LENGTH) : trimmed;
    }

    private static SocialBindingDTO toDTO(ExtUserSocial entity) {
        if (entity == null) {
            return null;
        }
        return SocialBindingDTO.builder()
                .id(entity.getId())
                .tenantId(entity.getTenantId())
                .userId(entity.getUserId())
                .providerKey(entity.getProviderKey())
                .providerType(entity.getProviderType())
                .externalScope(entity.getExternalScope())
                .externalUserId(entity.getExternalUserId())
                .externalUnionId(entity.getExternalUnionId())
                .externalOpenId(entity.getExternalOpenId())
                .externalUsername(entity.getExternalUsername())
                .externalNickname(entity.getExternalNickname())
                .externalAvatar(entity.getExternalAvatar())
                .boundTime(entity.getBoundTime())
                .lastLoginTime(entity.getLastLoginTime())
                .build();
    }

    private static SocialBindingVO toVO(ExtUserSocial entity) {
        return SocialBindingVO.builder()
                .providerKey(entity.getProviderKey())
                .providerType(entity.getProviderType())
                .externalNickname(entity.getExternalNickname())
                .externalUsername(entity.getExternalUsername())
                .externalAvatar(entity.getExternalAvatar())
                .boundTime(entity.getBoundTime())
                .lastLoginTime(entity.getLastLoginTime())
                .build();
    }
}
