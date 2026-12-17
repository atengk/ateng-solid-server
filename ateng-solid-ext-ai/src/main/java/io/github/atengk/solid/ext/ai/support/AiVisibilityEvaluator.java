package io.github.atengk.solid.ext.ai.support;

import io.github.atengk.solid.ext.ai.enums.AiVisibilityScope;
import io.github.atengk.solid.system.api.dto.RecipientDeptOptionDTO;
import io.github.atengk.solid.system.api.dto.RecipientRoleOptionDTO;
import io.github.atengk.solid.system.api.dto.RecipientUserDTO;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import io.github.atengk.solid.system.api.service.RemoteRecipientService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 知识库与企业助手租户内三档可见性范围统一求值器（零 Servlet 依赖，支持子部门继承可见与私有严格隔离）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RequiredArgsConstructor
public class AiVisibilityEvaluator {

    private final ObjectProvider<RemoteRecipientService> recipientServiceProvider;
    private final ObjectProvider<RemotePermissionService> permissionServiceProvider;

    /**
     * 一次解析指定操作人在当前生效工作租户内的归属部门及祖先链、启用角色主键集合，避免分页或列表 N+1 查询。
     *
     * @param tenantId   生效工作租户主键
     * @param userId     操作人用户主键
     * @param superAdmin 是否平台超级管理员
     * @return 用户可见性求值上下文
     */
    public UserVisibilityContext resolveUserScope(Long tenantId, Long userId, boolean superAdmin) {
        if (tenantId == null || userId == null || userId <= 0L) {
            return new UserVisibilityContext(tenantId, userId, superAdmin, null, Collections.emptySet(), Collections.emptySet());
        }
        RemoteRecipientService recipientService = recipientServiceProvider != null
                ? recipientServiceProvider.getIfAvailable()
                : null;
        RemotePermissionService permissionService = permissionServiceProvider != null
                ? permissionServiceProvider.getIfAvailable()
                : null;

        Long deptId = null;
        Set<Long> deptAndAncestors = Collections.emptySet();
        if (recipientService != null) {
            List<RecipientUserDTO> users = recipientService.listUsersByIds(tenantId, List.of(userId));
            if (!CollectionUtils.isEmpty(users)) {
                deptId = users.get(0).getDeptId();
            }
            if (deptId != null && deptId > 0L) {
                deptAndAncestors = resolveDeptAndAncestors(deptId, recipientService.listActiveDeptOptions(tenantId));
            }
        }

        Set<Long> roleIds = Collections.emptySet();
        if (recipientService != null && permissionService != null) {
            List<String> roleKeys = permissionService.getRoleKeysByUserId(tenantId, userId);
            if (!CollectionUtils.isEmpty(roleKeys)) {
                List<RecipientRoleOptionDTO> roleOptions = recipientService.listActiveRoleOptions(tenantId);
                if (!CollectionUtils.isEmpty(roleOptions)) {
                    Set<String> keySet = new HashSet<>(roleKeys);
                    Set<Long> matchedRoleIds = new HashSet<>();
                    for (RecipientRoleOptionDTO option : roleOptions) {
                        if (option.getId() != null && option.getRoleKey() != null && keySet.contains(option.getRoleKey())) {
                            matchedRoleIds.add(option.getId());
                        }
                    }
                    roleIds = matchedRoleIds.isEmpty() ? Collections.emptySet() : Set.copyOf(matchedRoleIds);
                }
            }
        }

        return new UserVisibilityContext(tenantId, userId, superAdmin, deptId, deptAndAncestors, roleIds);
    }

