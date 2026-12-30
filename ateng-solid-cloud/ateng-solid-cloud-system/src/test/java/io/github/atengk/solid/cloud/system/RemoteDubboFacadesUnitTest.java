package io.github.atengk.solid.cloud.system;

import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.solid.cloud.system.facade.RemoteAuditLogDubboFacade;
import io.github.atengk.solid.cloud.system.facade.RemoteExtensionDubboFacade;
import io.github.atengk.solid.cloud.system.facade.RemotePermissionDubboFacade;
import io.github.atengk.solid.cloud.system.facade.RemoteRecipientDubboFacade;
import io.github.atengk.solid.cloud.system.facade.RemoteTenantDubboFacade;
import io.github.atengk.solid.cloud.system.facade.RemoteUserDubboFacade;
import io.github.atengk.solid.system.api.command.LoginAuditCommand;
import io.github.atengk.solid.system.api.command.OperateAuditCommand;
import io.github.atengk.solid.system.api.command.UpdatePersonalProfileCommand;
import io.github.atengk.solid.system.api.command.UploadAvatarCommand;
import io.github.atengk.solid.system.api.dto.ActorExecutionCheckDTO;
import io.github.atengk.solid.system.api.dto.AdminAuthUserDTO;
import io.github.atengk.solid.system.api.dto.AdminProfileDTO;
import io.github.atengk.solid.system.api.dto.AvatarUploadDTO;
import io.github.atengk.solid.system.api.dto.ColleagueCardDTO;
import io.github.atengk.solid.system.api.dto.ColleagueDirectoryQueryDTO;
import io.github.atengk.solid.system.api.dto.ExtensionDescriptorDTO;
import io.github.atengk.solid.system.api.dto.OidcUserClaimsDTO;
import io.github.atengk.solid.system.api.dto.PersonalProfileDTO;
import io.github.atengk.solid.system.api.dto.RecipientDeptOptionDTO;
import io.github.atengk.solid.system.api.dto.RecipientRoleOptionDTO;
import io.github.atengk.solid.system.api.dto.RecipientUserDTO;
import io.github.atengk.solid.system.api.dto.RouteMenuDTO;
import io.github.atengk.solid.system.api.dto.TenantAuthDTO;
import io.github.atengk.solid.system.api.dto.TenantSummaryDTO;
import io.github.atengk.solid.system.api.dto.UserContactAddressDTO;
import io.github.atengk.solid.system.api.service.RemoteAuditLogService;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import io.github.atengk.solid.system.api.service.RemoteRecipientService;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import org.apache.dubbo.config.annotation.DubboService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * 全部薄 {@link DubboService} 门面 1:1 参数与返回值透传单元测试（覆盖全部远程契约方法）。
 *
 * @author Ateng
 * @since 2026-11-29
 */
class RemoteDubboFacadesUnitTest {

