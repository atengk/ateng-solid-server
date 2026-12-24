package io.github.atengk.solid.ext.member.storage;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.mybatisplus.handler.EncryptTypeHandler;
import io.github.atengk.boot.storage.model.StorageObject;
import io.github.atengk.boot.storage.model.StorageUploadRequest;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.ext.member.api.enums.MemberSmsScene;
import io.github.atengk.solid.ext.member.api.enums.MemberSmsVerifyStatus;
import io.github.atengk.solid.ext.member.api.properties.SolidExtMemberProperties;
import io.github.atengk.solid.ext.member.api.result.ExtMemberResultCode;
import io.github.atengk.solid.ext.member.api.store.MemberSmsKeys;
import io.github.atengk.solid.ext.member.api.store.MemberSmsOtpStore;
import io.github.atengk.solid.ext.member.storage.entity.ExtMemberClient;
import io.github.atengk.solid.ext.member.storage.entity.ExtMemberIdentity;
import io.github.atengk.solid.ext.member.storage.entity.ExtMemberUser;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberClientMapper;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberIdentityMapper;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberUserMapper;
import io.github.atengk.solid.ext.member.storage.request.MemberBindPhoneRequest;
import io.github.atengk.solid.ext.member.storage.request.MemberProfileUpdateRequest;
import io.github.atengk.solid.ext.member.storage.service.MemberProfileService;
import io.github.atengk.solid.ext.member.storage.service.RemoteMemberAuthServiceImpl;
import io.github.atengk.solid.ext.member.storage.support.MemberAvatarStorageHelper;
import io.github.atengk.solid.ext.member.storage.support.MemberAvatarUrlResolver;
import io.github.atengk.solid.ext.member.storage.support.MemberTenantRouteResolver;
import io.github.atengk.solid.ext.member.storage.support.RedisReadOnlyMemberSmsOtpStore;
import io.github.atengk.solid.ext.member.storage.vo.MemberProfileVO;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link MemberAvatarStorageHelper}、{@link MemberProfileService} 与 {@link RedisReadOnlyMemberSmsOtpStore} 单元测试。
 *
 * @author Ateng
 * @since 2026-12-24
 */
class MemberProfileAndAvatarTest {

    /**
     * 合法最小 PNG 文件魔数头（89 50 4E 47 0D 0A 1A 0A）
     */
    private static final byte[] VALID_PNG_BYTES = new byte[]{
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52
    };

    @BeforeAll
    static void initMeta() {
        EncryptTypeHandler.setGlobalSecretKey("1234567890123456");
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        if (TableInfoHelper.getTableInfo(ExtMemberUser.class) == null) {
            TableInfoHelper.initTableInfo(assistant, ExtMemberUser.class);
        }
        if (TableInfoHelper.getTableInfo(ExtMemberIdentity.class) == null) {
            TableInfoHelper.initTableInfo(assistant, ExtMemberIdentity.class);
        }
        if (TableInfoHelper.getTableInfo(ExtMemberClient.class) == null) {
            TableInfoHelper.initTableInfo(assistant, ExtMemberClient.class);
        }
    }

