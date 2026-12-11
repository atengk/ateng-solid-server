package io.github.atengk.solid.ext.auth.mfa.storage.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.mybatisplus.util.PageUtil;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.ext.auth.mfa.api.enums.MfaEnforcePolicy;
import io.github.atengk.solid.ext.auth.mfa.api.properties.SolidExtAuthMfaProperties;
import io.github.atengk.solid.ext.auth.mfa.api.result.ExtAuthMfaResultCode;
import io.github.atengk.solid.ext.auth.mfa.storage.entity.ExtUserMfa;
import io.github.atengk.solid.ext.auth.mfa.storage.request.MfaAdminPageQuery;
import io.github.atengk.solid.ext.auth.mfa.storage.support.MfaStorageAccessSupport;
import io.github.atengk.solid.ext.auth.mfa.storage.support.MfaStorageAccessSupport.AdminActor;
import io.github.atengk.solid.ext.auth.mfa.storage.vo.MfaAdminPolicyVO;
import io.github.atengk.solid.ext.auth.mfa.storage.vo.MfaAdminRecordVO;
import io.github.atengk.solid.system.api.dto.AdminAuthUserDTO;
import io.github.atengk.solid.system.api.dto.RecipientUserDTO;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import io.github.atengk.solid.system.api.service.RemoteRecipientService;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import lombok.RequiredArgsConstructor;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 管理台已启用 MFA 用户台账（{@code 54000}）查询与紧急重置服务。
 * <p>
 * 严格遵循跨模块数据边界：以 {@code ext_user_mfa} 为主表分页，绝不跨库 JOIN {@code sys_user}，
 * 仅通过 {@link RemoteRecipientService} 补齐非敏感账号/昵称/部门信息，并在重置后强制踢出目标用户全部在线会话。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-11
 */
@RequiredArgsConstructor
public class MfaAdminService {

    private static final long MAX_ADMIN_PAGE_SIZE = 100L;
    private static final int KEYWORD_CANDIDATE_LIMIT = 200;

    private final MfaStorageAccessSupport accessSupport;
    private final MfaCredentialStorageService credentialStorageService;
    private final SolidExtAuthMfaProperties mfaProperties;
    private final RemoteUserService remoteUserService;
    private final RemotePermissionService remotePermissionService;
    private final RemoteRecipientService remoteRecipientService;

    /**
     * 获取管理台页头只读展示的全局 MFA 强制策略与豁免授权模式配置摘要。
     *
     * @return 全局 MFA 安全策略摘要视图对象
     */
    public MfaAdminPolicyVO getAdminPolicy() {
        MfaEnforcePolicy policy = mfaProperties.getEnforcePolicy() != null
                ? mfaProperties.getEnforcePolicy()
                : MfaEnforcePolicy.OPTIONAL;
        List<String> exemptTypes = CollectionUtils.isEmpty(mfaProperties.getExemptGrantTypes())
                ? Collections.emptyList()
                : mfaProperties.getExemptGrantTypes().stream()
                .filter(StringUtils::hasText)
                .map(String::trim)
                .toList();
        return MfaAdminPolicyVO.builder()
                .enforcePolicy(policy.getCode())
                .exemptGrantTypes(exemptTypes.isEmpty() ? Collections.emptyList() : List.copyOf(exemptTypes))
                .build();
    }

