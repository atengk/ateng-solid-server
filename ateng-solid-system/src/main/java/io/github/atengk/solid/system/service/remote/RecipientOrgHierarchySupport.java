package io.github.atengk.solid.system.service.remote;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.system.entity.SysDept;
import io.github.atengk.solid.system.entity.SysUser;
import io.github.atengk.solid.system.mapper.SysDeptMapper;
import io.github.atengk.solid.system.mapper.SysUserMapper;
import org.springframework.util.CollectionUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 组织部门负责人与连续汇报线解析无状态协作者（一次性索引租户部门树、防环上溯并复用批量在职用户核验）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
final class RecipientOrgHierarchySupport {

    static final int MAX_REPORTING_LINE_DEPTH = 10;

    private RecipientOrgHierarchySupport() {
    }

    static Long resolveDeptLeaderUserId(
            Long tenantId,
            Long deptId,
            SysDeptMapper sysDeptMapper,
            SysUserMapper sysUserMapper
    ) {
        if (tenantId == null || deptId == null || deptId <= 0L) {
            return null;
        }
        SysDept dept = sysDeptMapper.selectOne(
                Wrappers.<SysDept>lambdaQuery()
                        .select(SysDept::getId, SysDept::getLeaderUserId)
                        .eq(SysDept::getTenantId, tenantId)
                        .eq(SysDept::getId, deptId)
                        .eq(SysDept::getStatus, CommonStatusEnum.NORMAL.getCode())
        );
        if (dept == null || dept.getLeaderUserId() == null || dept.getLeaderUserId() <= 0L) {
            return null;
        }
        Long leaderUserId = dept.getLeaderUserId();
        List<Long> activeUsers = sysUserMapper.selectActiveUserIdsByIds(
                tenantId,
                CommonStatusEnum.NORMAL.getCode(),
                List.of(leaderUserId)
        );
        return activeUsers != null && activeUsers.contains(leaderUserId) ? leaderUserId : null;
    }

    static List<Long> resolveReportingLineLeaderIds(
            Long tenantId,
            Long userId,
            int maxDepth,
            boolean skipSelf,
            boolean skipEmptyUpward,
            SysDeptMapper sysDeptMapper,
            SysUserMapper sysUserMapper,
            int dbBatchSize
    ) {
        if (tenantId == null || userId == null || userId <= 0L || maxDepth <= 0) {
            return Collections.emptyList();
        }
        int effectiveMaxDepth = Math.min(maxDepth, MAX_REPORTING_LINE_DEPTH);

        // 1. 核验起始用户在当前租户有效启用且已绑定所属部门
        SysUser startUser = sysUserMapper.selectOne(
                Wrappers.<SysUser>lambdaQuery()
                        .select(SysUser::getId, SysUser::getDeptId)
                        .eq(SysUser::getTenantId, tenantId)
                        .eq(SysUser::getId, userId)
                        .eq(SysUser::getStatus, CommonStatusEnum.NORMAL.getCode())
        );
        if (startUser == null || startUser.getDeptId() == null || startUser.getDeptId() <= 0L) {
            return Collections.emptyList();
        }

        // 2. 一次性加载当前租户部门索引，避免逐级递归上溯引发 N+1 查询
        List<SysDept> tenantDepts = sysDeptMapper.selectList(
                Wrappers.<SysDept>lambdaQuery()
                        .select(SysDept::getId, SysDept::getParentId, SysDept::getLeaderUserId, SysDept::getStatus)
                        .eq(SysDept::getTenantId, tenantId)
        );
        if (CollectionUtils.isEmpty(tenantDepts)) {
            return Collections.emptyList();
        }
        Map<Long, SysDept> deptById = new HashMap<>(tenantDepts.size());
        for (SysDept dept : tenantDepts) {
            if (dept != null && dept.getId() != null) {
                deptById.put(dept.getId(), dept);
            }
        }

        // 3. 沿 parentId 防环构建从近及远祖先部门链并收集潜在负责人主键
        List<SysDept> ancestorChain = new ArrayList<>();
        Set<Long> candidateLeaderIds = new LinkedHashSet<>();
        Set<Long> visitedDepts = new HashSet<>();
        Long currentDeptId = startUser.getDeptId();
        Integer normalCode = CommonStatusEnum.NORMAL.getCode();
        while (currentDeptId != null && currentDeptId > 0L && visitedDepts.add(currentDeptId)) {
            SysDept dept = deptById.get(currentDeptId);
            if (dept == null) {
                break;
            }
            ancestorChain.add(dept);
            if (normalCode.equals(dept.getStatus())
                    && dept.getLeaderUserId() != null
                    && dept.getLeaderUserId() > 0L) {
                candidateLeaderIds.add(dept.getLeaderUserId());
            }
            currentDeptId = dept.getParentId();
        }
        if (candidateLeaderIds.isEmpty()) {
            return Collections.emptyList();
        }

        // 4. 批量核验潜在负责人在当前租户下的在职未删状态
        Set<Long> activeLeaderIds = loadActiveUserIdSet(tenantId, List.copyOf(candidateLeaderIds), sysUserMapper, dbBatchSize);

        // 5. 依序筛选祖先负责人，应用 skipEmptyUpward 与 skipSelf 规则并按上限截断去重
        Set<Long> resolved = new LinkedHashSet<>(effectiveMaxDepth);
        for (SysDept dept : ancestorChain) {
            Long leaderId = normalCode.equals(dept.getStatus()) ? dept.getLeaderUserId() : null;
            boolean validLeader = leaderId != null && leaderId > 0L && activeLeaderIds.contains(leaderId);
            if (!validLeader) {
                if (skipEmptyUpward) {
                    continue;
                }
                break;
            }
            if (skipSelf && userId.equals(leaderId)) {
                continue;
            }
            resolved.add(leaderId);
            if (resolved.size() >= effectiveMaxDepth) {
                break;
            }
        }
        return resolved.isEmpty() ? Collections.emptyList() : List.copyOf(resolved);
    }

    private static Set<Long> loadActiveUserIdSet(
            Long tenantId,
            List<Long> candidateIds,
            SysUserMapper sysUserMapper,
            int dbBatchSize
    ) {
        Set<Long> activeIds = new HashSet<>(candidateIds.size());
        Integer normalCode = CommonStatusEnum.NORMAL.getCode();
        int step = Math.max(1, dbBatchSize);
        for (int i = 0; i < candidateIds.size(); i += step) {
            List<Long> chunk = candidateIds.subList(i, Math.min(i + step, candidateIds.size()));
            List<Long> batch = sysUserMapper.selectActiveUserIdsByIds(tenantId, normalCode, chunk);
            if (!CollectionUtils.isEmpty(batch)) {
                activeIds.addAll(batch);
            }
        }
        return activeIds;
    }
}