    @Test
    @DisplayName("独立头像守卫应放行合法 PNG、拦截伪装扩展名/非法魔数/超 2MB，并跳过外链删除")
    void avatarHelperShouldGuardAndSkipExternalDelete() {
        StorageOperations storage = mock(StorageOperations.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<StorageOperations> storageProvider = mock(ObjectProvider.class);
        when(storageProvider.getIfAvailable()).thenReturn(storage);
        SolidExtMemberProperties props = new SolidExtMemberProperties();
        MemberAvatarStorageHelper helper = new MemberAvatarStorageHelper(
                storageProvider,
                new MemberAvatarUrlResolver(storageProvider),
                props
        );

        MemberAvatarStorageHelper.ValidatedAvatar validated =
                helper.validateUpload(VALID_PNG_BYTES, "photo.png", "image/png");
        assertThat(validated.extension()).isEqualTo("png");

        // 伪装扩展名（非 PNG 魔数）
        assertThatThrownBy(() -> helper.validateUpload("not-a-png".getBytes(), "fake.png", "image/png"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(CommonBizResultCode.FILE_GUARD_REJECTED.getCode());

        // 非法扩展名
        assertThatThrownBy(() -> helper.validateUpload(VALID_PNG_BYTES, "bad.svg", "image/svg+xml"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(CommonBizResultCode.FILE_GUARD_REJECTED.getCode());

        // 超出默认 2MB 上限
        byte[] oversized = new byte[(int) SolidExtMemberProperties.DEFAULT_AVATAR_MAX_SIZE_BYTES + 16];
        System.arraycopy(VALID_PNG_BYTES, 0, oversized, 0, VALID_PNG_BYTES.length);
        assertThatThrownBy(() -> helper.validateUpload(oversized, "big.png", "image/png"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(CommonBizResultCode.FILE_GUARD_REJECTED.getCode());

        // 外链跳过删除，相对对象键提交后删旧
        helper.scheduleDeleteOldAvatarAfterCommit(storage, "https://cdn.example.com/a.png", "member-avatar/0/1/new.png");
        verify(storage, never()).deleteAfterCommit(any());
        helper.scheduleDeleteOldAvatarAfterCommit(storage, "member-avatar/0/1/old.png", "member-avatar/0/1/new.png");
        verify(storage).deleteAfterCommit("member-avatar/0/1/old.png");

        // 失败补偿删除吞掉次生异常
        doThrow(new RuntimeException("s3 error")).when(storage).delete("member-avatar/0/1/new.png");
        helper.deleteQuietly(storage, "member-avatar/0/1/new.png");
    }

    @Test
    @DisplayName("个人中心应仅返脱敏手机号、拦截非法头像地址、在写库失败时补偿删新头像并拒绝绑号冲突合并")
    void profileServiceShouldMaskPhoneGuardAvatarAndCompensate() {
        ExtMemberUserMapper userMapper = mock(ExtMemberUserMapper.class);
        ExtMemberIdentityMapper identityMapper = mock(ExtMemberIdentityMapper.class);
        ExtMemberClientMapper clientMapper = mock(ExtMemberClientMapper.class);
        StorageOperations storage = mock(StorageOperations.class);
        when(storage.upload(any(StorageUploadRequest.class))).thenAnswer(inv -> {
            StorageObject obj = new StorageObject();
            obj.setPath("member-avatar/0/101/uploaded.png");
            return obj;
        });

        @SuppressWarnings("unchecked")
        ObjectProvider<StorageOperations> storageProvider = mock(ObjectProvider.class);
        when(storageProvider.getIfAvailable()).thenReturn(storage);
        @SuppressWarnings("unchecked")
        ObjectProvider<MemberSmsOtpStore> otpProvider = mock(ObjectProvider.class);
        MemberSmsOtpStore otpStore = mock(MemberSmsOtpStore.class);
        when(otpProvider.getIfAvailable()).thenReturn(otpStore);

        SolidExtMemberProperties props = new SolidExtMemberProperties();
        props.setEnabled(true);
        props.getSms().setEnabled(true);

        MemberAvatarUrlResolver urlResolver = new MemberAvatarUrlResolver(storageProvider);
        MemberAvatarStorageHelper avatarHelper = new MemberAvatarStorageHelper(storageProvider, urlResolver, props);
        RemoteMemberAuthServiceImpl remoteAuth = mock(RemoteMemberAuthServiceImpl.class);

        ExtMemberUser member = new ExtMemberUser();
        member.setId(101L);
        member.setTenantId(0L);
        member.setMemberNo("M101");
        member.setNickname("小陈");
        member.setPhone("13800138999");
        member.setStatus(CommonStatusEnum.NORMAL.getCode());
        when(userMapper.selectOne(any())).thenReturn(member);

        MemberProfileService service = new MemberProfileService(
                userMapper,
                identityMapper,
                clientMapper,
                urlResolver,
                avatarHelper,
                mock(MemberTenantRouteResolver.class),
                remoteAuth,
                null,
                otpProvider,
                storageProvider,
                props,
                null
        );

        // 1. 仅返脱敏手机号
        MemberProfileVO vo = service.getProfile(0L, 101L);
        assertThat(vo.getPhoneMasked()).isEqualTo("138****8999");
        assertThat(vo.isPhoneBound()).isTrue();

        // 2. 拒绝 http:// / javascript: / 越权对象键
        for (String badAvatar : List.of("http://evil.com/a.png", "javascript:alert(1)", "member-avatar/0/999/../a.png")) {
            MemberProfileUpdateRequest badReq = new MemberProfileUpdateRequest();
            badReq.setAvatarUrl(badAvatar);
            assertThatThrownBy(() -> service.updateProfile(0L, 101L, badReq))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code")
                    .isEqualTo(CommonBizResultCode.PARAM_INVALID.getCode());
        }

        // 3. 写库失败补偿删除新头像
        when(userMapper.update(any(), any())).thenThrow(new IllegalStateException("db write error"));
        assertThatThrownBy(() -> service.uploadAvatar(0L, 101L, VALID_PNG_BYTES, "avatar.png", "image/png"))
                .isInstanceOf(IllegalStateException.class);
        verify(storage).delete("member-avatar/0/101/uploaded.png");

        // 4. 短信绑号冲突拒绝（127003）
        when(otpStore.verifyAndConsume(0L, MemberSmsScene.BIND_PHONE, "13900139000", "123456"))
                .thenReturn(MemberSmsVerifyStatus.CONSUMED);
        when(remoteAuth.bindPhoneForMember(0L, 101L, "13900139000"))
                .thenThrow(new BusinessException(ExtMemberResultCode.PHONE_ALREADY_BOUND));
        MemberBindPhoneRequest bindReq = new MemberBindPhoneRequest();
        bindReq.setPhone("13900139000");
        bindReq.setCode("123456");
        assertThatThrownBy(() -> service.bindPhone(0L, 101L, bindReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtMemberResultCode.PHONE_ALREADY_BOUND.getCode());
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("只读共享 Redis 核销存储应共享 MemberSmsKeys 键规范并禁止任何写入操作")
    void readOnlyRedisStoreShouldVerifyAndBlockWrites() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        RedisReadOnlyMemberSmsOtpStore store = new RedisReadOnlyMemberSmsOtpStore(redis);

        String codeKey = MemberSmsKeys.codeKey(MemberSmsScene.BIND_PHONE, 3L, "13800138000");
        when(redis.execute(any(RedisScript.class), eq(List.of(codeKey)), eq("654321")))
                .thenReturn(1L, 2L, 3L, 0L);

        assertThat(store.verifyAndConsume(3L, MemberSmsScene.BIND_PHONE, "13800138000", "654321"))
                .isEqualTo(MemberSmsVerifyStatus.CONSUMED);
        assertThat(store.verifyAndConsume(3L, MemberSmsScene.BIND_PHONE, "13800138000", "654321"))
                .isEqualTo(MemberSmsVerifyStatus.INVALID);
        assertThat(store.verifyAndConsume(3L, MemberSmsScene.BIND_PHONE, "13800138000", "654321"))
                .isEqualTo(MemberSmsVerifyStatus.FROZEN);
        assertThat(store.verifyAndConsume(3L, MemberSmsScene.BIND_PHONE, "13800138000", "654321"))
                .isEqualTo(MemberSmsVerifyStatus.EXPIRED_OR_MISSING);

        SolidExtMemberProperties props = new SolidExtMemberProperties();
        assertThatThrownBy(() -> store.checkSendAllowed(3L, MemberSmsScene.BIND_PHONE, "13800138000", null, props))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> store.issueCode(3L, MemberSmsScene.BIND_PHONE, "13800138000", null, "123456", props))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> store.rollbackIssuedCode(3L, MemberSmsScene.BIND_PHONE, "13800138000", "123456"))
                .isInstanceOf(UnsupportedOperationException.class);
    }
}
