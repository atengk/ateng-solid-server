package io.github.atengk.solid.system.service.remote;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.system.api.dto.RecipientDeptOptionDTO;
import io.github.atengk.solid.system.api.dto.RecipientRoleOptionDTO;
import io.github.atengk.solid.system.api.dto.RecipientUserDTO;
import io.github.atengk.solid.system.entity.SysDept;
import io.github.atengk.solid.system.entity.SysRole;
import io.github.atengk.solid.system.entity.SysUser;
import io.github.atengk.solid.system.entity.SysUserRole;
import io.github.atengk.solid.system.mapper.SysDeptMapper;
import io.github.atengk.solid.system.mapper.SysRoleMapper;
import io.github.atengk.solid.system.mapper.SysUserMapper;
import io.github.atengk.solid.system.mapper.SysUserRoleMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link RemoteRecipientServiceImpl} 边界防御、超管角色隐藏与跨批次游标截断单元测试。
 *
 * @author Ateng
 * @since 2026-12-05
 */
class RemoteRecipientServiceImplTest {

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, SysDept.class);
        TableInfoHelper.initTableInfo(assistant, SysRole.class);
        TableInfoHelper.initTableInfo(assistant, SysUser.class);
        TableInfoHelper.initTableInfo(assistant, SysUserRole.class);
    }

    @AfterEach
    void clearTenant() {
        TenantContextHolder.clear();
    }

    @Test
    @DisplayName("空租户、空目标集或非正数上限时应快速返回空集合且不触发持久层访问")
    void shouldReturnEmptyListsOnInvalidInputsWithoutQueryingDb() {
        SysDeptMapper deptMapper = mock(SysDeptMapper.class);
        SysRoleMapper roleMapper = mock(SysRoleMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysUserRoleMapper userRoleMapper = mock(SysUserRoleMapper.class);
        RemoteRecipientServiceImpl service = new RemoteRecipientServiceImpl(
                deptMapper, roleMapper, userMapper, userRoleMapper
        );

        assertThat(service.listActiveDeptOptions(null)).isEmpty();
        assertThat(service.listActiveRoleOptions(null)).isEmpty();
        assertThat(service.listActiveUserOptions(null, "a", 10)).isEmpty();
        assertThat(service.listActiveUserOptions(2001L, "a", 0)).isEmpty();
        assertThat(service.listUsersByIds(2001L, List.of())).isEmpty();
        assertThat(service.resolveActiveUserIdsByDeptIds(2001L, List.of(-1L), 10)).isEmpty();
        assertThat(service.resolveActiveUserIdsByRoleIds(2001L, List.of(1L), 0)).isEmpty();
        assertThat(service.resolveActiveUserIdsByUserIds(2001L, null, 10)).isEmpty();
        assertThat(service.resolveDeptLeaderUserId(null, 100L)).isNull();
        assertThat(service.resolveDeptLeaderUserId(2001L, 0L)).isNull();
        assertThat(service.resolveReportingLineLeaderIds(null, 100L, 3, true, true)).isEmpty();
        assertThat(service.resolveReportingLineLeaderIds(2001L, -1L, 3, true, true)).isEmpty();
        assertThat(service.resolveReportingLineLeaderIds(2001L, 100L, 0, true, true)).isEmpty();

        verifyNoInteractions(deptMapper, roleMapper, userMapper, userRoleMapper);
    }

    @Test
    @DisplayName("非平台租户角色选项应隐藏 super_admin，部门选项树应屏蔽孤儿环并保留层级")
    void shouldHideSuperAdminRoleForNormalTenantAndBuildSafeDeptTree() {
        SysDeptMapper deptMapper = mock(SysDeptMapper.class);
        SysRoleMapper roleMapper = mock(SysRoleMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysUserRoleMapper userRoleMapper = mock(SysUserRoleMapper.class);
        RemoteRecipientServiceImpl service = new RemoteRecipientServiceImpl(
                deptMapper, roleMapper, userMapper, userRoleMapper
        );

        SysDept root = new SysDept();
        root.setId(100L);
        root.setParentId(0L);
        root.setDeptName("总部");
        root.setSort(1);
        root.setLeaderUserId(9001L);
        SysDept child = new SysDept();
        child.setId(101L);
        child.setParentId(100L);
        child.setDeptName("研发");
        child.setSort(2);
        child.setLeaderUserId(9002L);
        when(deptMapper.selectList(any())).thenReturn(List.of(root, child));

        List<RecipientDeptOptionDTO> depts = service.listActiveDeptOptions(2001L);
        assertThat(depts).singleElement().satisfies(node -> {
            assertThat(node.getId()).isEqualTo(100L);
            assertThat(node.getLeaderUserId()).isEqualTo(9001L);
            assertThat(node.getChildren()).singleElement().satisfies(sub -> {
                assertThat(sub.getId()).isEqualTo(101L);
                assertThat(sub.getLeaderUserId()).isEqualTo(9002L);
            });
        });

        SysRole superRole = new SysRole();
        superRole.setId(1L);
        superRole.setRoleKey(SolidConstants.SUPER_ADMIN_ROLE);
        superRole.setRoleName("超级管理员");
        superRole.setSort(0);
        SysRole bizRole = new SysRole();
        bizRole.setId(2L);
        bizRole.setRoleKey("tenant_admin");
        bizRole.setRoleName("租户管理员");
        bizRole.setSort(1);
        when(roleMapper.selectList(any())).thenReturn(List.of(superRole, bizRole));

        List<RecipientRoleOptionDTO> tenantRoles = service.listActiveRoleOptions(2001L);
        assertThat(tenantRoles).extracting(RecipientRoleOptionDTO::getRoleKey).containsExactly("tenant_admin");

        List<RecipientRoleOptionDTO> platformRoles = service.listActiveRoleOptions(SolidConstants.PLATFORM_TENANT_ID);
        assertThat(platformRoles).extracting(RecipientRoleOptionDTO::getRoleKey)
                .containsExactly(SolidConstants.SUPER_ADMIN_ROLE, "tenant_admin");
    }

    @Test
    @DisplayName("超出单批 500 上限的游标展开应跨批拼接并在命中 limit 时立即截断，同时正确填充用户摘要部门名称")
    void shouldPaginateBeyond500RowsAndTruncateAtLimit() {
        SysDeptMapper deptMapper = mock(SysDeptMapper.class);
        SysRoleMapper roleMapper = mock(SysRoleMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysUserRoleMapper userRoleMapper = mock(SysUserRoleMapper.class);
        RemoteRecipientServiceImpl service = new RemoteRecipientServiceImpl(
                deptMapper, roleMapper, userMapper, userRoleMapper
        );

        List<Long> firstBatch = new ArrayList<>(500);
        for (long i = 1; i <= 500; i++) {
            firstBatch.add(i);
        }
        Page<Long> firstPage = new Page<>(1, 500, false);
        firstPage.setRecords(firstBatch);

        Page<Long> secondPage = new Page<>(1, 5, false);
        secondPage.setRecords(List.of(501L, 502L, 503L, 504L, 505L));

        when(userRoleMapper.selectActiveUserIdsByRoleIdsAfter(
                any(), eq(2001L), eq(CommonStatusEnum.NORMAL.getCode()), eq(List.of(10L)), isNull()
        )).thenReturn(firstPage);
        when(userRoleMapper.selectActiveUserIdsByRoleIdsAfter(
                any(), eq(2001L), eq(CommonStatusEnum.NORMAL.getCode()), eq(List.of(10L)), eq(500L)
        )).thenReturn(secondPage);

        List<Long> resolved = service.resolveActiveUserIdsByRoleIds(2001L, List.of(10L), 505);
        assertThat(resolved).hasSize(505);
        assertThat(resolved.getFirst()).isEqualTo(1L);
        assertThat(resolved.getLast()).isEqualTo(505L);

        SysUser alice = new SysUser();
        alice.setId(2401L);
        alice.setUsername("alice");
        alice.setNickname("爱丽丝");
        alice.setDeptId(100L);
        when(userMapper.selectRecipientUserSummariesByIds(2001L, List.of(2401L))).thenReturn(List.of(alice));
        SysDept dept = new SysDept();
        dept.setId(100L);
        dept.setDeptName("研发一部");
        when(deptMapper.selectList(any())).thenReturn(List.of(dept));

        List<RecipientUserDTO> summaries = service.listUsersByIds(2001L, List.of(2401L));
        assertThat(summaries).singleElement().satisfies(dto -> {
            assertThat(dto.getUsername()).isEqualTo("alice");
            assertThat(dto.getDeptName()).isEqualTo("研发一部");
        });
    }

    @Test
    @DisplayName("部门负责人解析应校验部门启用且负责人在同租户在职未删")
    void shouldValidateActiveDeptAndInTenantLeaderOnResolveDeptLeaderUserId() {
        SysDeptMapper deptMapper = mock(SysDeptMapper.class);
        SysRoleMapper roleMapper = mock(SysRoleMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysUserRoleMapper userRoleMapper = mock(SysUserRoleMapper.class);
        RemoteRecipientServiceImpl service = new RemoteRecipientServiceImpl(
                deptMapper, roleMapper, userMapper, userRoleMapper
        );

        SysDept activeDept = new SysDept();
        activeDept.setId(100L);
        activeDept.setLeaderUserId(9001L);
        when(deptMapper.selectOne(any())).thenReturn(activeDept);
        when(userMapper.selectActiveUserIdsByIds(2001L, CommonStatusEnum.NORMAL.getCode(), List.of(9001L)))
                .thenReturn(List.of(9001L));
        assertThat(service.resolveDeptLeaderUserId(2001L, 100L)).isEqualTo(9001L);

        when(userMapper.selectActiveUserIdsByIds(2001L, CommonStatusEnum.NORMAL.getCode(), List.of(9001L)))
                .thenReturn(List.of());
        assertThat(service.resolveDeptLeaderUserId(2001L, 100L)).isNull();

        SysDept leaderlessDept = new SysDept();
        leaderlessDept.setId(101L);
        leaderlessDept.setLeaderUserId(null);
        when(deptMapper.selectOne(any())).thenReturn(leaderlessDept);
        assertThat(service.resolveDeptLeaderUserId(2001L, 101L)).isNull();

        when(deptMapper.selectOne(any())).thenReturn(null);
        assertThat(service.resolveDeptLeaderUserId(2001L, 102L)).isNull();
    }

    @Test
    @DisplayName("多级汇报线应一次性加载部门防环上溯，并准确执行 skipSelf、skipEmptyUpward 与上限 10 截断")
    void shouldResolveReportingLineSingleQueryWithCycleGuardSkipSelfAndEmptyUpward() {
        SysDeptMapper deptMapper = mock(SysDeptMapper.class);
        SysRoleMapper roleMapper = mock(SysRoleMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysUserRoleMapper userRoleMapper = mock(SysUserRoleMapper.class);
        RemoteRecipientServiceImpl service = new RemoteRecipientServiceImpl(
                deptMapper, roleMapper, userMapper, userRoleMapper
        );

        SysUser starter = new SysUser();
        starter.setId(5001L);
        starter.setDeptId(104L);
        when(userMapper.selectOne(any())).thenReturn(starter);

        // 部门树：104(负责人5001本人) -> 103(无负责人) -> 102(负责人停用5099) -> 101(停用部门,负责人5008) -> 100(有效负责人5002) -> 99(有效负责人5002去重) -> 98(环指回104,有效负责人5003)
        SysDept d104 = dept(104L, 103L, 5001L, CommonStatusEnum.NORMAL.getCode());
        SysDept d103 = dept(103L, 102L, null, CommonStatusEnum.NORMAL.getCode());
        SysDept d102 = dept(102L, 101L, 5099L, CommonStatusEnum.NORMAL.getCode());
        SysDept d101 = dept(101L, 100L, 5008L, CommonStatusEnum.DISABLED.getCode());
        SysDept d100 = dept(100L, 99L, 5002L, CommonStatusEnum.NORMAL.getCode());
        SysDept d99 = dept(99L, 98L, 5002L, CommonStatusEnum.NORMAL.getCode());
        SysDept d98 = dept(98L, 104L, 5003L, CommonStatusEnum.NORMAL.getCode());
        when(deptMapper.selectList(any())).thenReturn(List.of(d104, d103, d102, d101, d100, d99, d98));
        when(userMapper.selectActiveUserIdsByIds(eq(2001L), eq(CommonStatusEnum.NORMAL.getCode()), any()))
                .thenReturn(List.of(5001L, 5002L, 5003L));

        assertThat(service.resolveReportingLineLeaderIds(2001L, 5001L, 5, true, true))
                .containsExactly(5002L, 5003L);
        verify(deptMapper, times(1)).selectList(any());

        // skipSelf=false 且 skipEmptyUpward=false：遇到 103 无负责人即停止，仅返回第一级 5001
        assertThat(service.resolveReportingLineLeaderIds(2001L, 5001L, 5, false, false))
                .containsExactly(5001L);

        // maxDepth > 10 时严格封顶为 10 级
        List<SysDept> deepChain = new ArrayList<>(12);
        List<Long> expectedLeaders = new ArrayList<>(12);
        for (int i = 1; i <= 12; i++) {
            long id = 200L + i;
            long parentId = i == 12 ? 0L : id + 1L;
            long leaderId = 8000L + i;
            deepChain.add(dept(id, parentId, leaderId, CommonStatusEnum.NORMAL.getCode()));
            expectedLeaders.add(leaderId);
        }
        SysUser deepStarter = new SysUser();
        deepStarter.setId(7999L);
        deepStarter.setDeptId(201L);
        when(userMapper.selectOne(any())).thenReturn(deepStarter);
        when(deptMapper.selectList(any())).thenReturn(deepChain);
        when(userMapper.selectActiveUserIdsByIds(eq(2001L), eq(CommonStatusEnum.NORMAL.getCode()), any()))
                .thenReturn(expectedLeaders);

        assertThat(service.resolveReportingLineLeaderIds(2001L, 7999L, 99, true, true))
                .hasSize(10)
                .containsExactlyElementsOf(expectedLeaders.subList(0, 10));
    }

    private static SysDept dept(Long id, Long parentId, Long leaderUserId, Integer status) {
        SysDept d = new SysDept();
        d.setId(id);
        d.setParentId(parentId);
        d.setLeaderUserId(leaderUserId);
        d.setStatus(status);
        return d;
    }
}