    @Test
    @DisplayName("RemoteUserDubboFacade 应当标注 @DubboService 并 1:1 透传全部 12 个方法")
    void shouldDelegateAll12MethodsOnRemoteUserDubboFacade() {
        assertThat(RemoteUserDubboFacade.class.isAnnotationPresent(DubboService.class)).isTrue();
        RemoteUserService delegate = mock(RemoteUserService.class);
        RemoteUserDubboFacade facade = new RemoteUserDubboFacade(delegate);

        AdminAuthUserDTO authUser = AdminAuthUserDTO.builder().userId(1L).username("superadmin").build();
        when(delegate.getAuthUserByUsername(0L, "superadmin")).thenReturn(authUser);
        assertThat(facade.getAuthUserByUsername(0L, "superadmin")).isSameAs(authUser);
        verify(delegate).getAuthUserByUsername(0L, "superadmin");

        when(delegate.getAuthUserByPhone(0L, "13800138000")).thenReturn(authUser);
        assertThat(facade.getAuthUserByPhone(0L, "13800138000")).isSameAs(authUser);
        verify(delegate).getAuthUserByPhone(0L, "13800138000");

        when(delegate.getAuthUserByEmail(0L, "admin@example.com")).thenReturn(authUser);
        assertThat(facade.getAuthUserByEmail(0L, "admin@example.com")).isSameAs(authUser);
        verify(delegate).getAuthUserByEmail(0L, "admin@example.com");

        when(delegate.getAuthUserById(0L, 1L)).thenReturn(authUser);
        assertThat(facade.getAuthUserById(0L, 1L)).isSameAs(authUser);
        verify(delegate).getAuthUserById(0L, 1L);

        AdminProfileDTO adminProfile = AdminProfileDTO.builder().userId(1L).tenantId(2001L).build();
        when(delegate.getAdminProfile(2001L, 1L)).thenReturn(adminProfile);
        assertThat(facade.getAdminProfile(2001L, 1L)).isSameAs(adminProfile);
        verify(delegate).getAdminProfile(2001L, 1L);

        PersonalProfileDTO personalProfile = PersonalProfileDTO.builder().userId(1L).nickname("超管").build();
        when(delegate.getPersonalProfile(0L, 1L)).thenReturn(personalProfile);
        assertThat(facade.getPersonalProfile(0L, 1L)).isSameAs(personalProfile);
        verify(delegate).getPersonalProfile(0L, 1L);

        UpdatePersonalProfileCommand profileCmd = UpdatePersonalProfileCommand.builder().nickname("新昵称").build();
        facade.updatePersonalProfile(0L, 1L, profileCmd);
        verify(delegate).updatePersonalProfile(0L, 1L, profileCmd);

        UploadAvatarCommand avatarCmd = UploadAvatarCommand.builder().originalFilename("a.png").build();
        AvatarUploadDTO avatarDto = AvatarUploadDTO.builder().objectPath("avatar/0/1/a.png").build();
        when(delegate.uploadAvatar(0L, 1L, avatarCmd)).thenReturn(avatarDto);
        assertThat(facade.uploadAvatar(0L, 1L, avatarCmd)).isSameAs(avatarDto);
        verify(delegate).uploadAvatar(0L, 1L, avatarCmd);

        LocalDateTime pwdTime = LocalDateTime.of(2026, 11, 29, 12, 0);
        facade.updatePasswordHash(0L, 1L, "new-hash", pwdTime);
        verify(delegate).updatePasswordHash(0L, 1L, "new-hash", pwdTime);

        facade.upgradePasswordHash(0L, 1L, "upgraded-hash");
        verify(delegate).upgradePasswordHash(0L, 1L, "upgraded-hash");

        List<Long> targetUserIds = List.of(1L, 2L);
        List<UserContactAddressDTO> contactAddresses = List.of(
                new UserContactAddressDTO(1L, "superadmin", "超级管理员", "13800138000", "admin@example.com")
        );
        when(delegate.listContactAddresses(0L, targetUserIds)).thenReturn(contactAddresses);
        assertThat(facade.listContactAddresses(0L, targetUserIds)).isSameAs(contactAddresses);
        verify(delegate).listContactAddresses(0L, targetUserIds);

        OidcUserClaimsDTO oidcClaims = OidcUserClaimsDTO.builder()
                .userId(101L)
                .tenantId(2001L)
                .tenantCode("T2001")
                .email("alice@example.com")
                .build();
        when(delegate.getOidcUserClaims(2001L, 101L, true, false)).thenReturn(oidcClaims);
        assertThat(facade.getOidcUserClaims(2001L, 101L, true, false)).isSameAs(oidcClaims);
        verify(delegate).getOidcUserClaims(2001L, 101L, true, false);

        verifyNoMoreInteractions(delegate);
    }

