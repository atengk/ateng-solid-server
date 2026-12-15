package io.github.atengk.solid.system.service.remote;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.boot.mybatisplus.util.PessimisticLockUtil;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.system.api.command.UpdatePersonalProfileCommand;
import io.github.atengk.solid.system.api.command.UploadAvatarCommand;
import io.github.atengk.solid.system.api.dto.AdminAuthUserDTO;
import io.github.atengk.solid.system.api.dto.AdminProfileDTO;
import io.github.atengk.solid.system.api.dto.AvatarUploadDTO;
import io.github.atengk.solid.system.api.dto.OidcUserClaimsDTO;
import io.github.atengk.solid.system.api.dto.PersonalProfileDTO;
import io.github.atengk.solid.system.api.dto.TenantAuthDTO;
import io.github.atengk.solid.system.api.dto.UserContactAddressDTO;
import io.github.atengk.solid.system.api.result.SystemResultCode;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import io.github.atengk.solid.system.entity.SysDept;
import io.github.atengk.solid.system.entity.SysRole;
import io.github.atengk.solid.system.entity.SysUser;
import io.github.atengk.solid.system.mapper.SysDeptMapper;
import io.github.atengk.solid.system.mapper.SysUserMapper;
import io.github.atengk.solid.system.mapper.SysUserPostMapper;
import io.github.atengk.solid.system.mapper.SysUserRoleMapper;
import io.github.atengk.solid.system.support.AvatarStorageHelper;
import io.github.atengk.solid.system.support.ContactFieldCrypto;
import io.github.atengk.solid.system.support.SystemAuditDiffRecorder;
import io.github.atengk.solid.system.support.UserContactAndDictSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 系统用户跨模块远程服务实现：覆盖认证用户检索、超管跨租户摘要解析、个人中心密文明文透明维护、事务安全头像上传及改密哈希落库。
 *
 * @author Ateng
 * @since 2026-11-25
 */
@Service
@RequiredArgsConstructor
public class RemoteUserServiceImpl implements RemoteUserService {

    private final SysUserMapper sysUserMapper;
    private final SysDeptMapper sysDeptMapper;
    private final SysUserRoleMapper sysUserRoleMapper;
    private final SysUserPostMapper sysUserPostMapper;
    private final RemoteTenantService remoteTenantService;
    private final AvatarStorageHelper avatarStorageHelper;
    private final UserContactAndDictSupport userContactAndDictSupport;
    private final TransactionTemplate transactionTemplate;
    private final SystemAuditDiffRecorder auditDiffRecorder;

    @Override
    public AdminAuthUserDTO getAuthUserByUsername(Long tenantId, String username) {
        if (tenantId == null || !StringUtils.hasText(username)) {
            return null;
        }
        String normalizedUsername = username.trim();
        SysUser user = TenantContextHolder.runWithTenant(tenantId, () -> sysUserMapper.selectOne(
                Wrappers.<SysUser>lambdaQuery()
                        .eq(SysUser::getTenantId, tenantId)
                        .eq(SysUser::getUsername, normalizedUsername)
        ));
        return toAdminAuthUserDTO(user);
    }

    @Override
    public AdminAuthUserDTO getAuthUserByPhone(Long tenantId, String phone) {
        if (tenantId == null || !StringUtils.hasText(phone)) {
            return null;
        }
        String encryptedPhone = ContactFieldCrypto.encryptPhoneForQuery(phone);
        if (encryptedPhone == null) {
            return null;
        }
        SysUser user = TenantContextHolder.runWithTenant(tenantId, () -> sysUserMapper.selectOne(
                Wrappers.<SysUser>lambdaQuery()
                        .eq(SysUser::getTenantId, tenantId)
                        .eq(SysUser::getPhone, encryptedPhone)
        ));
        return toAdminAuthUserDTO(user);
    }

    @Override
    public AdminAuthUserDTO getAuthUserByEmail(Long tenantId, String email) {
        if (tenantId == null || !StringUtils.hasText(email)) {
            return null;
        }
        String encryptedEmail = ContactFieldCrypto.encryptEmailForQuery(email);
        if (encryptedEmail == null) {
            return null;
        }
        SysUser user = TenantContextHolder.runWithTenant(tenantId, () -> sysUserMapper.selectOne(
                Wrappers.<SysUser>lambdaQuery()
                        .eq(SysUser::getTenantId, tenantId)
                        .eq(SysUser::getEmail, encryptedEmail)
        ));
        return toAdminAuthUserDTO(user);
    }

