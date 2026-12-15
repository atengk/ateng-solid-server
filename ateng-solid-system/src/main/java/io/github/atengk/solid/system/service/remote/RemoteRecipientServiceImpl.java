package io.github.atengk.solid.system.service.remote;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.system.api.dto.RecipientDeptOptionDTO;
import io.github.atengk.solid.system.api.dto.RecipientRoleOptionDTO;
import io.github.atengk.solid.system.api.dto.RecipientUserDTO;
import io.github.atengk.solid.system.api.service.RemoteRecipientService;
import io.github.atengk.solid.system.entity.SysDept;
import io.github.atengk.solid.system.entity.SysRole;
import io.github.atengk.solid.system.entity.SysUser;
import io.github.atengk.solid.system.mapper.SysDeptMapper;
import io.github.atengk.solid.system.mapper.SysRoleMapper;
import io.github.atengk.solid.system.mapper.SysUserMapper;
import io.github.atengk.solid.system.mapper.SysUserRoleMapper;
import io.github.atengk.solid.system.support.SystemContextSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.CollectionUtils;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;

/**
 * 收件人与组织架构只读查询及有界人群展开跨模块远程服务实现。
 * <p>
 * 全链路绕开 {@code @DataScope} 数据范围权限限制并显式隔离 {@code tenant_id}，
 * 保障匿名调度、消息发布人与跨租户视角均可在指定租户边界内完成只读选项与受控人群展开。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-05
 */
@Service
@RequiredArgsConstructor
public class RemoteRecipientServiceImpl implements RemoteRecipientService {

    /**
     * 与全局 MyBatis-Plus {@code pagination.max-limit=500} 对齐的单批查询上限
     */
    private static final int DB_BATCH_SIZE = 500;

    private final SysDeptMapper sysDeptMapper;
    private final SysRoleMapper sysRoleMapper;
    private final SysUserMapper sysUserMapper;
    private final SysUserRoleMapper sysUserRoleMapper;

    @Override
    public List<RecipientDeptOptionDTO> listActiveDeptOptions(Long tenantId) {
        if (tenantId == null) {
            return Collections.emptyList();
        }
        List<SysDept> activeDepts = runScopedRead(tenantId, () -> sysDeptMapper.selectList(
                Wrappers.<SysDept>lambdaQuery()
                        .select(SysDept::getId, SysDept::getParentId, SysDept::getDeptName,
                                SysDept::getSort, SysDept::getLeaderUserId)
                        .eq(SysDept::getTenantId, tenantId)
                        .eq(SysDept::getStatus, CommonStatusEnum.NORMAL.getCode())
                        .orderByAsc(SysDept::getSort)
                        .orderByAsc(SysDept::getId)
        ));
        if (CollectionUtils.isEmpty(activeDepts)) {
            return Collections.emptyList();
        }
        return buildDeptOptionTree(activeDepts);
    }

    @Override
    public List<RecipientRoleOptionDTO> listActiveRoleOptions(Long tenantId) {
        if (tenantId == null) {
            return Collections.emptyList();
        }
        List<SysRole> roles = runScopedRead(tenantId, () -> sysRoleMapper.selectList(
                Wrappers.<SysRole>lambdaQuery()
                        .select(SysRole::getId, SysRole::getRoleName, SysRole::getRoleKey, SysRole::getSort)
                        .eq(SysRole::getTenantId, tenantId)
                        .eq(SysRole::getStatus, CommonStatusEnum.NORMAL.getCode())
                        .orderByAsc(SysRole::getSort)
                        .orderByAsc(SysRole::getId)
        ));
        if (CollectionUtils.isEmpty(roles)) {
            return Collections.emptyList();
        }
        boolean includeSuperAdmin = SolidConstants.PLATFORM_TENANT_ID.equals(tenantId);
        List<RecipientRoleOptionDTO> options = new ArrayList<>(roles.size());
        for (SysRole role : roles) {
            if (!includeSuperAdmin && SolidConstants.SUPER_ADMIN_ROLE.equalsIgnoreCase(role.getRoleKey())) {
                continue;
            }
            options.add(RecipientRoleOptionDTO.builder()
                    .id(role.getId())
                    .roleName(role.getRoleName())
                    .roleKey(role.getRoleKey())
                    .sort(role.getSort())
                    .build());
        }
        return options.isEmpty() ? Collections.emptyList() : List.copyOf(options);
    }