    @Test
    @DisplayName("RemoteTenantDubboFacade 应当标注 @DubboService 并 1:1 透传全部 5 个方法")
    void shouldDelegateAll5MethodsOnRemoteTenantDubboFacade() {
        assertThat(RemoteTenantDubboFacade.class.isAnnotationPresent(DubboService.class)).isTrue();
        RemoteTenantService delegate = mock(RemoteTenantService.class);
        RemoteTenantDubboFacade facade = new RemoteTenantDubboFacade(delegate);

        TenantAuthDTO dto = TenantAuthDTO.builder().tenantId(0L).tenantCode("000000").build();
        when(delegate.getTenantByCode("000000")).thenReturn(dto);
        assertThat(facade.getTenantByCode("000000")).isSameAs(dto);
        verify(delegate).getTenantByCode("000000");

        when(delegate.getTenantById(0L)).thenReturn(dto);
        assertThat(facade.getTenantById(0L)).isSameAs(dto);
        verify(delegate).getTenantById(0L);

        when(delegate.isTenantAvailable(2001L)).thenReturn(true);
        assertThat(facade.isTenantAvailable(2001L)).isTrue();
        verify(delegate).isTenantAvailable(2001L);

        List<Long> availableTenantIds = List.of(0L, 2001L);
        when(delegate.listAvailableTenantIds()).thenReturn(availableTenantIds);
        assertThat(facade.listAvailableTenantIds()).isSameAs(availableTenantIds);
        verify(delegate).listAvailableTenantIds();

        List<TenantSummaryDTO> summaries = List.of(new TenantSummaryDTO(0L, "000000", "平台默认租户"));
        when(delegate.listAvailableTenants()).thenReturn(summaries);
        assertThat(facade.listAvailableTenants()).isSameAs(summaries);
        verify(delegate).listAvailableTenants();

        verifyNoMoreInteractions(delegate);
    }

    @Test
    @DisplayName("RemotePermissionDubboFacade 应当标注 @DubboService 并 1:1 透传全部 5 个方法")
    void shouldDelegateAll5MethodsOnRemotePermissionDubboFacade() {
        assertThat(RemotePermissionDubboFacade.class.isAnnotationPresent(DubboService.class)).isTrue();
        RemotePermissionService delegate = mock(RemotePermissionService.class);
        RemotePermissionDubboFacade facade = new RemotePermissionDubboFacade(delegate);

        List<String> roles = List.of("super_admin");
        when(delegate.getRoleKeysByUserId(0L, 1L)).thenReturn(roles);
        assertThat(facade.getRoleKeysByUserId(0L, 1L)).isSameAs(roles);
        verify(delegate).getRoleKeysByUserId(0L, 1L);

        List<String> rolePerms = List.of("*:*:*");
        when(delegate.getPermissionsByRoleKey(0L, "super_admin")).thenReturn(rolePerms);
        assertThat(facade.getPermissionsByRoleKey(0L, "super_admin")).isSameAs(rolePerms);
        verify(delegate).getPermissionsByRoleKey(0L, "super_admin");

        List<String> directPerms = List.of("system:user:list");
        when(delegate.getDirectPermissionsByUserId(2001L, 9001L)).thenReturn(directPerms);
        assertThat(facade.getDirectPermissionsByUserId(2001L, 9001L)).isSameAs(directPerms);
        verify(delegate).getDirectPermissionsByUserId(2001L, 9001L);

        List<RouteMenuDTO> routes = List.of(RouteMenuDTO.builder().id(1000L).title("系统管理").build());
        when(delegate.getRouteMenusByUserId(0L, 2001L, 1L, true, true)).thenReturn(routes);
        assertThat(facade.getRouteMenusByUserId(0L, 2001L, 1L, true, true)).isSameAs(routes);
        verify(delegate).getRouteMenusByUserId(0L, 2001L, 1L, true, true);

        ActorExecutionCheckDTO checkResult = new ActorExecutionCheckDTO(true, true, true);
        when(delegate.checkActorExecution(0L, 2001L, 1L, "system:user:export")).thenReturn(checkResult);
        assertThat(facade.checkActorExecution(0L, 2001L, 1L, "system:user:export")).isSameAs(checkResult);
        verify(delegate).checkActorExecution(0L, 2001L, 1L, "system:user:export");

        verifyNoMoreInteractions(delegate);
    }