    /**
     * 在当前工作生效租户下分页检索已启用 MFA 的用户台账列表。
     *
     * @param query 分页与可选账号/昵称关键词查询参数
     * @return 标准分页台账结果
     */
    public PageResult<MfaAdminRecordVO> pageAdminRecords(MfaAdminPageQuery query) {
        AdminActor actor = accessSupport.requireAdminActor();
        Page<ExtUserMfa> mpPage = PageUtil.toUnsortedPage(query, true, MAX_ADMIN_PAGE_SIZE);

        // 1. 可选关键词先通过 system-api 有界检索候选用户 ID，严禁越界 JOIN sys_user
        List<Long> filterUserIds = null;
        if (query != null && StringUtils.hasText(query.getKeyword())) {
            List<RecipientUserDTO> candidates = remoteRecipientService.listActiveUserOptions(
                    actor.effectiveTenantId(),
                    query.getKeyword().trim(),
                    KEYWORD_CANDIDATE_LIMIT
            );
            if (CollectionUtils.isEmpty(candidates)) {
                return PageResult.empty(mpPage.getCurrent(), mpPage.getSize());
            }
            filterUserIds = candidates.stream()
                    .map(RecipientUserDTO::getUserId)
                    .filter(Objects::nonNull)
                    .distinct()
                    .toList();
            if (filterUserIds.isEmpty()) {
                return PageResult.empty(mpPage.getCurrent(), mpPage.getSize());
            }
        }

        // 2. 主表分页查询并批量补齐用户展示字段与剩余恢复码计数（消除 N+1 查询）
        Page<ExtUserMfa> entityPage = credentialStorageService.pageActiveCredentials(
                actor.effectiveTenantId(),
                mpPage,
                filterUserIds
        );
        List<ExtUserMfa> records = entityPage.getRecords();
        if (CollectionUtils.isEmpty(records)) {
            return PageUtil.toPageResult(entityPage, item -> toEmptyRecordVO());
        }

        List<Long> pageUserIds = records.stream()
                .map(ExtUserMfa::getUserId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        Map<Long, RecipientUserDTO> userMap = indexUsersById(
                remoteRecipientService.listUsersByIds(actor.effectiveTenantId(), pageUserIds)
        );
        Map<Long, Integer> remainingCountMap = credentialStorageService.countUnusedRecoveryCodesBatch(
                actor.effectiveTenantId(),
                pageUserIds
        );

        return PageUtil.toPageResult(entityPage, row -> {
            RecipientUserDTO user = userMap.get(row.getUserId());
            int remaining = remainingCountMap.getOrDefault(row.getUserId(), 0);
            return MfaAdminRecordVO.builder()
                    .userId(row.getUserId())
                    .username(user != null ? user.getUsername() : null)
                    .nickname(user != null ? user.getNickname() : null)
                    .deptName(user != null ? user.getDeptName() : null)
                    .boundTime(row.getBoundTime())
                    .lastVerifiedTime(row.getLastVerifiedTime())
                    .recoveryRegeneratedTime(row.getRecoveryRegeneratedTime())
                    .remainingRecoveryCodes(remaining)
                    .build();
        });
    }

    /**
     * 在当前工作生效租户下紧急重置指定用户的 MFA 绑定、清理其恢复码与防重放水位，并强退其全部在线会话。
     *
     * @param targetUserId 目标用户主键
     */
    public void resetUserMfa(Long targetUserId) {
        if (targetUserId == null || targetUserId <= 0L) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "目标用户主键非法");
        }
        AdminActor actor = accessSupport.requireAdminActor();

        // 1. 禁止管理员在台账中重置自身 MFA（引导前往个人中心校验本人凭据）
        if (Objects.equals(targetUserId, actor.userId())
                && Objects.equals(actor.effectiveTenantId(), actor.ownerTenantId())) {
            throw new BusinessException(ExtAuthMfaResultCode.MFA_ADMIN_SELF_RESET_FORBIDDEN);
        }

        // 2. 校验目标用户存在于当前工作生效租户内并核查平台超管越权保护
        AdminAuthUserDTO targetUser = remoteUserService.getAuthUserById(actor.effectiveTenantId(), targetUserId);
        if (targetUser == null) {
            throw new BusinessException(ExtAuthMfaResultCode.MFA_TARGET_USER_NOT_FOUND);
        }
        List<String> targetRoles = safeList(
                remotePermissionService.getRoleKeysByUserId(actor.effectiveTenantId(), targetUserId)
        );
        if (targetRoles.contains(SolidConstants.SUPER_ADMIN_ROLE) && !isPlatformSuperAdmin(actor)) {
            throw new BusinessException(ExtAuthMfaResultCode.MFA_ADMIN_RESET_SUPER_ADMIN_FORBIDDEN);
        }

        // 3. 事务清理凭据与防重放状态，随后强退目标用户在线会话
        credentialStorageService.resetUserCredentials(actor.effectiveTenantId(), targetUserId);
        String compositeLoginId = LoginHelper.buildCompositeLoginId(
                String.valueOf(actor.effectiveTenantId()),
                String.valueOf(targetUserId)
        );
        LoginHelper.logoutByLoginType(SolidConstants.ADMIN_LOGIN_TYPE, compositeLoginId);
    }

    private boolean isPlatformSuperAdmin(AdminActor actor) {
        if (!Objects.equals(actor.ownerTenantId(), SolidConstants.PLATFORM_TENANT_ID)) {
            return false;
        }
        List<String> operatorRoles = safeList(
                remotePermissionService.getRoleKeysByUserId(actor.ownerTenantId(), actor.userId())
        );
        return operatorRoles.contains(SolidConstants.SUPER_ADMIN_ROLE);
    }

    private static Map<Long, RecipientUserDTO> indexUsersById(List<RecipientUserDTO> users) {
        if (CollectionUtils.isEmpty(users)) {
            return Collections.emptyMap();
        }
        Map<Long, RecipientUserDTO> map = new LinkedHashMap<>(users.size());
        for (RecipientUserDTO user : users) {
            if (user != null && user.getUserId() != null) {
                map.putIfAbsent(user.getUserId(), user);
            }
        }
        return map;
    }

    private static List<String> safeList(List<String> values) {
        return CollectionUtils.isEmpty(values) ? Collections.emptyList() : values;
    }

    private static MfaAdminRecordVO toEmptyRecordVO() {
        return MfaAdminRecordVO.builder().build();
    }
}