    @Override
    public AdminAuthUserDTO getAuthUserById(Long tenantId, Long userId) {
        return toAdminAuthUserDTO(findUserByTenantAndId(tenantId, userId));
    }

    @Override
    public AdminProfileDTO getAdminProfile(Long tenantId, Long userId) {
        if (tenantId == null || userId == null) {
            throw new BusinessException(SystemResultCode.RECORD_NOT_FOUND);
        }
        SysUser user = findUserByTenantAndId(tenantId, userId);
        if (user == null && !SolidConstants.PLATFORM_TENANT_ID.equals(tenantId)) {
            // 仅当登录主体为平台超级管理员时，允许按跨租户切换后的 effectiveTenantId 读取导航摘要
            user = findVerifiedPlatformSuperAdmin(userId);
        }
        TenantAuthDTO tenant = user != null ? remoteTenantService.getTenantById(tenantId) : null;
        if (user == null || tenant == null) {
            throw new BusinessException(SystemResultCode.RECORD_NOT_FOUND);
        }

        return AdminProfileDTO.builder()
                .userId(user.getId())
                .tenantId(tenantId)
                .tenantName(tenant.getTenantName())
                .username(user.getUsername())
                .nickname(user.getNickname())
                .avatarUrl(avatarStorageHelper.resolvePreviewUrl(user.getAvatar()))
                .pwdUpdateTime(user.getPwdUpdateTime())
                .loginIp(user.getLoginIp())
                .loginDate(user.getLoginDate())
                .createTime(user.getCreateTime())
                .build();
    }

    @Override
    public PersonalProfileDTO getPersonalProfile(Long tenantId, Long userId) {
        SysUser user = findUserByTenantAndId(tenantId, userId);
        if (user == null) {
            throw new BusinessException(SystemResultCode.RECORD_NOT_FOUND);
        }

        TenantAuthDTO tenant = remoteTenantService.getTenantById(tenantId);
        String tenantName = tenant != null ? tenant.getTenantName() : "";
        String deptName = loadDeptName(tenantId, user.getDeptId());
        List<String> postNames = TenantContextHolder.runWithTenant(
                tenantId,
                () -> safeList(sysUserPostMapper.selectActivePostNamesByUserId(tenantId, userId))
        );
        List<String> roleNames = loadActiveRoleNames(tenantId, userId);

        return PersonalProfileDTO.builder()
                .userId(user.getId())
                .tenantId(user.getTenantId())
                .tenantName(tenantName)
                .username(user.getUsername())
                .nickname(user.getNickname())
                .email(user.getEmail())
                .phone(user.getPhone())
                .gender(user.getGender())
                .avatarUrl(avatarStorageHelper.resolvePreviewUrl(user.getAvatar()))
                .deptName(deptName)
                .postNames(postNames)
                .roles(roleNames)
                .loginIp(user.getLoginIp())
                .loginDate(user.getLoginDate())
                .createTime(user.getCreateTime())
                .pwdUpdateTime(user.getPwdUpdateTime())
                .build();
    }