    @Test
    @DisplayName("RemoteAuditLogDubboFacade 应当标注 @DubboService 并 1:1 透传全部 2 个方法")
    void shouldDelegateAll2MethodsOnRemoteAuditLogDubboFacade() {
        assertThat(RemoteAuditLogDubboFacade.class.isAnnotationPresent(DubboService.class)).isTrue();
        RemoteAuditLogService delegate = mock(RemoteAuditLogService.class);
        RemoteAuditLogDubboFacade facade = new RemoteAuditLogDubboFacade(delegate);

        LoginAuditCommand loginCmd = LoginAuditCommand.builder().eventId("evt-l-1").username("superadmin").build();
        facade.recordLoginAudit(loginCmd);
        verify(delegate).recordLoginAudit(loginCmd);

        OperateAuditCommand operCmd = OperateAuditCommand.builder().eventId("evt-o-1").module("系统参数").build();
        facade.recordOperateLog(operCmd);
        verify(delegate).recordOperateLog(operCmd);

        verifyNoMoreInteractions(delegate);
    }

    @Test
    @DisplayName("RemoteExtensionDubboFacade 应当标注 @DubboService 并 1:1 透传全部 2 个方法")
    void shouldDelegateAll2MethodsOnRemoteExtensionDubboFacade() {
        assertThat(RemoteExtensionDubboFacade.class.isAnnotationPresent(DubboService.class)).isTrue();
        RemoteExtensionService delegate = mock(RemoteExtensionService.class);
        RemoteExtensionDubboFacade facade = new RemoteExtensionDubboFacade(delegate);

        List<ExtensionDescriptorDTO> descriptors = List.of(
                ExtensionDescriptorDTO.builder().extensionId("file").build()
        );
        when(delegate.listSystemExtensions()).thenReturn(descriptors);
        assertThat(facade.listSystemExtensions()).isSameAs(descriptors);
        verify(delegate).listSystemExtensions();

        List<String> granted = List.of("notice");
        when(delegate.resolveTenantGrantedExtensions(2001L, List.of("notice"))).thenReturn(granted);
        assertThat(facade.resolveTenantGrantedExtensions(2001L, List.of("notice"))).isSameAs(granted);
        verify(delegate).resolveTenantGrantedExtensions(2001L, List.of("notice"));

        verifyNoMoreInteractions(delegate);
    }

