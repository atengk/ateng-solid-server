package io.github.atengk.solid.ext.member.storage;

import cn.dev33.satoken.session.SaTerminalInfo;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.mybatisplus.handler.EncryptTypeHandler;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.boot.social.model.SocialCallback;
import io.github.atengk.boot.social.model.SocialExchangeResult;
import io.github.atengk.boot.social.model.SocialToken;
import io.github.atengk.boot.social.model.SocialUser;
import io.github.atengk.boot.social.template.SocialAuthTemplate;
import io.github.atengk.boot.storage.model.StorageObject;
import io.github.atengk.boot.storage.model.StorageUploadRequest;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.common.spi.member.MemberAccountDeletionGuard;
import io.github.atengk.solid.common.spi.member.MemberDeletionBlockResult;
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
import io.github.atengk.solid.ext.member.storage.request.MemberBindAppleRequest;
import io.github.atengk.solid.ext.member.storage.request.MemberBindPhoneRequest;
import io.github.atengk.solid.ext.member.storage.request.MemberBindWxAppRequest;
import io.github.atengk.solid.ext.member.storage.request.MemberDeleteAccountRequest;
import io.github.atengk.solid.ext.member.storage.request.MemberProfileUpdateRequest;
import io.github.atengk.solid.ext.member.storage.service.MemberProfileService;
import io.github.atengk.solid.ext.member.storage.service.RemoteMemberAuthServiceImpl;
import io.github.atengk.solid.ext.member.storage.support.MemberAvatarStorageHelper;
import io.github.atengk.solid.ext.member.storage.support.MemberAvatarUrlResolver;
import io.github.atengk.solid.ext.member.storage.support.MemberSocialLoginHelper;
import io.github.atengk.solid.ext.member.storage.support.MemberTenantRouteResolver;
import io.github.atengk.solid.ext.member.storage.support.RedisReadOnlyMemberSmsOtpStore;
import io.github.atengk.solid.ext.member.storage.vo.MemberBoundIdentityVO;
import io.github.atengk.solid.ext.member.storage.vo.MemberProfileVO;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.Stream;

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

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("第三方身份管理：零敏感泄漏、MOCK 过滤、绑定冲突(127024)、最后凭证(127025)与 Apple 解绑尽力吊销")
    void shouldManageIdentitiesWithoutSensitiveLeaksOrUnsafeUnbind() {
        assertThat(MemberBoundIdentityVO.class.getDeclaredFields())
                .extracting(Field::getName)
                .containsExactlyInAnyOrder("serialVersionUID", "channelType", "boundTime", "lastLoginTime", "unbindable");

        ExtMemberUserMapper userMapper = mock(ExtMemberUserMapper.class);
        ExtMemberIdentityMapper identityMapper = mock(ExtMemberIdentityMapper.class);
        ExtMemberClientMapper clientMapper = mock(ExtMemberClientMapper.class);
        MemberTenantRouteResolver routeResolver = mock(MemberTenantRouteResolver.class);
        SocialAuthTemplate socialTemplate = mock(SocialAuthTemplate.class);
        ObjectProvider<SocialAuthTemplate> socialProvider = mock(ObjectProvider.class);
        when(socialProvider.getIfAvailable()).thenReturn(socialTemplate);
        MemberSocialLoginHelper socialHelper = new MemberSocialLoginHelper(socialProvider);

        SolidExtMemberProperties props = new SolidExtMemberProperties();
        props.setEnabled(true);
        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-28T08:00:00Z"), ZoneOffset.UTC);

        MemberProfileService service = new MemberProfileService(
                userMapper, identityMapper, clientMapper,
                new MemberAvatarUrlResolver(mock(ObjectProvider.class)),
                new MemberAvatarStorageHelper(mock(ObjectProvider.class), new MemberAvatarUrlResolver(mock(ObjectProvider.class)), props),
                routeResolver, mock(RemoteMemberAuthServiceImpl.class),
                null, mock(ObjectProvider.class), mock(ObjectProvider.class),
                props, null, socialHelper, mock(ObjectProvider.class), fixedClock
        );

        ExtMemberUser memberNoPhone = new ExtMemberUser();
        memberNoPhone.setId(201L);
        memberNoPhone.setTenantId(0L);
        memberNoPhone.setStatus(CommonStatusEnum.NORMAL.getCode());
        when(userMapper.selectOne(any())).thenReturn(memberNoPhone);

        LocalDateTime t1 = LocalDateTime.of(2026, 12, 28, 7, 0);
        ExtMemberIdentity mockRow = buildIdentity(1L, 0L, 201L, "MOCK", "mock-app", "m-1", null, null, t1);
        ExtMemberIdentity appleRow = buildIdentity(2L, 0L, 201L, "APPLE", "com.solid.app", "sub-1", null, "rt-1", t1);

        // 1. 仅剩 1 个正式渠道（忽略 MOCK）且未绑手机 -> unbindable=false，解绑抛 127025
        when(identityMapper.selectList(any())).thenReturn(List.of(mockRow, appleRow));
        List<MemberBoundIdentityVO> singleList = service.listIdentities(0L, 201L);
        assertThat(singleList).hasSize(1);
        assertThat(singleList.getFirst().getChannelType()).isEqualTo("APPLE");
        assertThat(singleList.getFirst().isUnbindable()).isFalse();

        assertThatThrownBy(() -> service.unbindIdentity(0L, 201L, "WECHAT_APP"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtMemberResultCode.IDENTITY_NOT_FOUND.getCode());
        assertThatThrownBy(() -> service.unbindIdentity(0L, 201L, "APPLE"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtMemberResultCode.CANNOT_UNBIND_LAST_CREDENTIAL.getCode());

        // 2. 绑定微信 App 命中他人 openId -> 127024
        ExtMemberClient wxAppClient = new ExtMemberClient();
        wxAppClient.setTenantId(0L);
        wxAppClient.setChannelType("WECHAT_APP");
        wxAppClient.setAppId("wx-app-1");
        when(routeResolver.resolve(any(), any(), any(), any(), eq(false)))
                .thenReturn(new MemberTenantRouteResolver.ResolvedRoute(false, 0L, "", null, null));
        when(routeResolver.requireActiveCredentialClient(any(), eq("WECHAT_APP"), any())).thenReturn(wxAppClient);
        when(socialTemplate.directExchangeUser(eq("extmember_social_t0_WECHAT_APP_wx-app-1"), any(SocialCallback.class)))
                .thenReturn(SocialExchangeResult.builder()
                        .socialUser(SocialUser.builder().openId("o-other").unionId("u-1").build())
                        .build());
        when(identityMapper.selectOne(any())).thenReturn(
                buildIdentity(99L, 0L, 999L, "WECHAT_APP", "wx-app-1", "o-other", "u-1", null, t1)
        );
        MemberBindWxAppRequest bindWxReq = new MemberBindWxAppRequest();
        bindWxReq.setCode("c-1");
        assertThatThrownBy(() -> service.bindWxApp(0L, 201L, bindWxReq, null, null))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtMemberResultCode.IDENTITY_ALREADY_BOUND.getCode());

        // 3. 绑定 Apple 命中他人 sub -> 127024
        ExtMemberClient appleClient = new ExtMemberClient();
        appleClient.setTenantId(0L);
        appleClient.setChannelType("APPLE");
        appleClient.setAppId("com.solid.app");
        when(routeResolver.requireActiveCredentialClient(any(), eq("APPLE"), any())).thenReturn(appleClient);
        when(socialTemplate.directExchangeUser(eq("extmember_social_t0_APPLE_com.solid.app"), any(SocialCallback.class)))
                .thenReturn(SocialExchangeResult.builder()
                        .socialUser(SocialUser.builder().openId("sub-other").token(SocialToken.builder().refreshToken("rt-x").build()).build())
                        .build());
        when(identityMapper.selectOne(any())).thenReturn(
                buildIdentity(98L, 0L, 888L, "APPLE", "com.solid.app", "sub-other", null, "rt-x", t1)
        );
        MemberBindAppleRequest bindAppleReq = new MemberBindAppleRequest();
        bindAppleReq.setIdentityToken("id-token");
        assertThatThrownBy(() -> service.bindApple(0L, 201L, bindAppleReq, null, null))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtMemberResultCode.IDENTITY_ALREADY_BOUND.getCode());

        // 4. 补齐手机后解绑 Apple -> 允许解绑，触发 revokeToken 且上游异常不阻塞
        memberNoPhone.setPhone("13800138201");
        when(clientMapper.selectOne(any())).thenReturn(appleClient);
        doThrow(new RuntimeException("apple 500")).when(socialTemplate)
                .revokeToken("extmember_social_t0_APPLE_com.solid.app", "rt-1");
        List<MemberBoundIdentityVO> afterUnbind = service.unbindIdentity(0L, 201L, "APPLE");
        assertThat(afterUnbind).isEmpty();
        verify(identityMapper).delete(any());
        verify(socialTemplate).revokeToken("extmember_social_t0_APPLE_com.solid.app", "rt-1");
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("即时自助注销：确认校验、双轨认证(127018/127027)、守卫阻断(127026)与匿名化强退收尾")
    void shouldEnforceTwoTrackDeleteAccountGuardsAndPostCommitCleanup() {
        ExtMemberUserMapper userMapper = mock(ExtMemberUserMapper.class);
        ExtMemberIdentityMapper identityMapper = mock(ExtMemberIdentityMapper.class);
        ExtMemberClientMapper clientMapper = mock(ExtMemberClientMapper.class);
        StorageOperations storage = mock(StorageOperations.class);
        ObjectProvider<StorageOperations> storageProvider = mock(ObjectProvider.class);
        when(storageProvider.getIfAvailable()).thenReturn(storage);
        MemberSmsOtpStore otpStore = mock(MemberSmsOtpStore.class);
        ObjectProvider<MemberSmsOtpStore> otpProvider = mock(ObjectProvider.class);
        when(otpProvider.getIfAvailable()).thenReturn(otpStore);
        SocialAuthTemplate socialTemplate = mock(SocialAuthTemplate.class);
        ObjectProvider<SocialAuthTemplate> socialProvider = mock(ObjectProvider.class);
        when(socialProvider.getIfAvailable()).thenReturn(socialTemplate);
        MemberAccountDeletionGuard guard = mock(MemberAccountDeletionGuard.class);
        ObjectProvider<MemberAccountDeletionGuard> guardsProvider = mock(ObjectProvider.class);
        when(guardsProvider.orderedStream()).thenAnswer(inv -> Stream.of(guard));

        SolidExtMemberProperties props = new SolidExtMemberProperties();
        props.setEnabled(true);
        props.getSms().setEnabled(true);
        props.setAccountDeleteReauthWindow(Duration.ofMinutes(15));
        Instant now = Instant.parse("2026-12-28T08:00:00Z");
        Clock fixedClock = Clock.fixed(now, ZoneOffset.UTC);

        MemberAvatarUrlResolver urlResolver = new MemberAvatarUrlResolver(storageProvider);
        MemberAvatarStorageHelper avatarHelper = new MemberAvatarStorageHelper(storageProvider, urlResolver, props);
        MemberProfileService service = new MemberProfileService(
                userMapper, identityMapper, clientMapper, urlResolver, avatarHelper,
                mock(MemberTenantRouteResolver.class), mock(RemoteMemberAuthServiceImpl.class),
                null, otpProvider, storageProvider, props, null,
                new MemberSocialLoginHelper(socialProvider), guardsProvider, fixedClock
        );

        // 1. 未勾选 confirmed 拒绝
        MemberDeleteAccountRequest unconfirmed = new MemberDeleteAccountRequest();
        unconfirmed.setConfirmed(false);
        assertThatThrownBy(() -> service.deleteAccount(0L, 301L, unconfirmed))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(CommonBizResultCode.PARAM_INVALID.getCode());

        // 2. 纯三方会员超 15 分钟窗口 -> 127027
        ExtMemberUser socialMember = new ExtMemberUser();
        socialMember.setId(301L);
        socialMember.setTenantId(0L);
        socialMember.setAvatarUrl("member-avatar/0/301/old.png");
        socialMember.setStatus(CommonStatusEnum.NORMAL.getCode());
        when(userMapper.selectOne(any())).thenReturn(socialMember);

        MemberDeleteAccountRequest confirmed = new MemberDeleteAccountRequest();
        confirmed.setConfirmed(true);
        try (MockedStatic<LoginHelper> helper = Mockito.mockStatic(LoginHelper.class)) {
            SaTerminalInfo expiredTerminal = new SaTerminalInfo();
            expiredTerminal.setExtra(MemberProfileService.TERMINAL_EXTRA_LOGIN_AT_EPOCH_SEC,
                    now.minusSeconds(901).getEpochSecond());
            helper.when(() -> LoginHelper.getTerminalInfo(SolidConstants.APP_LOGIN_TYPE)).thenReturn(expiredTerminal);
            assertThatThrownBy(() -> service.deleteAccount(0L, 301L, confirmed))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code")
                    .isEqualTo(ExtMemberResultCode.ACCOUNT_DELETE_REAUTH_REQUIRED.getCode());

            // 3. 窗口内但下游守卫阻断 -> 127026
            SaTerminalInfo freshTerminal = new SaTerminalInfo();
            freshTerminal.setExtra(MemberProfileService.TERMINAL_EXTRA_LOGIN_AT_EPOCH_SEC,
                    now.minusSeconds(60).getEpochSecond());
            helper.when(() -> LoginHelper.getTerminalInfo(SolidConstants.APP_LOGIN_TYPE)).thenReturn(freshTerminal);
            when(guard.checkCanDelete(0L, 301L))
                    .thenReturn(MemberDeletionBlockResult.blocked("存在未完结的商城订单"));
            assertThatThrownBy(() -> service.deleteAccount(0L, 301L, confirmed))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("存在未完结的商城订单")
                    .extracting("code")
                    .isEqualTo(ExtMemberResultCode.ACCOUNT_DELETE_BLOCKED.getCode());

            // 4. 守卫放行后执行匿名化软删、身份清空、删旧头像、全端强退与 Apple 吊销降级
            when(guard.checkCanDelete(0L, 301L)).thenReturn(MemberDeletionBlockResult.allowed());
            ExtMemberIdentity appleIdentity = buildIdentity(
                    11L, 0L, 301L, "APPLE", "com.solid.app", "sub-301", null, "rt-301", LocalDateTime.now(fixedClock)
            );
            when(identityMapper.selectList(any())).thenReturn(List.of(appleIdentity));
            ExtMemberClient appleClient = new ExtMemberClient();
            appleClient.setTenantId(0L);
            when(clientMapper.selectOne(any())).thenReturn(appleClient);
            doThrow(new RuntimeException("apple down")).when(socialTemplate)
                    .revokeToken("extmember_social_t0_APPLE_com.solid.app", "rt-301");
            helper.when(() -> LoginHelper.buildCompositeLoginId("0", "301")).thenReturn("0:301");

            service.deleteAccount(0L, 301L, confirmed);
            verify(userMapper).update(any(), any());
            verify(userMapper).deleteById(301L);
            verify(identityMapper).delete(any());
            verify(storage).deleteAfterCommit("member-avatar/0/301/old.png");
            helper.verify(() -> LoginHelper.kickoutByLoginType(SolidConstants.APP_LOGIN_TYPE, "0:301"));
            verify(socialTemplate).revokeToken("extmember_social_t0_APPLE_com.solid.app", "rt-301");
        }

        // 5. 手机会员错误短信验证码 -> 127018
        ExtMemberUser phoneMember = new ExtMemberUser();
        phoneMember.setId(302L);
        phoneMember.setTenantId(0L);
        phoneMember.setPhone("13800138302");
        phoneMember.setStatus(CommonStatusEnum.NORMAL.getCode());
        when(userMapper.selectOne(any())).thenReturn(phoneMember);
        when(otpStore.verifyAndConsume(0L, MemberSmsScene.DELETE_ACCOUNT, "13800138302", "000000"))
                .thenReturn(MemberSmsVerifyStatus.INVALID);
        MemberDeleteAccountRequest badSmsReq = new MemberDeleteAccountRequest();
        badSmsReq.setConfirmed(true);
        badSmsReq.setSmsCode("000000");
        assertThatThrownBy(() -> service.deleteAccount(0L, 302L, badSmsReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtMemberResultCode.SMS_CODE_INVALID.getCode());
    }

    private static ExtMemberIdentity buildIdentity(
            Long id,
            Long tenantId,
            Long memberId,
            String channelType,
            String appId,
            String openId,
            String unionId,
            String revokeToken,
            LocalDateTime time
    ) {
        ExtMemberIdentity identity = new ExtMemberIdentity();
        identity.setId(id);
        identity.setTenantId(tenantId);
        identity.setMemberId(memberId);
        identity.setChannelType(channelType);
        identity.setAppId(appId);
        identity.setOpenId(openId);
        identity.setUnionId(unionId);
        identity.setRevokeToken(revokeToken);
        identity.setBoundTime(time);
        identity.setLastLoginTime(time);
        return identity;
    }
}
