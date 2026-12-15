package io.github.atengk.solid.system.service.remote;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.storage.model.StorageObject;
import io.github.atengk.boot.storage.model.StorageUploadRequest;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.system.api.command.UploadAvatarCommand;
import io.github.atengk.solid.system.api.dto.AvatarUploadDTO;
import io.github.atengk.solid.system.api.dto.OidcUserClaimsDTO;
import io.github.atengk.solid.system.api.dto.TenantAuthDTO;
import io.github.atengk.solid.system.api.dto.UserContactAddressDTO;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import io.github.atengk.solid.system.entity.SysUser;
import io.github.atengk.solid.system.mapper.SysDeptMapper;
import io.github.atengk.solid.system.mapper.SysUserMapper;
import io.github.atengk.solid.system.mapper.SysUserPostMapper;
import io.github.atengk.solid.system.mapper.SysUserRoleMapper;
import io.github.atengk.solid.system.support.AvatarStorageHelper;
import io.github.atengk.solid.system.support.AvatarUrlResolver;
import io.github.atengk.solid.system.support.SystemAuditDiffRecorder;
import io.github.atengk.solid.system.support.UserContactAndDictSupport;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

import static io.github.atengk.solid.system.support.CacheTestFixtures.providerOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link RemoteUserServiceImpl} 事务外对象存储头像上传、行锁更新与事务失败静默补偿单元测试。
 *
 * @author Ateng
 * @since 2026-11-27
 */
class RemoteUserServiceImplTest {