    @Override
    public List<RecipientUserDTO> listActiveUserOptions(Long tenantId, String keyword, int limit) {
        if (tenantId == null || limit <= 0) {
            return Collections.emptyList();
        }
        int effectiveLimit = Math.min(limit, DB_BATCH_SIZE);
        String likeKeyword = SystemContextSupport.toLikeContainsPattern(keyword);
        Page<SysUser> page = runScopedRead(tenantId, () -> sysUserMapper.selectActiveRecipientUserOptions(
                new Page<>(1, effectiveLimit, false),
                tenantId,
                CommonStatusEnum.NORMAL.getCode(),
                likeKeyword
        ));
        List<SysUser> users = page != null ? page.getRecords() : Collections.emptyList();
        return toRecipientUserList(tenantId, users);
    }

    @Override
    public List<RecipientUserDTO> listUsersByIds(Long tenantId, List<Long> userIds) {
        if (tenantId == null || CollectionUtils.isEmpty(userIds)) {
            return Collections.emptyList();
        }
        List<Long> cleanIds = normalizePositiveIds(userIds);
        if (cleanIds.isEmpty()) {
            return Collections.emptyList();
        }
        List<SysUser> collectedUsers = new ArrayList<>(cleanIds.size());
        runScopedRead(tenantId, () -> {
            for (List<Long> chunk : partitionList(cleanIds, DB_BATCH_SIZE)) {
                List<SysUser> batch = sysUserMapper.selectRecipientUserSummariesByIds(tenantId, chunk);
                if (!CollectionUtils.isEmpty(batch)) {
                    collectedUsers.addAll(batch);
                }
            }
            return null;
        });
        if (collectedUsers.isEmpty()) {
            return Collections.emptyList();
        }
        Map<Long, SysUser> byId = new LinkedHashMap<>(collectedUsers.size());
        for (SysUser user : collectedUsers) {
            if (user != null && user.getId() != null) {
                byId.putIfAbsent(user.getId(), user);
            }
        }
        List<SysUser> ordered = new ArrayList<>(cleanIds.size());
        for (Long id : cleanIds) {
            SysUser user = byId.get(id);
            if (user != null) {
                ordered.add(user);
            }
        }
        return toRecipientUserList(tenantId, ordered);
    }

    @Override
    public List<Long> resolveActiveUserIdsByDeptIds(Long tenantId, List<Long> deptIds, int limit) {
        if (tenantId == null || limit <= 0 || CollectionUtils.isEmpty(deptIds)) {
            return Collections.emptyList();
        }
        List<Long> targetRoots = normalizePositiveIds(deptIds);
        if (targetRoots.isEmpty()) {
            return Collections.emptyList();
        }
        return runScopedRead(tenantId, () -> {
            List<Long> expandedDeptIds = expandActiveDeptSubtreeIds(tenantId, targetRoots);
            if (expandedDeptIds.isEmpty()) {
                return Collections.emptyList();
            }
            return collectKeysetActiveUserIds(
                    expandedDeptIds,
                    limit,
                    (chunk, batchLimitAfter) -> sysUserMapper.selectActiveUserIdsByDeptIdsAfter(
                            new Page<>(1, batchLimitAfter.batchSize(), false),
                            tenantId,
                            CommonStatusEnum.NORMAL.getCode(),
                            chunk,
                            batchLimitAfter.afterId()
                    )
            );
        });
    }