    /**
     * 判定某项租户资源（知识库或助手）对当前用户上下文是否可见（严格守住租户边界与 PRIVATE 个人排他边界）。
     *
     * @param context          用户可见性上下文
     * @param resourceTenantId 资源所属租户主键
     * @param visibilityScope  可见性策略字符串
     * @param authorizedDepts  授权部门 ID 集合
     * @param authorizedRoles  授权角色 ID 集合
     * @param ownerUserId      资源归属人用户主键
     * @return 是否允许访问或消费
     */
    public boolean isVisible(
            UserVisibilityContext context,
            Long resourceTenantId,
            String visibilityScope,
            List<Long> authorizedDepts,
            List<Long> authorizedRoles,
            Long ownerUserId
    ) {
        if (context == null || resourceTenantId == null || !Objects.equals(context.tenantId(), resourceTenantId)) {
            return false;
        }
        AiVisibilityScope scope = parseScopeOrDefault(visibilityScope);
        if (scope == AiVisibilityScope.PRIVATE) {
            return ownerUserId != null && Objects.equals(ownerUserId, context.userId());
        }
        if (scope == AiVisibilityScope.ALL_TENANT) {
            return true;
        }
        // SPECIFIED_DEPT_ROLE：归属人自身、平台超级管理员，或命中所授权部门/上级部门/角色之一
        if (ownerUserId != null && Objects.equals(ownerUserId, context.userId())) {
            return true;
        }
        if (context.superAdmin()) {
            return true;
        }
        if (!CollectionUtils.isEmpty(authorizedDepts) && !context.deptAndAncestorIds().isEmpty()) {
            for (Long deptId : authorizedDepts) {
                if (context.deptAndAncestorIds().contains(deptId)) {
                    return true;
                }
            }
        }
        if (!CollectionUtils.isEmpty(authorizedRoles) && !context.roleIds().isEmpty()) {
            for (Long roleId : authorizedRoles) {
                if (context.roleIds().contains(roleId)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 严格解析可见范围枚举（空白时回落 {@link AiVisibilityScope#ALL_TENANT}）。
     *
     * @param rawScope 原始字符串
     * @return 可见范围枚举
     */
    public static AiVisibilityScope parseScopeOrDefault(String rawScope) {
        String trimmed = AiContextSupport.trimToNull(rawScope);
        if (trimmed == null) {
            return AiVisibilityScope.ALL_TENANT;
        }
        String upper = trimmed.toUpperCase(java.util.Locale.ROOT);
        for (AiVisibilityScope scope : AiVisibilityScope.values()) {
            if (scope.name().equals(upper)) {
                return scope;
            }
        }
        return AiVisibilityScope.ALL_TENANT;
    }

    private static Set<Long> resolveDeptAndAncestors(Long deptId, List<RecipientDeptOptionDTO> deptTree) {
        if (deptId == null || deptId <= 0L) {
            return Collections.emptySet();
        }
        if (CollectionUtils.isEmpty(deptTree)) {
            return Set.of(deptId);
        }
        Map<Long, Long> parentMap = new HashMap<>();
        collectDeptParents(deptTree, parentMap);
        Set<Long> result = new HashSet<>();
        Long cursor = deptId;
        int guard = 0;
        while (cursor != null && cursor > 0L && guard++ < 64) {
            if (!result.add(cursor)) {
                break;
            }
            cursor = parentMap.get(cursor);
        }
        return Set.copyOf(result);
    }

    private static void collectDeptParents(List<RecipientDeptOptionDTO> nodes, Map<Long, Long> parentMap) {
        if (CollectionUtils.isEmpty(nodes)) {
            return;
        }
        for (RecipientDeptOptionDTO node : nodes) {
            if (node == null || node.getId() == null) {
                continue;
            }
            parentMap.put(node.getId(), node.getParentId());
            if (!CollectionUtils.isEmpty(node.getChildren())) {
                collectDeptParents(node.getChildren(), parentMap);
            }
        }
    }

    /**
     * 当前用户的部门祖先链与角色主键解析快照。
     *
     * @param tenantId           工作租户主键
     * @param userId             当前用户主键
     * @param superAdmin         是否平台超级管理员
     * @param deptId             当前直属部门主键（可空）
     * @param deptAndAncestorIds 直属部门及其祖先部门主键集合
     * @param roleIds            有效角色主键集合
     */
    public record UserVisibilityContext(
            Long tenantId,
            Long userId,
            boolean superAdmin,
            Long deptId,
            Set<Long> deptAndAncestorIds,
            Set<Long> roleIds
    ) {
    }
}
