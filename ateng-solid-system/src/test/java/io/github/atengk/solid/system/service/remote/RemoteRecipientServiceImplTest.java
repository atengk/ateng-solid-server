package io.github.atengk.solid.system.service.remote;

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
import io.github.atengk.solid.system.mapper.SysDeptMapper;
import io.github.atengk.solid.system.mapper.SysRoleMapper;
import io.github.atengk.solid.system.mapper.SysUserMapper;
import io.github.atengk.solid.system.mapper.SysUserRoleMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link RemoteRecipientServiceImpl} 边界防御、超管角色隐藏与跨批次游标截断单元测试。
 *
 * @author Ateng
 * @since 2026-12-05
 */
class RemoteRecipientServiceImplTest {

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
        SysDept child = new SysDept();
        child.setId(101L);
        child.setParentId(100L);
        child.setDeptName("研发");
        child.setSort(2);
        when(deptMapper.selectList(any())).thenReturn(List.of(root, child));

        List<RecipientDeptOptionDTO> depts = service.listActiveDeptOptions(2001L);
        assertThat(depts).singleElement().satisfies(node -> {
            assertThat(node.getId()).isEqualTo(100L);
            assertThat(node.getChildren()).extracting(RecipientDeptOptionDTO::getId).containsExactly(101L);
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
}