    @Override
    public List<Long> resolveActiveUserIdsByRoleIds(Long tenantId, List<Long> roleIds, int limit) {
        if (tenantId == null || limit <= 0 || CollectionUtils.isEmpty(roleIds)) {
            return Collections.emptyList();
        }
        List<Long> cleanRoleIds = normalizePositiveIds(roleIds);
        if (cleanRoleIds.isEmpty()) {
            return Collections.emptyList();
        }
        return runScopedRead(tenantId, () -> collectKeysetActiveUserIds(
                cleanRoleIds,
                limit,
                (chunk, batchLimitAfter) -> sysUserRoleMapper.selectActiveUserIdsByRoleIdsAfter(
                        new Page<>(1, batchLimitAfter.batchSize(), false),
                        tenantId,
                        CommonStatusEnum.NORMAL.getCode(),
                        chunk,
                        batchLimitAfter.afterId()
                )
        ));
    }

    @Override
    public List<Long> resolveActiveUserIdsByUserIds(Long tenantId, List<Long> userIds, int limit) {
        if (tenantId == null || limit <= 0 || CollectionUtils.isEmpty(userIds)) {
            return Collections.emptyList();
        }
        List<Long> cleanIds = normalizePositiveIds(userIds);
        if (cleanIds.isEmpty()) {
            return Collections.emptyList();
        }
        Set<Long> validIds = new HashSet<>(Math.min(cleanIds.size(), limit));
        runScopedRead(tenantId, () -> {
            for (List<Long> chunk : partitionList(cleanIds, DB_BATCH_SIZE)) {
                List<Long> activeBatch = sysUserMapper.selectActiveUserIdsByIds(
                        tenantId,
                        CommonStatusEnum.NORMAL.getCode(),
                        chunk
                );
                if (!CollectionUtils.isEmpty(activeBatch)) {
                    validIds.addAll(activeBatch);
                }
                if (validIds.size() >= limit) {
                    break;
                }
            }
            return null;
        });
        if (validIds.isEmpty()) {
            return Collections.emptyList();
        }
        List<Long> ordered = new ArrayList<>(Math.min(validIds.size(), limit));
        for (Long id : cleanIds) {
            if (validIds.contains(id)) {
                ordered.add(id);
                if (ordered.size() >= limit) {
                    break;
                }
            }
        }
        return ordered.isEmpty() ? Collections.emptyList() : List.copyOf(ordered);
    }

    @Override
    public Long resolveDeptLeaderUserId(Long tenantId, Long deptId) {
        if (tenantId == null || deptId == null || deptId <= 0L) {
            return null;
        }
        return runScopedRead(tenantId, () ->
                RecipientOrgHierarchySupport.resolveDeptLeaderUserId(tenantId, deptId, sysDeptMapper, sysUserMapper)
        );
    }

    @Override
    public List<Long> resolveReportingLineLeaderIds(
            Long tenantId,
            Long userId,
            int maxDepth,
            boolean skipSelf,
            boolean skipEmptyUpward
    ) {
        if (tenantId == null || userId == null || userId <= 0L || maxDepth <= 0) {
            return Collections.emptyList();
        }
        return runScopedRead(tenantId, () ->
                RecipientOrgHierarchySupport.resolveReportingLineLeaderIds(
                        tenantId, userId, maxDepth, skipSelf, skipEmptyUpward,
                        sysDeptMapper, sysUserMapper, DB_BATCH_SIZE
                )
        );
    }