    @Test
    @DisplayName("RemoteRecipientDubboFacade 应当标注 @DubboService 并 1:1 透传全部 11 个方法")
    void shouldDelegateAll11MethodsOnRemoteRecipientDubboFacade() {
        assertThat(RemoteRecipientDubboFacade.class.isAnnotationPresent(DubboService.class)).isTrue();
        RemoteRecipientService delegate = mock(RemoteRecipientService.class);
        RemoteRecipientDubboFacade facade = new RemoteRecipientDubboFacade(delegate);

        List<RecipientDeptOptionDTO> depts = List.of(RecipientDeptOptionDTO.builder().id(100L).deptName("总部").build());
        when(delegate.listActiveDeptOptions(2001L)).thenReturn(depts);
        assertThat(facade.listActiveDeptOptions(2001L)).isSameAs(depts);
        verify(delegate).listActiveDeptOptions(2001L);

        List<RecipientRoleOptionDTO> roles = List.of(RecipientRoleOptionDTO.builder().id(10L).roleKey("ops").build());
        when(delegate.listActiveRoleOptions(2001L)).thenReturn(roles);
        assertThat(facade.listActiveRoleOptions(2001L)).isSameAs(roles);
        verify(delegate).listActiveRoleOptions(2001L);

        List<RecipientUserDTO> users = List.of(RecipientUserDTO.builder().userId(2401L).username("alice").build());
        when(delegate.listActiveUserOptions(2001L, "ali", 20)).thenReturn(users);
        assertThat(facade.listActiveUserOptions(2001L, "ali", 20)).isSameAs(users);
        verify(delegate).listActiveUserOptions(2001L, "ali", 20);

        when(delegate.listUsersByIds(2001L, List.of(2401L))).thenReturn(users);
        assertThat(facade.listUsersByIds(2001L, List.of(2401L))).isSameAs(users);
        verify(delegate).listUsersByIds(2001L, List.of(2401L));

        List<Long> deptUsers = List.of(2401L, 2402L);
        when(delegate.resolveActiveUserIdsByDeptIds(2001L, List.of(100L), 5001)).thenReturn(deptUsers);
        assertThat(facade.resolveActiveUserIdsByDeptIds(2001L, List.of(100L), 5001)).isSameAs(deptUsers);
        verify(delegate).resolveActiveUserIdsByDeptIds(2001L, List.of(100L), 5001);

        List<Long> roleUsers = List.of(2401L);
        when(delegate.resolveActiveUserIdsByRoleIds(2001L, List.of(10L), 5001)).thenReturn(roleUsers);
        assertThat(facade.resolveActiveUserIdsByRoleIds(2001L, List.of(10L), 5001)).isSameAs(roleUsers);
        verify(delegate).resolveActiveUserIdsByRoleIds(2001L, List.of(10L), 5001);

        List<Long> explicitUsers = List.of(2402L);
        when(delegate.resolveActiveUserIdsByUserIds(2001L, List.of(2402L), 5001)).thenReturn(explicitUsers);
        assertThat(facade.resolveActiveUserIdsByUserIds(2001L, List.of(2402L), 5001)).isSameAs(explicitUsers);
        verify(delegate).resolveActiveUserIdsByUserIds(2001L, List.of(2402L), 5001);

        when(delegate.resolveDeptLeaderUserId(2001L, 100L)).thenReturn(2401L);
        assertThat(facade.resolveDeptLeaderUserId(2001L, 100L)).isEqualTo(2401L);
        verify(delegate).resolveDeptLeaderUserId(2001L, 100L);

        List<Long> leaders = List.of(2401L, 2402L);
        when(delegate.resolveReportingLineLeaderIds(2001L, 2403L, 5, true, true)).thenReturn(leaders);
        assertThat(facade.resolveReportingLineLeaderIds(2001L, 2403L, 5, true, true)).isSameAs(leaders);
        verify(delegate).resolveReportingLineLeaderIds(2001L, 2403L, 5, true, true);

        ColleagueDirectoryQueryDTO colleagueQuery = ColleagueDirectoryQueryDTO.builder()
                .tenantId(2001L)
                .deptId(100L)
                .keyword("alice")
                .current(1L)
                .size(20L)
                .build();
        ColleagueCardDTO colleagueCard = ColleagueCardDTO.builder()
                .userId(2401L)
                .username("alice")
                .nickname("爱丽丝")
                .phone("138****8001")
                .email("a****@example.com")
                .build();
        PageResult<ColleagueCardDTO> colleaguePage = PageResult.of(List.of(colleagueCard), 1L, 1L, 20L);
        when(delegate.pageColleagueDirectory(colleagueQuery)).thenReturn(colleaguePage);
        assertThat(facade.pageColleagueDirectory(colleagueQuery)).isSameAs(colleaguePage);
        verify(delegate).pageColleagueDirectory(colleagueQuery);

        when(delegate.getColleagueCard(2001L, 2401L)).thenReturn(colleagueCard);
        assertThat(facade.getColleagueCard(2001L, 2401L)).isSameAs(colleagueCard);
        verify(delegate).getColleagueCard(2001L, 2401L);

        verifyNoMoreInteractions(delegate);
    }
}