    @Override
    public void updatePersonalProfile(Long tenantId, Long userId, UpdatePersonalProfileCommand cmd) {
        if (tenantId == null || userId == null) {
            throw new BusinessException(SystemResultCode.RECORD_NOT_FOUND);
        }
        if (cmd == null) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "个人资料更新参数不能为空");
        }

        try {
            TenantContextHolder.runWithTenant(tenantId, () -> transactionTemplate.executeWithoutResult(status -> {
                SysUser existing = requireUserInternal(tenantId, userId);
                if (cmd.getGender() != null && !StringUtils.hasText(cmd.getGender())) {
                    throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "用户性别编码不能为空白字符");
                }
                String nickname = cmd.getNickname() != null
                        ? userContactAndDictSupport.requireValidNickname(cmd.getNickname())
                        : existing.getNickname();
                UserContactAndDictSupport.NormalizedContactAndGender profileFields =
                        userContactAndDictSupport.normalizeAndValidateProfileFields(
                                cmd.getPhone(), cmd.getEmail(), cmd.getGender(), existing.getGender());

                assertContactUnique(tenantId, userId, profileFields.phone(), profileFields.email());

                // LambdaUpdateWrapper#set 无自动 TypeHandler，必须传确定性密文且显式置 null 清空绑定
                LambdaUpdateWrapper<SysUser> updateWrapper = Wrappers.<SysUser>lambdaUpdate()
                        .eq(SysUser::getTenantId, tenantId)
                        .eq(SysUser::getId, userId)
                        .set(SysUser::getNickname, nickname)
                        .set(SysUser::getGender, profileFields.gender())
                        .set(SysUser::getPhone, ContactFieldCrypto.encryptPhoneForQuery(profileFields.phone()))
                        .set(SysUser::getEmail, ContactFieldCrypto.encryptEmailForQuery(profileFields.email()));
                sysUserMapper.update(new SysUser(), updateWrapper);
                auditDiffRecorder.recordPersonalProfileUpdate(
                        tenantId, existing, nickname, profileFields.gender(), profileFields.phone(), profileFields.email()
                );
            }));
        } catch (DuplicateKeyException ex) {
            // 不将底层 DuplicateKeyException 作为 Dubbo 异常 cause 传出，防止跨节点 STRICT 序列化白名单阻断
            throw new BusinessException(SystemResultCode.DUPLICATE_RESOURCE, "手机号码或电子邮箱已被同一租户下其他用户使用");
        }
    }

    @Override
    public AvatarUploadDTO uploadAvatar(Long tenantId, Long userId, UploadAvatarCommand cmd) {
        AvatarStorageHelper.ValidatedAvatar validatedAvatar = avatarStorageHelper.validateUpload(cmd);
        StorageOperations storage = avatarStorageHelper.requireStorageOperations();
        if (tenantId == null || userId == null) {
            throw new BusinessException(SystemResultCode.RECORD_NOT_FOUND);
        }

        // 1. 前置校验用户存在性后再发起对象存储网络 IO，避免无效请求写孤儿对象
        if (findUserByTenantAndId(tenantId, userId) == null) {
            throw new BusinessException(SystemResultCode.RECORD_NOT_FOUND);
        }

        // 2. 事务外执行新头像上传，彻底释放慢网络 IO 对数据库连接池的占用
        String finalPath = avatarStorageHelper.uploadWithoutTransaction(
                storage, tenantId, userId, cmd, validatedAvatar
        );

        // 3. 短事务持用户行锁回写 avatar 并登记提交后旧图清理；事务异常立即静默补偿删除新上传对象
        try {
            TenantContextHolder.runWithTenant(
                    tenantId,
                    () -> transactionTemplate.executeWithoutResult(status -> persistAvatarInTx(
                            storage, tenantId, userId, finalPath
                    ))
            );
        } catch (RuntimeException | Error ex) {
            avatarStorageHelper.deleteQuietly(storage, finalPath);
            throw ex;
        }

        return AvatarUploadDTO.builder()
                .objectPath(finalPath)
                .avatarUrl(avatarStorageHelper.resolvePreviewUrl(finalPath))
                .build();
    }

    @Override
    public void updatePasswordHash(Long tenantId, Long userId, String encodedPassword, LocalDateTime pwdUpdateTime) {
        LocalDateTime effectiveUpdateTime = pwdUpdateTime != null ? pwdUpdateTime : LocalDateTime.now();
        persistPasswordHashInternal(tenantId, userId, encodedPassword, effectiveUpdateTime, true);
    }

    @Override
    public void upgradePasswordHash(Long tenantId, Long userId, String encodedPassword) {
        persistPasswordHashInternal(tenantId, userId, encodedPassword, null, false);
    }

    @Override
    public List<UserContactAddressDTO> listContactAddresses(Long tenantId, List<Long> userIds) {
        if (tenantId == null) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "租户主键不能为空");
        }
        if (CollectionUtils.isEmpty(userIds)) {
            return Collections.emptyList();
        }

        // 1. 过滤无效主键并保序去重，超过批量上限立即快速失败
        Set<Long> dedupedIds = new LinkedHashSet<>(userIds.size());
        for (Long id : userIds) {
            if (id != null && id > 0L) {
                dedupedIds.add(id);
            }
        }
        if (dedupedIds.isEmpty()) {
            return Collections.emptyList();
        }
        if (dedupedIds.size() > MAX_CONTACT_ADDRESS_BATCH_SIZE) {
            throw new BusinessException(
                    CommonBizResultCode.PARAM_INVALID,
                    "单次批量解析内部用户联系地址数量不能超过 " + MAX_CONTACT_ADDRESS_BATCH_SIZE
            );
        }
        List<Long> uniqueIds = List.copyOf(dedupedIds);

        // 2. 绕过个人数据权限并锁定目标租户/未删除/启用态，依赖实体加密映射透明内存解密 phone/email
        List<SysUser> users = DataPermissionContextHolder.runWithoutPermission(
                () -> TenantContextHolder.runWithTenant(tenantId, () -> sysUserMapper.selectList(
                        Wrappers.<SysUser>lambdaQuery()
                                .select(
                                        SysUser::getId,
                                        SysUser::getUsername,
                                        SysUser::getNickname,
                                        SysUser::getPhone,
                                        SysUser::getEmail
                                )
                                .eq(SysUser::getTenantId, tenantId)
                                .eq(SysUser::getDeleted, 0L)
                                .eq(SysUser::getStatus, CommonStatusEnum.NORMAL.getCode())
                                .in(SysUser::getId, uniqueIds)
                ))
        );
        if (CollectionUtils.isEmpty(users)) {
            return Collections.emptyList();
        }

        // 3. 按去重后的入参顺序输出内存联系地址 DTO，自动跳过不存在、停用或跨租户记录
        Map<Long, SysUser> userById = new LinkedHashMap<>(users.size());
        for (SysUser user : users) {
            if (user != null && user.getId() != null) {
                userById.putIfAbsent(user.getId(), user);
            }
        }
        List<UserContactAddressDTO> result = new ArrayList<>(userById.size());
        for (Long id : uniqueIds) {
            SysUser user = userById.get(id);
            if (user != null) {
                result.add(new UserContactAddressDTO(
                        user.getId(),
                        user.getUsername(),
                        user.getNickname(),
                        user.getPhone(),
                        user.getEmail()
                ));
            }
        }
        return result.isEmpty() ? Collections.emptyList() : List.copyOf(result);
    }

    @Override
    public OidcUserClaimsDTO getOidcUserClaims(
            Long ownerTenantId,
            Long userId,
            boolean includeEmail,
            boolean includePhone
    ) {
        if (ownerTenantId == null || userId == null) {
            return null;
        }
        TenantAuthDTO tenant = remoteTenantService.getTenantById(ownerTenantId);
        if (tenant == null) {
            return null;
        }
        // 仅按需投影联系字段，零部门/岗位/角色联表查询
        SysUser user = DataPermissionContextHolder.runWithoutPermission(() ->
                TenantContextHolder.runWithTenant(ownerTenantId, () -> sysUserMapper.selectOne(
                        buildOidcClaimsQuery(ownerTenantId, userId, includeEmail, includePhone)
                ))
        );
        if (user == null) {
            return null;
        }
        return OidcUserClaimsDTO.builder()
                .userId(user.getId())
                .tenantId(user.getTenantId() != null ? user.getTenantId() : ownerTenantId)
                .tenantCode(tenant.getTenantCode())
                .tenantAvailable(tenant.isAvailableAt(LocalDateTime.now()))
                .userEnabled(CommonStatusEnum.NORMAL.getCode().equals(user.getStatus()))
                .username(user.getUsername())
                .nickname(user.getNickname())
                .avatarUrl(avatarStorageHelper.resolvePreviewUrl(user.getAvatar()))
                .gender(user.getGender())
                .email(includeEmail ? user.getEmail() : null)
                .phone(includePhone ? user.getPhone() : null)
                .updateTime(user.getUpdateTime())
                .build();
    }

    private static LambdaQueryWrapper<SysUser> buildOidcClaimsQuery(
            Long ownerTenantId,
            Long userId,
            boolean includeEmail,
            boolean includePhone
    ) {
        LambdaQueryWrapper<SysUser> query = Wrappers.<SysUser>lambdaQuery()
                .eq(SysUser::getTenantId, ownerTenantId)
                .eq(SysUser::getId, userId);
        if (includeEmail && includePhone) {
            query.select(SysUser::getId, SysUser::getTenantId, SysUser::getUsername, SysUser::getNickname,
                    SysUser::getAvatar, SysUser::getGender, SysUser::getStatus, SysUser::getUpdateTime,
                    SysUser::getEmail, SysUser::getPhone);
        } else if (includeEmail) {
            query.select(SysUser::getId, SysUser::getTenantId, SysUser::getUsername, SysUser::getNickname,
                    SysUser::getAvatar, SysUser::getGender, SysUser::getStatus, SysUser::getUpdateTime,
                    SysUser::getEmail);
        } else if (includePhone) {
            query.select(SysUser::getId, SysUser::getTenantId, SysUser::getUsername, SysUser::getNickname,
                    SysUser::getAvatar, SysUser::getGender, SysUser::getStatus, SysUser::getUpdateTime,
                    SysUser::getPhone);
        } else {
            query.select(SysUser::getId, SysUser::getTenantId, SysUser::getUsername, SysUser::getNickname,
                    SysUser::getAvatar, SysUser::getGender, SysUser::getStatus, SysUser::getUpdateTime);
        }
        return query;
    }

    private void persistPasswordHashInternal(
            Long tenantId,
            Long userId,
            String encodedPassword,
            LocalDateTime pwdUpdateTime,
            boolean recordAuditDiff
    ) {
        if (tenantId == null || userId == null) {
            throw new BusinessException(SystemResultCode.RECORD_NOT_FOUND);
        }
        if (!StringUtils.hasText(encodedPassword)) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "密码哈希值不能为空");
        }

        TenantContextHolder.runWithTenant(tenantId, () -> transactionTemplate.executeWithoutResult(status -> {
            SysUser existing = requireUserInternal(tenantId, userId);
            LambdaUpdateWrapper<SysUser> updateWrapper = Wrappers.<SysUser>lambdaUpdate()
                    .eq(SysUser::getTenantId, tenantId)
                    .eq(SysUser::getId, userId)
                    .set(SysUser::getPassword, encodedPassword);
            if (pwdUpdateTime != null) {
                updateWrapper.set(SysUser::getPwdUpdateTime, pwdUpdateTime);
            }
            sysUserMapper.update(new SysUser(), updateWrapper);
            if (recordAuditDiff) {
                auditDiffRecorder.recordPersonalPasswordUpdate(tenantId, existing, encodedPassword);
            }
        }));
    }

    private void persistAvatarInTx(
            StorageOperations storage,
            Long tenantId,
            Long userId,
            String finalPath
    ) {
        SysUser existing = requireUserForUpdateInternal(tenantId, userId);
        sysUserMapper.update(
                new SysUser(),
                Wrappers.<SysUser>lambdaUpdate()
                        .eq(SysUser::getTenantId, tenantId)
                        .eq(SysUser::getId, userId)
                        .set(SysUser::getAvatar, finalPath)
        );
        auditDiffRecorder.recordPersonalAvatarUpdate(tenantId, existing, finalPath);
        avatarStorageHelper.scheduleDeleteOldAvatarAfterCommit(storage, existing.getAvatar(), finalPath);
    }

    private SysUser requireUserForUpdateInternal(Long tenantId, Long userId) {
        LambdaQueryWrapper<SysUser> lockQuery = Wrappers.<SysUser>lambdaQuery()
                .eq(SysUser::getTenantId, tenantId)
                .eq(SysUser::getId, userId);
        PessimisticLockUtil.forUpdate(lockQuery);
        SysUser user = sysUserMapper.selectOne(lockQuery);
        if (user == null) {
            throw new BusinessException(SystemResultCode.RECORD_NOT_FOUND);
        }
        return user;
    }

    private SysUser findUserByTenantAndId(Long tenantId, Long userId) {
        if (tenantId == null || userId == null) {
            return null;
        }
        return TenantContextHolder.runWithTenant(tenantId, () -> findUserByTenantAndIdInternal(tenantId, userId));
    }

    private SysUser requireUserInternal(Long tenantId, Long userId) {
        SysUser user = findUserByTenantAndIdInternal(tenantId, userId);
        if (user == null) {
            throw new BusinessException(SystemResultCode.RECORD_NOT_FOUND);
        }
        return user;
    }

    private SysUser findUserByTenantAndIdInternal(Long tenantId, Long userId) {
        return sysUserMapper.selectOne(
                Wrappers.<SysUser>lambdaQuery()
                        .eq(SysUser::getTenantId, tenantId)
                        .eq(SysUser::getId, userId)
        );
    }

    private SysUser findVerifiedPlatformSuperAdmin(Long userId) {
        return TenantContextHolder.runWithTenant(SolidConstants.PLATFORM_TENANT_ID, () -> {
            SysUser platformUser = findUserByTenantAndIdInternal(SolidConstants.PLATFORM_TENANT_ID, userId);
            if (platformUser == null) {
                return null;
            }
            List<SysRole> roles = sysUserRoleMapper.selectActiveRolesByUserId(
                    SolidConstants.PLATFORM_TENANT_ID, userId);
            boolean hasSuperAdmin = roles != null && roles.stream()
                    .anyMatch(role -> SolidConstants.SUPER_ADMIN_ROLE.equals(role.getRoleKey()));
            return hasSuperAdmin ? platformUser : null;
        });
    }

    private String loadDeptName(Long tenantId, Long deptId) {
        if (deptId == null) {
            return null;
        }
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            SysDept dept = sysDeptMapper.selectOne(
                    Wrappers.<SysDept>lambdaQuery()
                            .eq(SysDept::getTenantId, tenantId)
                            .eq(SysDept::getId, deptId)
            );
            return dept != null ? dept.getDeptName() : null;
        });
    }

    private List<String> loadActiveRoleNames(Long tenantId, Long userId) {
        List<SysRole> roles = TenantContextHolder.runWithTenant(
                tenantId,
                () -> sysUserRoleMapper.selectActiveRolesByUserId(tenantId, userId)
        );
        if (CollectionUtils.isEmpty(roles)) {
            return Collections.emptyList();
        }
        List<String> names = roles.stream().map(SysRole::getRoleName).filter(StringUtils::hasText).toList();
        return names.isEmpty() ? Collections.emptyList() : names;
    }

    private void assertContactUnique(Long tenantId, Long userId, String normalizedPhone, String normalizedEmail) {
        String encryptedPhone = ContactFieldCrypto.encryptPhoneForQuery(normalizedPhone);
        if (encryptedPhone != null) {
            Long phoneCount = sysUserMapper.selectCount(
                    Wrappers.<SysUser>lambdaQuery()
                            .eq(SysUser::getTenantId, tenantId)
                            .eq(SysUser::getPhone, encryptedPhone)
                            .ne(SysUser::getId, userId)
            );
            if (phoneCount != null && phoneCount > 0) {
                throw new BusinessException(SystemResultCode.DUPLICATE_RESOURCE, "手机号码已被同一租户下其他用户绑定");
            }
        }
        String encryptedEmail = ContactFieldCrypto.encryptEmailForQuery(normalizedEmail);
        if (encryptedEmail != null) {
            Long emailCount = sysUserMapper.selectCount(
                    Wrappers.<SysUser>lambdaQuery()
                            .eq(SysUser::getTenantId, tenantId)
                            .eq(SysUser::getEmail, encryptedEmail)
                            .ne(SysUser::getId, userId)
            );
            if (emailCount != null && emailCount > 0) {
                throw new BusinessException(SystemResultCode.DUPLICATE_RESOURCE, "电子邮箱已被同一租户下其他用户绑定");
            }
        }
    }

    private static List<String> safeList(List<String> values) {
        return CollectionUtils.isEmpty(values) ? Collections.emptyList() : values;
    }

    private static AdminAuthUserDTO toAdminAuthUserDTO(SysUser user) {
        if (user == null) {
            return null;
        }
        return AdminAuthUserDTO.builder()
                .userId(user.getId())
                .tenantId(user.getTenantId())
                .deptId(user.getDeptId())
                .username(user.getUsername())
                .nickname(user.getNickname())
                .passwordHash(user.getPassword())
                .status(user.getStatus())
                .pwdUpdateTime(user.getPwdUpdateTime())
                .loginIp(user.getLoginIp())
                .loginDate(user.getLoginDate())
                .build();
    }
}
