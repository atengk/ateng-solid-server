package io.github.atengk.solid.cloud.system.facade;

import io.github.atengk.solid.system.api.command.UpdatePersonalProfileCommand;
import io.github.atengk.solid.system.api.command.UploadAvatarCommand;
import io.github.atengk.solid.system.api.dto.AdminAuthUserDTO;
import io.github.atengk.solid.system.api.dto.AdminProfileDTO;
import io.github.atengk.solid.system.api.dto.AvatarUploadDTO;
import io.github.atengk.solid.system.api.dto.OidcUserClaimsDTO;
import io.github.atengk.solid.system.api.dto.PersonalProfileDTO;
import io.github.atengk.solid.system.api.dto.UserContactAddressDTO;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import lombok.RequiredArgsConstructor;
import org.apache.dubbo.config.annotation.DubboService;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 系统用户远程服务 Dubbo 3 Triple 薄门面，仅 1:1 委托至原生 {@link RemoteUserService} 实现。
 *
 * @author Ateng
 * @since 2026-11-29
 */
@DubboService
@RequiredArgsConstructor
public class RemoteUserDubboFacade implements RemoteUserService {

    private final RemoteUserService remoteUserService;

    @Override
    public AdminAuthUserDTO getAuthUserByUsername(Long tenantId, String username) {
        return remoteUserService.getAuthUserByUsername(tenantId, username);
    }

    @Override
    public AdminAuthUserDTO getAuthUserByPhone(Long tenantId, String phone) {
        return remoteUserService.getAuthUserByPhone(tenantId, phone);
    }

    @Override
    public AdminAuthUserDTO getAuthUserByEmail(Long tenantId, String email) {
        return remoteUserService.getAuthUserByEmail(tenantId, email);
    }

    @Override
    public AdminAuthUserDTO getAuthUserById(Long tenantId, Long userId) {
        return remoteUserService.getAuthUserById(tenantId, userId);
    }

    @Override
    public AdminProfileDTO getAdminProfile(Long tenantId, Long userId) {
        return remoteUserService.getAdminProfile(tenantId, userId);
    }

    @Override
    public PersonalProfileDTO getPersonalProfile(Long tenantId, Long userId) {
        return remoteUserService.getPersonalProfile(tenantId, userId);
    }

    @Override
    public void updatePersonalProfile(Long tenantId, Long userId, UpdatePersonalProfileCommand cmd) {
        remoteUserService.updatePersonalProfile(tenantId, userId, cmd);
    }

    @Override
    public AvatarUploadDTO uploadAvatar(Long tenantId, Long userId, UploadAvatarCommand cmd) {
        return remoteUserService.uploadAvatar(tenantId, userId, cmd);
    }

    @Override
    public void updatePasswordHash(Long tenantId, Long userId, String encodedPassword, LocalDateTime pwdUpdateTime) {
        remoteUserService.updatePasswordHash(tenantId, userId, encodedPassword, pwdUpdateTime);
    }

    @Override
    public void upgradePasswordHash(Long tenantId, Long userId, String encodedPassword) {
        remoteUserService.upgradePasswordHash(tenantId, userId, encodedPassword);
    }

    @Override
    public List<UserContactAddressDTO> listContactAddresses(Long tenantId, List<Long> userIds) {
        return remoteUserService.listContactAddresses(tenantId, userIds);
    }

    @Override
    public OidcUserClaimsDTO getOidcUserClaims(
            Long ownerTenantId,
            Long userId,
            boolean includeEmail,
            boolean includePhone
    ) {
        return remoteUserService.getOidcUserClaims(ownerTenantId, userId, includeEmail, includePhone);
    }
}