    private static final byte[] VALID_PNG_BYTES = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="
    );

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, SysUser.class);
    }

    @AfterEach
    void clearTenant() {
        TenantContextHolder.clear();
    }

    private static UploadAvatarCommand pngCommand() {
        return UploadAvatarCommand.builder()
                .originalFilename("avatar.png")
                .contentType("image/png")
                .content(VALID_PNG_BYTES)
                .build();
    }

    @Test
    @DisplayName("uploadAvatar 应当在事务外执行对象上传，事务提交失败时静默补偿删除新上传对象并原样重抛异常")
    void shouldUploadAvatarOutsideDbTransactionAndCompensateOnTxFailure() {
        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysUser user = new SysUser();
        user.setId(99L);
        user.setTenantId(1001L);
        user.setAvatar("avatar/1001/99/old.png");
        when(userMapper.selectOne(any())).thenReturn(user);

        StorageOperations storage = mock(StorageOperations.class);
        when(storage.upload(any(StorageUploadRequest.class))).thenAnswer(inv -> {
            StorageUploadRequest req = inv.getArgument(0);
            return StorageObject.builder().path(req.getPath()).build();
        });
        doThrow(new IllegalStateException("storage delete also failed")).when(storage).delete(anyString());

        AvatarUrlResolver urlResolver = mock(AvatarUrlResolver.class);
        AvatarStorageHelper avatarHelper = new AvatarStorageHelper(
                providerOf(storage), urlResolver
        );

        TransactionTemplate txTemplate = mock(TransactionTemplate.class);
        doAnswer(inv -> {
            @SuppressWarnings("unchecked")
            Consumer<TransactionStatus> callback = inv.getArgument(0);
            callback.accept(mock(TransactionStatus.class));
            throw new IllegalStateException("db commit failed");
        }).when(txTemplate).executeWithoutResult(any());

        RemoteUserServiceImpl service = new RemoteUserServiceImpl(
                userMapper,
                mock(SysDeptMapper.class),
                mock(SysUserRoleMapper.class),
                mock(SysUserPostMapper.class),
                mock(RemoteTenantService.class),
                avatarHelper,
                mock(UserContactAndDictSupport.class),
                txTemplate,
                SystemAuditDiffRecorder.noop()
        );

        assertThatThrownBy(() -> service.uploadAvatar(1001L, 99L, pngCommand()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("db commit failed");

        ArgumentCaptor<StorageUploadRequest> uploadCaptor = ArgumentCaptor.forClass(StorageUploadRequest.class);
        InOrder ordered = inOrder(storage, txTemplate);
        ordered.verify(storage).upload(uploadCaptor.capture());
        ordered.verify(txTemplate).executeWithoutResult(any());

        String uploadedPath = uploadCaptor.getValue().getPath();
        assertThat(uploadedPath).matches("avatar/1001/99/[a-f0-9]+\\.png");
        verify(storage, never()).uploadWithRollbackDelete(any());
        verify(storage).delete(eq(uploadedPath));
    }

    @Test
    @DisplayName("uploadAvatar 事务成功提交后应当注册旧头像延迟删除并绝不触发新对象回滚删除")
    void shouldLockUserForUpdateAndScheduleOldAvatarDeletionAfterCommit() {
        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysUser user = new SysUser();
        user.setId(99L);
        user.setTenantId(1001L);
        user.setAvatar("avatar/1001/99/old.png");
        when(userMapper.selectOne(any())).thenReturn(user);

        StorageOperations storage = mock(StorageOperations.class);
        when(storage.upload(any(StorageUploadRequest.class))).thenAnswer(inv -> {
            StorageUploadRequest req = inv.getArgument(0);
            return StorageObject.builder().path(req.getPath()).build();
        });

        AvatarUrlResolver urlResolver = mock(AvatarUrlResolver.class);
        when(urlResolver.resolve(anyString())).thenAnswer(inv -> "https://cdn.example.com/" + inv.getArgument(0));
        AvatarStorageHelper avatarHelper = new AvatarStorageHelper(
                providerOf(storage), urlResolver
        );

        TransactionTemplate txTemplate = mock(TransactionTemplate.class);
        doAnswer(inv -> {
            @SuppressWarnings("unchecked")
            Consumer<TransactionStatus> callback = inv.getArgument(0);
            callback.accept(mock(TransactionStatus.class));
            return null;
        }).when(txTemplate).executeWithoutResult(any());

        RemoteUserServiceImpl service = new RemoteUserServiceImpl(
                userMapper,
                mock(SysDeptMapper.class),
                mock(SysUserRoleMapper.class),
                mock(SysUserPostMapper.class),
                mock(RemoteTenantService.class),
                avatarHelper,
                mock(UserContactAndDictSupport.class),
                txTemplate,
                SystemAuditDiffRecorder.noop()
        );

        AvatarUploadDTO dto = service.uploadAvatar(1001L, 99L, pngCommand());
        assertThat(dto.getObjectPath()).matches("avatar/1001/99/[a-f0-9]+\\.png");
        assertThat(dto.getAvatarUrl()).isEqualTo("https://cdn.example.com/" + dto.getObjectPath());

        verify(storage, never()).delete(anyString());
        verify(storage).deleteAfterCommit(eq("avatar/1001/99/old.png"));
    }

    @Test
    @DisplayName("getAuthUserByPhone 与 getAuthUserByEmail 应当校验空白/空租户并按确定性密文及归一化规则定界查询")
    @SuppressWarnings("unchecked")
    void shouldQueryAuthUserByPhoneAndEmailWithTenantAndDeterministicCrypto() {
        if (com.baomidou.mybatisplus.core.metadata.TableInfoHelper.getTableInfo(io.github.atengk.solid.system.entity.SysUser.class) == null) {
            com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(
                    new org.apache.ibatis.builder.MapperBuilderAssistant(
                            new com.baomidou.mybatisplus.core.MybatisConfiguration(), ""
                    ),
                    io.github.atengk.solid.system.entity.SysUser.class
            );
        }
        SysUserMapper userMapper = mock(SysUserMapper.class);
        RemoteUserServiceImpl service = new RemoteUserServiceImpl(
                userMapper,
                mock(SysDeptMapper.class),
                mock(SysUserRoleMapper.class),
                mock(SysUserPostMapper.class),
                mock(RemoteTenantService.class),
                mock(io.github.atengk.solid.system.support.AvatarStorageHelper.class),
                mock(UserContactAndDictSupport.class),
                mock(org.springframework.transaction.support.TransactionTemplate.class),
                SystemAuditDiffRecorder.noop()
        );

        String previousSecretKey = io.github.atengk.boot.mybatisplus.handler.EncryptTypeHandler.getGlobalSecretKey();
        io.github.atengk.boot.mybatisplus.handler.EncryptTypeHandler.setGlobalSecretKey("ateng-solid-test-deterministic-key-32b");
        try {
            org.assertj.core.api.Assertions.assertThat(service.getAuthUserByPhone(null, "13800138000")).isNull();
            org.assertj.core.api.Assertions.assertThat(service.getAuthUserByPhone(1001L, null)).isNull();
            org.assertj.core.api.Assertions.assertThat(service.getAuthUserByPhone(1001L, "   ")).isNull();
            org.assertj.core.api.Assertions.assertThat(service.getAuthUserByEmail(null, "alice@example.com")).isNull();
            org.assertj.core.api.Assertions.assertThat(service.getAuthUserByEmail(1001L, null)).isNull();
            org.assertj.core.api.Assertions.assertThat(service.getAuthUserByEmail(1001L, "   ")).isNull();
            org.mockito.Mockito.verifyNoInteractions(userMapper);

            io.github.atengk.solid.system.entity.SysUser matchedUser = new io.github.atengk.solid.system.entity.SysUser();
            matchedUser.setId(2002L);
            matchedUser.setTenantId(1001L);
            matchedUser.setDeptId(300L);
            matchedUser.setUsername("alice");
            matchedUser.setNickname("Alice");
            matchedUser.setPassword("hashed-pwd");
            matchedUser.setStatus(0);
            org.mockito.Mockito.when(userMapper.selectOne(org.mockito.ArgumentMatchers.any())).thenReturn(matchedUser);

            String expectedPhoneCipher = io.github.atengk.solid.system.support.ContactFieldCrypto.encryptPhoneForQuery("13800138000");
            io.github.atengk.solid.system.api.dto.AdminAuthUserDTO phoneDto = service.getAuthUserByPhone(1001L, " 13800138000 ");
            org.assertj.core.api.Assertions.assertThat(phoneDto).isNotNull();
            org.assertj.core.api.Assertions.assertThat(phoneDto.getUserId()).isEqualTo(2002L);
            org.assertj.core.api.Assertions.assertThat(phoneDto.getTenantId()).isEqualTo(1001L);
            org.assertj.core.api.Assertions.assertThat(phoneDto.getUsername()).isEqualTo("alice");
            org.assertj.core.api.Assertions.assertThat(phoneDto.getPasswordHash()).isEqualTo("hashed-pwd");

            String expectedEmailCipher = io.github.atengk.solid.system.support.ContactFieldCrypto.encryptEmailForQuery("alice@example.com");
            io.github.atengk.solid.system.api.dto.AdminAuthUserDTO emailDto = service.getAuthUserByEmail(1001L, "  ALICE@Example.COM  ");
            org.assertj.core.api.Assertions.assertThat(emailDto).isNotNull();
            org.assertj.core.api.Assertions.assertThat(emailDto.getUserId()).isEqualTo(2002L);
            org.assertj.core.api.Assertions.assertThat(emailDto.getTenantId()).isEqualTo(1001L);
            org.assertj.core.api.Assertions.assertThat(emailDto.getUsername()).isEqualTo("alice");

            org.mockito.ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<io.github.atengk.solid.system.entity.SysUser>> wrapperCaptor =
                    org.mockito.ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper.class);
            verify(userMapper, org.mockito.Mockito.times(2)).selectOne(wrapperCaptor.capture());
            java.util.List<com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<io.github.atengk.solid.system.entity.SysUser>> wrappers =
                    wrapperCaptor.getAllValues();
            String phoneSqlSegment = wrappers.get(0).getSqlSegment();
            org.assertj.core.api.Assertions.assertThat(phoneSqlSegment).contains("tenant_id", "phone");
            org.assertj.core.api.Assertions.assertThat(wrappers.get(0).getParamNameValuePairs().values())
                    .contains(1001L, expectedPhoneCipher)
                    .doesNotContain("13800138000", " 13800138000 ");

            String emailSqlSegment = wrappers.get(1).getSqlSegment();
            org.assertj.core.api.Assertions.assertThat(emailSqlSegment).contains("tenant_id", "email");
            org.assertj.core.api.Assertions.assertThat(wrappers.get(1).getParamNameValuePairs().values())
                    .contains(1001L, expectedEmailCipher)
                    .doesNotContain("ALICE@Example.COM", "alice@example.com");
        } finally {
            io.github.atengk.boot.mybatisplus.handler.EncryptTypeHandler.setGlobalSecretKey(previousSecretKey);
        }
    }

    @Test
    @DisplayName("listContactAddresses 应当校验租户非空、空集/去重 <=100 拦截、锁定启用未删除条件并屏蔽 toString 明文")
    @SuppressWarnings("unchecked")
    void shouldResolveTenantScopedContactAddressesSafelyWithinBatchLimit() {
        SysUserMapper userMapper = mock(SysUserMapper.class);
        RemoteUserServiceImpl service = new RemoteUserServiceImpl(
                userMapper,
                mock(SysDeptMapper.class),
                mock(SysUserRoleMapper.class),
                mock(SysUserPostMapper.class),
                mock(RemoteTenantService.class),
                mock(AvatarStorageHelper.class),
                mock(UserContactAndDictSupport.class),
                mock(TransactionTemplate.class),
                SystemAuditDiffRecorder.noop()
        );

        assertThatThrownBy(() -> service.listContactAddresses(null, List.of(1L)))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(CommonBizResultCode.PARAM_INVALID.getCode());

        assertThat(service.listContactAddresses(1001L, null)).isEmpty();
        assertThat(service.listContactAddresses(1001L, Collections.emptyList())).isEmpty();
        assertThat(service.listContactAddresses(1001L, Arrays.asList(null, 0L, -1L))).isEmpty();
        verifyNoInteractions(userMapper);

        List<Long> overflowIds = new ArrayList<>(101);
        for (long i = 1; i <= 101; i++) {
            overflowIds.add(i);
        }
        assertThatThrownBy(() -> service.listContactAddresses(1001L, overflowIds))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(CommonBizResultCode.PARAM_INVALID.getCode());
        verifyNoInteractions(userMapper);

        SysUser user2 = new SysUser();
        user2.setId(202L);
        user2.setTenantId(1001L);
        user2.setUsername("bob");
        user2.setNickname("Bob");
        user2.setPhone("13900139000");
        user2.setEmail("bob@example.com");

        SysUser user1 = new SysUser();
        user1.setId(101L);
        user1.setTenantId(1001L);
        user1.setUsername("alice");
        user1.setNickname("Alice");
        user1.setPhone("13800138000");
        user1.setEmail("alice@example.com");

        when(userMapper.selectList(any())).thenReturn(List.of(user2, user1));

        List<UserContactAddressDTO> resolved = service.listContactAddresses(
                1001L, Arrays.asList(101L, null, 202L, 101L, 303L)
        );
        assertThat(resolved).hasSize(2);
        assertThat(resolved.get(0).userId()).isEqualTo(101L);
        assertThat(resolved.get(0).phone()).isEqualTo("13800138000");
        assertThat(resolved.get(0).email()).isEqualTo("alice@example.com");
        assertThat(resolved.get(1).userId()).isEqualTo(202L);

        String dtoString = resolved.get(0).toString();
        assertThat(dtoString).contains("userId=101", "username=alice", "hasPhone=true", "hasEmail=true");
        assertThat(dtoString).doesNotContain("13800138000", "alice@example.com");

        ArgumentCaptor<LambdaQueryWrapper<SysUser>> wrapperCaptor =
                ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(userMapper).selectList(wrapperCaptor.capture());
        LambdaQueryWrapper<SysUser> captured = wrapperCaptor.getValue();
        assertThat(captured.getSqlSegment()).contains("tenant_id", "deleted", "status", "id");
        assertThat(captured.getParamNameValuePairs().values())
                .contains(1001L, 0L, CommonStatusEnum.NORMAL.getCode(), 202L);
    }

    @Test
    @DisplayName("getOidcUserClaims 应当按需投影联系字段、返回实时可用态、零部门/岗位/角色联表且屏蔽 toString 明文")
    @SuppressWarnings("unchecked")
    void shouldLoadOidcUserClaimsOnDemandWithoutOrgJoins() {
        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysDeptMapper deptMapper = mock(SysDeptMapper.class);
        SysUserRoleMapper roleMapper = mock(SysUserRoleMapper.class);
        SysUserPostMapper postMapper = mock(SysUserPostMapper.class);
        RemoteTenantService tenantService = mock(RemoteTenantService.class);
        AvatarStorageHelper avatarHelper = mock(AvatarStorageHelper.class);

        RemoteUserServiceImpl service = new RemoteUserServiceImpl(
                userMapper, deptMapper, roleMapper, postMapper, tenantService, avatarHelper,
                mock(UserContactAndDictSupport.class), mock(TransactionTemplate.class), SystemAuditDiffRecorder.noop()
        );

        assertThat(service.getOidcUserClaims(null, 1L, true, true)).isNull();
        assertThat(service.getOidcUserClaims(1001L, null, true, true)).isNull();
        verifyNoInteractions(userMapper, tenantService);

        when(tenantService.getTenantById(9999L)).thenReturn(null);
        assertThat(service.getOidcUserClaims(9999L, 1L, false, false)).isNull();
        verifyNoInteractions(userMapper);

        TenantAuthDTO activeTenant = TenantAuthDTO.builder()
                .tenantId(1001L)
                .tenantCode("T1001")
                .status(CommonStatusEnum.NORMAL.getCode())
                .expireTime(LocalDateTime.now().plusDays(1))
                .build();
        when(tenantService.getTenantById(1001L)).thenReturn(activeTenant);
        when(userMapper.selectOne(any())).thenReturn(null);
        assertThat(service.getOidcUserClaims(1001L, 404L, false, false)).isNull();

        LocalDateTime updated = LocalDateTime.of(2026, 12, 15, 10, 0);
        SysUser user = new SysUser();
        user.setId(501L);
        user.setTenantId(1001L);
        user.setUsername("alice");
        user.setNickname("Alice");
        user.setAvatar("avatar/1001/501/a.png");
        user.setGender("1");
        user.setEmail("alice@example.com");
        user.setPhone("13800138000");
        user.setStatus(CommonStatusEnum.NORMAL.getCode());
        user.setUpdateTime(updated);
        when(userMapper.selectOne(any())).thenReturn(user);
        when(avatarHelper.resolvePreviewUrl("avatar/1001/501/a.png"))
                .thenReturn("https://cdn.example.com/avatar/1001/501/a.png");

        OidcUserClaimsDTO neither = service.getOidcUserClaims(1001L, 501L, false, false);
        assertThat(neither).isInstanceOf(Serializable.class);
        assertThat(neither.getUserId()).isEqualTo(501L);
        assertThat(neither.getTenantId()).isEqualTo(1001L);
        assertThat(neither.getTenantCode()).isEqualTo("T1001");
        assertThat(neither.isTenantAvailable()).isTrue();
        assertThat(neither.isUserEnabled()).isTrue();
        assertThat(neither.getGender()).isEqualTo("1");
        assertThat(neither.getEmail()).isNull();
        assertThat(neither.getPhone()).isNull();
        assertThat(neither.getAvatarUrl()).isEqualTo("https://cdn.example.com/avatar/1001/501/a.png");
        assertThat(neither.getUpdateTime()).isEqualTo(updated);

        OidcUserClaimsDTO emailOnly = service.getOidcUserClaims(1001L, 501L, true, false);
        assertThat(emailOnly.getEmail()).isEqualTo("alice@example.com");
        assertThat(emailOnly.getPhone()).isNull();

        OidcUserClaimsDTO phoneOnly = service.getOidcUserClaims(1001L, 501L, false, true);
        assertThat(phoneOnly.getEmail()).isNull();
        assertThat(phoneOnly.getPhone()).isEqualTo("13800138000");

        OidcUserClaimsDTO both = service.getOidcUserClaims(1001L, 501L, true, true);
        assertThat(both.getEmail()).isEqualTo("alice@example.com");
        assertThat(both.getPhone()).isEqualTo("13800138000");
        assertThat(both.toString()).doesNotContain("alice@example.com", "13800138000");

        // 校验停用用户与过期租户实时可用态
        user.setStatus(CommonStatusEnum.DISABLED.getCode());
        activeTenant.setExpireTime(LocalDateTime.now().minusMinutes(1));
        OidcUserClaimsDTO disabled = service.getOidcUserClaims(1001L, 501L, false, false);
        assertThat(disabled.isUserEnabled()).isFalse();
        assertThat(disabled.isTenantAvailable()).isFalse();

        ArgumentCaptor<LambdaQueryWrapper<SysUser>> queryCaptor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(userMapper, org.mockito.Mockito.times(6)).selectOne(queryCaptor.capture());
        List<LambdaQueryWrapper<SysUser>> queries = queryCaptor.getAllValues();
        assertThat(queries.get(1).getSqlSelect()).doesNotContain("email", "phone");
        assertThat(queries.get(2).getSqlSelect()).contains("email").doesNotContain("phone");
        assertThat(queries.get(3).getSqlSelect()).contains("phone").doesNotContain("email");
        assertThat(queries.get(4).getSqlSelect()).contains("email", "phone");
        verifyNoInteractions(deptMapper, roleMapper, postMapper);
    }
}