    private List<Long> collectKeysetActiveUserIds(
            List<Long> filterIds,
            int limit,
            BiFunction<List<Long>, KeysetBatchQuery, Page<Long>> pageLoader
    ) {
        Set<Long> collected = new LinkedHashSet<>(Math.min(limit, DB_BATCH_SIZE));
        for (List<Long> chunk : partitionList(filterIds, DB_BATCH_SIZE)) {
            Long afterId = null;
            while (collected.size() < limit) {
                int remaining = limit - collected.size();
                int batchSize = Math.min(remaining, DB_BATCH_SIZE);
                Page<Long> page = pageLoader.apply(chunk, new KeysetBatchQuery(batchSize, afterId));
                List<Long> records = page != null ? page.getRecords() : Collections.emptyList();
                if (CollectionUtils.isEmpty(records)) {
                    break;
                }
                for (Long userId : records) {
                    if (userId != null) {
                        collected.add(userId);
                        if (collected.size() >= limit) {
                            break;
                        }
                    }
                }
                if (records.size() < batchSize) {
                    break;
                }
                Long lastRecord = records.get(records.size() - 1);
                if (lastRecord == null || lastRecord.equals(afterId)) {
                    break;
                }
                afterId = lastRecord;
            }
            if (collected.size() >= limit) {
                break;
            }
        }
        return collected.isEmpty() ? Collections.emptyList() : List.copyOf(collected);
    }

    private List<Long> expandActiveDeptSubtreeIds(Long tenantId, List<Long> targetRootIds) {
        List<SysDept> activeDepts = sysDeptMapper.selectList(
                Wrappers.<SysDept>lambdaQuery()
                        .select(SysDept::getId, SysDept::getParentId)
                        .eq(SysDept::getTenantId, tenantId)
                        .eq(SysDept::getStatus, CommonStatusEnum.NORMAL.getCode())
        );
        if (CollectionUtils.isEmpty(activeDepts)) {
            return Collections.emptyList();
        }
        Set<Long> activeIdSet = new HashSet<>(activeDepts.size());
        Map<Long, List<Long>> childrenByParent = new HashMap<>();
        for (SysDept dept : activeDepts) {
            if (dept.getId() == null) {
                continue;
            }
            activeIdSet.add(dept.getId());
            if (dept.getParentId() != null) {
                childrenByParent.computeIfAbsent(dept.getParentId(), key -> new ArrayList<>()).add(dept.getId());
            }
        }
        Set<Long> visited = new LinkedHashSet<>();
        Deque<Long> queue = new ArrayDeque<>();
        for (Long rootId : targetRootIds) {
            if (activeIdSet.contains(rootId) && visited.add(rootId)) {
                queue.add(rootId);
            }
        }
        while (!queue.isEmpty()) {
            Long current = queue.poll();
            List<Long> children = childrenByParent.get(current);
            if (children == null) {
                continue;
            }
            for (Long childId : children) {
                if (visited.add(childId)) {
                    queue.add(childId);
                }
            }
        }
        return visited.isEmpty() ? Collections.emptyList() : List.copyOf(visited);
    }

    private List<RecipientUserDTO> toRecipientUserList(Long tenantId, List<SysUser> users) {
        if (CollectionUtils.isEmpty(users)) {
            return Collections.emptyList();
        }
        Map<Long, String> deptNameMap = batchLoadDeptNames(tenantId, users);
        List<RecipientUserDTO> result = new ArrayList<>(users.size());
        for (SysUser user : users) {
            Long deptId = user.getDeptId();
            result.add(RecipientUserDTO.builder()
                    .userId(user.getId())
                    .username(user.getUsername())
                    .nickname(user.getNickname())
                    .deptId(deptId)
                    .deptName(deptId != null ? deptNameMap.get(deptId) : null)
                    .build());
        }
        return List.copyOf(result);
    }

    private Map<Long, String> batchLoadDeptNames(Long tenantId, List<SysUser> users) {
        Set<Long> deptIds = new LinkedHashSet<>();
        for (SysUser user : users) {
            if (user.getDeptId() != null && user.getDeptId() > 0L) {
                deptIds.add(user.getDeptId());
            }
        }
        if (deptIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<Long> deptIdList = List.copyOf(deptIds);
        Map<Long, String> deptNameMap = new LinkedHashMap<>(deptIdList.size());
        runScopedRead(tenantId, () -> {
            for (List<Long> chunk : partitionList(deptIdList, DB_BATCH_SIZE)) {
                List<SysDept> depts = sysDeptMapper.selectList(
                        Wrappers.<SysDept>lambdaQuery()
                                .select(SysDept::getId, SysDept::getDeptName)
                                .eq(SysDept::getTenantId, tenantId)
                                .in(SysDept::getId, chunk)
                );
                if (!CollectionUtils.isEmpty(depts)) {
                    for (SysDept dept : depts) {
                        deptNameMap.put(dept.getId(), dept.getDeptName());
                    }
                }
            }
            return null;
        });
        return deptNameMap.isEmpty() ? Collections.emptyMap() : deptNameMap;
    }

    private static List<RecipientDeptOptionDTO> buildDeptOptionTree(List<SysDept> depts) {
        Set<Long> presentIds = new HashSet<>(depts.size());
        Map<Long, List<SysDept>> childrenByParent = new LinkedHashMap<>();
        for (SysDept dept : depts) {
            if (dept.getId() != null) {
                presentIds.add(dept.getId());
            }
        }
        List<SysDept> roots = new ArrayList<>();
        for (SysDept dept : depts) {
            Long parentId = dept.getParentId();
            if (parentId == null || parentId <= 0L || !presentIds.contains(parentId)) {
                roots.add(dept);
            } else {
                childrenByParent.computeIfAbsent(parentId, key -> new ArrayList<>()).add(dept);
            }
        }
        Set<Long> visited = new HashSet<>(depts.size());
        List<RecipientDeptOptionDTO> tree = new ArrayList<>(roots.size());
        for (SysDept root : roots) {
            if (root.getId() != null && visited.add(root.getId())) {
                tree.add(assembleDeptNode(root, childrenByParent, visited));
            }
        }
        return tree.isEmpty() ? Collections.emptyList() : List.copyOf(tree);
    }

    private static RecipientDeptOptionDTO assembleDeptNode(
            SysDept node,
            Map<Long, List<SysDept>> childrenByParent,
            Set<Long> visited
    ) {
        List<SysDept> rawChildren = childrenByParent.get(node.getId());
        List<RecipientDeptOptionDTO> children = Collections.emptyList();
        if (!CollectionUtils.isEmpty(rawChildren)) {
            List<RecipientDeptOptionDTO> assembled = new ArrayList<>(rawChildren.size());
            for (SysDept child : rawChildren) {
                if (child.getId() != null && visited.add(child.getId())) {
                    assembled.add(assembleDeptNode(child, childrenByParent, visited));
                }
            }
            if (!assembled.isEmpty()) {
                children = List.copyOf(assembled);
            }
        }
        return RecipientDeptOptionDTO.builder()
                .id(node.getId())
                .parentId(node.getParentId())
                .deptName(node.getDeptName())
                .sort(node.getSort())
                .leaderUserId(node.getLeaderUserId())
                .children(children)
                .build();
    }

    private static List<Long> normalizePositiveIds(List<Long> rawIds) {
        Set<Long> deduped = new LinkedHashSet<>(rawIds.size());
        for (Long id : rawIds) {
            if (id != null && id > 0L) {
                deduped.add(id);
            }
        }
        return deduped.isEmpty() ? Collections.emptyList() : List.copyOf(deduped);
    }

    private static <T> List<List<T>> partitionList(List<T> source, int chunkSize) {
        if (source.size() <= chunkSize) {
            return List.of(source);
        }
        List<List<T>> partitions = new ArrayList<>((source.size() + chunkSize - 1) / chunkSize);
        for (int i = 0; i < source.size(); i += chunkSize) {
            partitions.add(source.subList(i, Math.min(i + chunkSize, source.size())));
        }
        return partitions;
    }

    private static <T> T runScopedRead(Long tenantId, java.util.function.Supplier<T> action) {
        return DataPermissionContextHolder.runWithoutPermission(
                () -> TenantContextHolder.runWithTenant(tenantId, action::get)
        );
    }

    private record KeysetBatchQuery(int batchSize, Long afterId) {
    }
}
