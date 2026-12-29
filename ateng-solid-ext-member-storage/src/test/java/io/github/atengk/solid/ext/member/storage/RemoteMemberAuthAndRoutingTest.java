package io.github.atengk.solid.ext.member.storage;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.mybatisplus.handler.EncryptTypeHandler;
import io.github.atengk.boot.social.exception.SocialAuthException;
import io.github.atengk.boot.social.model.SocialCallback;
import io.github.atengk.boot.social.model.SocialExchangeResult;
import io.github.atengk.boot.social.model.SocialToken;
import io.github.atengk.boot.social.model.SocialUser;
import io.github.atengk.boot.social.template.SocialAuthTemplate;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.member.api.command.AppleLoginCommand;
import io.github.atengk.solid.ext.member.api.command.CheckAppVersionCommand;
import io.github.atengk.solid.ext.member.api.command.MockMemberLoginCommand;
import io.github.atengk.solid.ext.member.api.command.ResolveMemberBootConfigCommand;
import io.github.atengk.solid.ext.member.api.command.WechatAppLoginCommand;
import io.github.atengk.solid.ext.member.api.dto.MemberAppVersionCheckDTO;
import io.github.atengk.solid.ext.member.api.dto.MemberBootConfigDTO;
import io.github.atengk.solid.ext.member.api.dto.MemberLoginResultDTO;
import io.github.atengk.solid.ext.member.api.dto.MemberSummaryDTO;
import io.github.atengk.solid.ext.member.api.properties.SolidExtMemberProperties;
import io.github.atengk.solid.ext.member.api.result.ExtMemberResultCode;
import io.github.atengk.solid.ext.member.storage.entity.ExtMemberClient;
import io.github.atengk.solid.ext.member.storage.entity.ExtMemberIdentity;
import io.github.atengk.solid.ext.member.storage.entity.ExtMemberUser;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberClientMapper;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberIdentityMapper;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberUserMapper;
import io.github.atengk.solid.ext.member.storage.service.MemberAppVersionAdminService;
import io.github.atengk.solid.ext.member.storage.service.RemoteMemberAuthServiceImpl;
import io.github.atengk.solid.ext.member.storage.service.RemoteMemberServiceImpl;
import io.github.atengk.solid.ext.member.storage.support.MemberCryptoSupport;
import io.github.atengk.solid.ext.member.storage.support.MemberSocialLoginHelper;
import io.github.atengk.solid.ext.member.storage.support.MemberTenantRouteResolver;
import io.github.atengk.solid.system.api.dto.TenantAuthDTO;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.env.MockEnvironment;

import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link MemberTenantRouteResolver} 路由真值表全分支、自助绑号冲突拒止（{@code 127003}）
 * 与 {@link RemoteMemberServiceImpl} 批量查询/OpenID 查询单元测试。
 *
 * @author Ateng
 * @since 2026-12-24
 */
class RemoteMemberAuthAndRoutingTest {

    @BeforeAll
    static void initTableInfos() {
        MybatisConfiguration cfg = new MybatisConfiguration();
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(cfg, "");
        initIfAbsent(assistant, ExtMemberClient.class);
        initIfAbsent(assistant, ExtMemberUser.class);
        initIfAbsent(assistant, ExtMemberIdentity.class);
        EncryptTypeHandler.setGlobalSecretKey("ateng-solid-test-deterministic-key-32b");
    }

    @Test
    @DisplayName("路由真值表应当完整覆盖单租户、未知/停用应用、独立防串租户、平台聚合与套餐门禁")
    void shouldResolveAllRoutingTruthTableBranches() {
        ExtMemberClientMapper clientMapper = mock(ExtMemberClientMapper.class);
        SolidTenantProperties tenantProps = new SolidTenantProperties();
        RemoteTenantService tenantService = mock(RemoteTenantService.class);
        RemoteExtensionService extService = mock(RemoteExtensionService.class);
        SolidExtensionDescriptor mallDescriptor = mock(SolidExtensionDescriptor.class);
        when(mallDescriptor.getExtensionId()).thenReturn("mall");

        MemberTenantRouteResolver resolver = new MemberTenantRouteResolver(
                clientMapper,
                providerOf(tenantProps),
                providerOf(tenantService),
                providerOf(extService),
                streamProviderOf(mallDescriptor)
        );

        // 1. 单租户模式锁定 0L，非 0 抛 101005
        tenantProps.setEnabled(false);
        when(tenantService.getTenantById(0L)).thenReturn(TenantAuthDTO.builder().tenantId(0L).tenantName("平台").build());
        assertThat(resolver.resolve(null, null, false).effectiveTenantId()).isZero();
        assertThatThrownBy(() -> resolver.resolve(null, "2001", false))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(SolidConstants.TENANT_UNAVAILABLE_CODE);

        // 2. 多租户未知/停用应用 Fail-Closed
        tenantProps.setEnabled(true);
        when(clientMapper.selectOne(any())).thenReturn(null);
        assertThatThrownBy(() -> resolver.resolve("wx-missing", "2001", false))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtMemberResultCode.CLIENT_NOT_FOUND.getCode());

        ExtMemberClient disabled = buildClient(2001L, "wx-disabled", 0, 1);
        when(clientMapper.selectOne(any())).thenReturn(disabled);
        assertThatThrownBy(() -> resolver.resolve("wx-disabled", null, false))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtMemberResultCode.CLIENT_DISABLED.getCode());

        // 3. 独立小程序防串租户 127008
        ExtMemberClient standalone = buildClient(2001L, "wx-store-a", 0, 0);
        when(clientMapper.selectOne(any())).thenReturn(standalone);
        assertThatThrownBy(() -> resolver.resolve("wx-store-a", "2002", false))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtMemberResultCode.CLIENT_TENANT_MISMATCH.getCode());

        // 4. 套餐未授权 member -> 127023
        when(tenantService.isTenantAvailable(2001L)).thenReturn(true);
        when(tenantService.getTenantById(2001L)).thenReturn(TenantAuthDTO.builder().tenantId(2001L).tenantName("门店A").build());
        when(extService.resolveTenantGrantedExtensions(2001L, List.of("member"))).thenReturn(List.of());
        assertThatThrownBy(() -> resolver.resolve("wx-store-a", "2001", false))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtMemberResultCode.EXTENSION_NOT_GRANTED.getCode());

        // 5. 平台聚合态切目标商家租户并弱探测 mallEnabled / wechatAppEnabled / appleLoginEnabled
        ExtMemberClient aggregated = buildClient(0L, "wx-platform", 1, 0);
        when(clientMapper.selectOne(any())).thenReturn(aggregated, null, null);
        when(extService.resolveTenantGrantedExtensions(2001L, List.of("member"))).thenReturn(List.of("member"));
        when(extService.resolveTenantGrantedExtensions(2001L, List.of("mall"))).thenReturn(List.of("mall"));

        RemoteMemberAuthServiceImpl authService = new RemoteMemberAuthServiceImpl(
                mock(ExtMemberUserMapper.class),
                mock(ExtMemberIdentityMapper.class),
                resolver,
                null,
                null,
                new SolidExtMemberProperties(),
                new MockEnvironment(),
                null
        );
        MemberBootConfigDTO bootConfig = authService.resolveBootConfig(
                ResolveMemberBootConfigCommand.builder().mpAppId("wx-platform").requestedTenantId("2001").build());
        assertThat(bootConfig.getEffectiveTenantId()).isEqualTo(2001L);
        assertThat(bootConfig.getClientMode()).isEqualTo(MemberCryptoSupport.CLIENT_MODE_PLATFORM_AGGREGATED);
        assertThat(bootConfig.isMallEnabled()).isTrue();
        assertThat(bootConfig.isWechatMpEnabled()).isTrue();
        assertThat(bootConfig.isWechatAppEnabled()).isFalse();
        assertThat(bootConfig.isAppleLoginEnabled()).isFalse();
    }

    @Test
    @DisplayName("自助绑定手机号命中同租户其他会员时必须拒绝并返回 127003 不静默合并")
    void shouldRejectPhoneBindConflictWithoutMerge() {
        ExtMemberUserMapper userMapper = mock(ExtMemberUserMapper.class);
        ExtMemberUser current = new ExtMemberUser();
        current.setId(100L);
        current.setTenantId(2001L);
        current.setStatus(0);

        ExtMemberUser another = new ExtMemberUser();
        another.setId(200L);
        another.setTenantId(2001L);
        another.setPhone("13800138000");

        when(userMapper.selectOne(any())).thenReturn(current).thenReturn(another);

        RemoteMemberAuthServiceImpl service = new RemoteMemberAuthServiceImpl(
                userMapper, null, null, null, null, new SolidExtMemberProperties(), new MockEnvironment(), null);
        assertThatThrownBy(() -> service.bindPhoneForMember(2001L, 100L, "13800138000"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtMemberResultCode.PHONE_ALREADY_BOUND.getCode());
    }

    @Test
    @DisplayName("RemoteMemberServiceImpl 批量查询防 N+1 且 findMemberOpenId 精确返回")
    void shouldBatchQueryMembersAndFindOpenId() {
        ExtMemberUserMapper userMapper = mock(ExtMemberUserMapper.class);
        ExtMemberIdentityMapper identityMapper = mock(ExtMemberIdentityMapper.class);
        ExtMemberUser u1 = new ExtMemberUser();
        u1.setId(1L);
        u1.setTenantId(2001L);
        u1.setMemberNo("M1");
        u1.setNickname("张三");
        when(userMapper.selectList(any())).thenReturn(List.of(u1));

        ExtMemberIdentity id = new ExtMemberIdentity();
        id.setOpenId("o-1");
        when(identityMapper.selectOne(any())).thenReturn(id);

        RemoteMemberServiceImpl service = new RemoteMemberServiceImpl(userMapper, identityMapper, null);
        assertThat(service.listMembersByIds(2001L, List.of())).isEmpty();
        List<MemberSummaryDTO> list = service.listMembersByIds(2001L, List.of(1L, 1L, 2L));
        assertThat(list).hasSize(1);
        assertThat(list.getFirst().getMemberNo()).isEqualTo("M1");
        assertThat(service.findMemberOpenId(2001L, 1L, "WECHAT_MP", "wx1")).isEqualTo("o-1");
    }

    @Test
    @DisplayName("同租户不同自定义手机号未显式传 openId 调用 loginByMock 应当派生互异脱敏 openId 避免唯一键冲突")
    void shouldDeriveDistinctHashedOpenIdsForCustomMockPhones() {
        ExtMemberUserMapper userMapper = mock(ExtMemberUserMapper.class);
        ExtMemberIdentityMapper identityMapper = mock(ExtMemberIdentityMapper.class);
        MemberTenantRouteResolver routeResolver = mock(MemberTenantRouteResolver.class);
        SolidExtMemberProperties memberProps = new SolidExtMemberProperties();
        memberProps.setMockLoginEnabled(true);

        when(routeResolver.resolve(any(), any(), any(), any(), any(Boolean.class)))
                .thenReturn(new MemberTenantRouteResolver.ResolvedRoute(
                        true,
                        2001L,
                        "测试门店",
                        null,
                        MemberCryptoSupport.CLIENT_MODE_PLATFORM_AGGREGATED
                ));
        when(userMapper.selectOne(any())).thenReturn(null);
        when(userMapper.insert(any(ExtMemberUser.class))).thenAnswer(inv -> {
            ExtMemberUser entity = inv.getArgument(0);
            entity.setId(entity.getNickname().contains("甲") ? 101L : 102L);
            return 1;
        });

        RemoteMemberAuthServiceImpl authService = new RemoteMemberAuthServiceImpl(
                userMapper,
                identityMapper,
                routeResolver,
                null,
                null,
                memberProps,
                new MockEnvironment(),
                null
        );

        String phone1 = "13600001111";
        String phone2 = "13600002222";
        authService.loginByMock(MockMemberLoginCommand.builder()
                .requestedTenantId("2001")
                .phone(phone1)
                .nickname("买家甲")
                .build());
        authService.loginByMock(MockMemberLoginCommand.builder()
                .requestedTenantId("2001")
                .phone(phone2)
                .nickname("买家乙")
                .build());

        ArgumentCaptor<ExtMemberIdentity> captor = ArgumentCaptor.forClass(ExtMemberIdentity.class);
        verify(identityMapper, times(2)).insert(captor.capture());
        List<ExtMemberIdentity> inserted = captor.getAllValues();
        String openId1 = inserted.get(0).getOpenId();
        String openId2 = inserted.get(1).getOpenId();

        assertThat(openId1).startsWith("mock-open-id-").doesNotContain(phone1);
        assertThat(openId2).startsWith("mock-open-id-").doesNotContain(phone2);
        assertThat(openId1).isNotEqualTo(openId2);
    }

    @Test
    @DisplayName("Mock 登录在手机号密文版本变化或已换绑时应按 mock openId 复用既有会员且不重复插入")
    void shouldReuseMemberByMockOpenIdWhenPhoneNotMatched() {
        ExtMemberUserMapper userMapper = mock(ExtMemberUserMapper.class);
        ExtMemberIdentityMapper identityMapper = mock(ExtMemberIdentityMapper.class);
        MemberTenantRouteResolver routeResolver = mock(MemberTenantRouteResolver.class);
        SolidExtMemberProperties memberProps = new SolidExtMemberProperties();
        memberProps.setMockLoginEnabled(true);

        when(routeResolver.resolve(any(), any(), any(), any(), any(Boolean.class)))
                .thenReturn(new MemberTenantRouteResolver.ResolvedRoute(
                        true,
                        0L,
                        "平台默认租户",
                        null,
                        MemberCryptoSupport.CLIENT_MODE_PLATFORM_AGGREGATED
                ));

        ExtMemberIdentity existingIdentity = new ExtMemberIdentity();
        existingIdentity.setId(9001L);
        existingIdentity.setTenantId(0L);
        existingIdentity.setMemberId(8001L);
        existingIdentity.setChannelType("MOCK");
        existingIdentity.setAppId("mock-app");
        existingIdentity.setOpenId("mock-open-id-0001");

        ExtMemberUser existingMember = new ExtMemberUser();
        existingMember.setId(8001L);
        existingMember.setTenantId(0L);
        existingMember.setMemberNo("M8001");
        existingMember.setNickname("体验会员_0001");
        existingMember.setStatus(0);

        when(identityMapper.selectOne(any())).thenReturn(existingIdentity);
        when(userMapper.selectOne(any())).thenReturn(existingMember);

        RemoteMemberAuthServiceImpl authService = new RemoteMemberAuthServiceImpl(
                userMapper,
                identityMapper,
                routeResolver,
                null,
                null,
                memberProps,
                new MockEnvironment(),
                null
        );

        MemberLoginResultDTO result = authService.loginByMock(MockMemberLoginCommand.builder()
                .requestedTenantId("0")
                .build());

        assertThat(result.getMemberId()).isEqualTo(8001L);
        assertThat(result.isNewMember()).isFalse();
        verify(userMapper, never()).insert(any(ExtMemberUser.class));
        verify(identityMapper, never()).insert(any(ExtMemberIdentity.class));
    }

    @Test
    @DisplayName("多端请求头归一、独立态禁回落平台共享凭据与 MOBILE_APP 下 wechatMpEnabled=false")
    void shouldRouteMultiClientHeadersAndEnforceStandaloneCredentialBoundary() {
        ExtMemberClientMapper clientMapper = mock(ExtMemberClientMapper.class);
        SolidTenantProperties tenantProps = new SolidTenantProperties();
        tenantProps.setEnabled(true);
        RemoteTenantService tenantService = mock(RemoteTenantService.class);
        RemoteExtensionService extService = mock(RemoteExtensionService.class);
        when(tenantService.isTenantAvailable(2001L)).thenReturn(true);
        when(tenantService.getTenantById(2001L)).thenReturn(TenantAuthDTO.builder().tenantId(2001L).tenantName("独立品牌店").build());
        when(extService.resolveTenantGrantedExtensions(2001L, List.of("member"))).thenReturn(List.of("member"));
        when(extService.resolveTenantGrantedExtensions(2001L, List.of("mall"))).thenReturn(List.of());

        MemberTenantRouteResolver resolver = new MemberTenantRouteResolver(
                clientMapper,
                providerOf(tenantProps),
                providerOf(tenantService),
                providerOf(extService),
                streamProviderOf(mock(SolidExtensionDescriptor.class))
        );

        // 1. 非法渠道头拒绝 -> 127012
        assertThatThrownBy(() -> resolver.resolve("brand-app-1", "UNKNOWN_CH", null, null, false))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtMemberResultCode.CLIENT_CONFIG_INVALID.getCode());

        // 2. X-Client-App-Id 缺省渠道默认按 MOBILE_APP 解析并锁定 STANDALONE，boot-config 精确探测能力位
        ExtMemberClient standaloneMobile = buildClient(2001L, MemberCryptoSupport.CHANNEL_MOBILE_APP, "brand-app-1", 0, 0);
        ExtMemberClient standaloneWxApp = buildClient(2001L, MemberCryptoSupport.CHANNEL_WECHAT_APP, "wx-brand-app", 0, 0);
        when(clientMapper.selectOne(any())).thenReturn(standaloneMobile);
        MemberTenantRouteResolver.ResolvedRoute standaloneRoute = resolver.resolve("brand-app-1", null, null, null, false);
        assertThat(standaloneRoute.effectiveTenantId()).isEqualTo(2001L);
        assertThat(standaloneRoute.clientMode()).isEqualTo(MemberCryptoSupport.CLIENT_MODE_STANDALONE);

        RemoteMemberAuthServiceImpl authService = new RemoteMemberAuthServiceImpl(
                mock(ExtMemberUserMapper.class),
                mock(ExtMemberIdentityMapper.class),
                resolver,
                null,
                null,
                new SolidExtMemberProperties(),
                new MockEnvironment(),
                null
        );
        when(clientMapper.selectOne(any())).thenReturn(standaloneMobile, standaloneWxApp, null);
        MemberBootConfigDTO bootCfg = authService.resolveBootConfig(
                ResolveMemberBootConfigCommand.builder().clientAppId("brand-app-1").build()
        );
        assertThat(bootCfg.isWechatMpEnabled()).isFalse();
        assertThat(bootCfg.isWechatAppEnabled()).isTrue();
        assertThat(bootCfg.isAppleLoginEnabled()).isFalse();

        // 3. STANDALONE 态未显式传 appId 时严禁回落平台租户 0 共享凭据（仅查询当前租户 1 次）
        clearInvocations(clientMapper);
        when(clientMapper.selectOne(any())).thenReturn(null);
        assertThat(resolver.findActiveCredentialClient(standaloneRoute, MemberCryptoSupport.CHANNEL_WECHAT_APP, null)).isNull();
        verify(clientMapper, times(1)).selectOne(any());

        // 4. STANDALONE 态显式引用平台共享凭据必须拒绝 -> 127008
        ExtMemberClient platformSharedWxApp = buildClient(0L, MemberCryptoSupport.CHANNEL_WECHAT_APP, "wx-shared-app", 1, 0);
        when(clientMapper.selectOne(any())).thenReturn(platformSharedWxApp);
        assertThatThrownBy(() -> resolver.findActiveCredentialClient(standaloneRoute, MemberCryptoSupport.CHANNEL_WECHAT_APP, "wx-shared-app"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtMemberResultCode.CLIENT_TENANT_MISMATCH.getCode());

        // 5. PLATFORM_AGGREGATED 态在租户 2001 无私有凭据时允许回落平台共享凭据
        MemberTenantRouteResolver.ResolvedRoute aggregatedRoute = new MemberTenantRouteResolver.ResolvedRoute(
                true, 2001L, "门店", buildClient(0L, MemberCryptoSupport.CHANNEL_MOBILE_APP, "agg-app", 1, 0),
                MemberCryptoSupport.CLIENT_MODE_PLATFORM_AGGREGATED
        );
        when(clientMapper.selectOne(any())).thenReturn(null).thenReturn(platformSharedWxApp);
        ExtMemberClient resolvedShared =
                resolver.findActiveCredentialClient(aggregatedRoute, MemberCryptoSupport.CHANNEL_WECHAT_APP, null);
        assertThat(resolvedShared).isSameAs(platformSharedWxApp);
    }

    @Test
    @DisplayName("MemberSocialLoginHelper 资料清洗与异常转译、微信 App unionId 归并、Apple 加密落 refresh_token 及 Mock 自定义设备")
    void shouldHandleSocialLoginHelpersMergeAppleAndMockDeviceType() {
        assertThat(MemberSocialLoginHelper.sanitizeNickname("  ", "兜底昵称")).isEqualTo("兜底昵称");
        assertThat(MemberSocialLoginHelper.sanitizeNickname("a".repeat(80), "兜底")).hasSize(64);
        assertThat(MemberSocialLoginHelper.sanitizeExternalHttpsAvatarUrl("http://insecure.example.com/a.png")).isNull();
        assertThat(MemberSocialLoginHelper.sanitizeExternalHttpsAvatarUrl("https://cdn.example.com/" + "a".repeat(520))).isNull();
        assertThat(MemberSocialLoginHelper.sanitizeExternalHttpsAvatarUrl("https://cdn.example.com/avatar.png"))
                .isEqualTo("https://cdn.example.com/avatar.png");

        SocialAuthTemplate socialTemplate = mock(SocialAuthTemplate.class);
        MemberSocialLoginHelper helper = new MemberSocialLoginHelper(providerOf(socialTemplate));

        when(socialTemplate.directExchangeUser(any(), any(SocialCallback.class))).thenThrow(new SocialAuthException("bad code"));
        assertThatThrownBy(() -> helper.exchangeWechatAppUser("extmember_social_t2001_WECHAT_APP_wx-a", "bad"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtMemberResultCode.WECHAT_APP_LOGIN_FAILED.getCode());
        assertThatThrownBy(() -> helper.exchangeAppleUser("extmember_social_t2001_APPLE_com.a", "bad-jwt", null, null, null))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtMemberResultCode.APPLE_LOGIN_FAILED.getCode());

        // 微信 App 经同租户 unionId 归并既有 WECHAT_MP 会员并补写 WECHAT_APP 身份
        ExtMemberUserMapper userMapper = mock(ExtMemberUserMapper.class);
        ExtMemberIdentityMapper identityMapper = mock(ExtMemberIdentityMapper.class);
        MemberTenantRouteResolver routeResolver = mock(MemberTenantRouteResolver.class);
        ExtMemberClient wxAppClient = buildClient(2001L, MemberCryptoSupport.CHANNEL_WECHAT_APP, "wx-app-01", 0, 0);
        ExtMemberClient appleClient = buildClient(2001L, MemberCryptoSupport.CHANNEL_APPLE, "com.example.app", 0, 0);
        MemberTenantRouteResolver.ResolvedRoute route = new MemberTenantRouteResolver.ResolvedRoute(
                true, 2001L, "门店", null, null);
        when(routeResolver.resolve(any(), any(), any(), any(), any(Boolean.class))).thenReturn(route);
        when(routeResolver.requireActiveCredentialClient(route, MemberCryptoSupport.CHANNEL_WECHAT_APP, null))
                .thenReturn(wxAppClient);
        when(routeResolver.requireActiveCredentialClient(route, MemberCryptoSupport.CHANNEL_APPLE, null))
                .thenReturn(appleClient);

        ExtMemberIdentity mpIdentity = new ExtMemberIdentity();
        mpIdentity.setId(91L);
        mpIdentity.setTenantId(2001L);
        mpIdentity.setMemberId(700L);
        mpIdentity.setChannelType(MemberCryptoSupport.CHANNEL_WECHAT_MP);
        mpIdentity.setUnionId("u-shared-1");

        ExtMemberUser existingMember = new ExtMemberUser();
        existingMember.setId(700L);
        existingMember.setTenantId(2001L);
        existingMember.setMemberNo("M700");
        existingMember.setNickname("小程序老用户");
        existingMember.setStatus(0);

        org.mockito.Mockito.reset(socialTemplate);
        when(socialTemplate.directExchangeUser(
                org.mockito.ArgumentMatchers.eq("extmember_social_t2001_WECHAT_APP_wx-app-01"), any(SocialCallback.class)))
                .thenReturn(SocialExchangeResult.builder()
                        .socialUser(SocialUser.builder()
                                .openId("o-app-1")
                                .unionId("u-shared-1")
                                .nickname("微信昵称")
                                .avatar("https://cdn.example.com/a.png")
                                .build())
                        .build());
        when(identityMapper.selectOne(any())).thenReturn(null, mpIdentity);
        when(userMapper.selectOne(any())).thenReturn(existingMember);

        SolidExtMemberProperties memberProps = new SolidExtMemberProperties();
        memberProps.setMockLoginEnabled(true);
        RemoteMemberAuthServiceImpl authService = new RemoteMemberAuthServiceImpl(
                userMapper, identityMapper, routeResolver, null, null, memberProps, new MockEnvironment(), null, helper);

        MemberLoginResultDTO wxAppRes = authService.loginByWechatApp(WechatAppLoginCommand.builder()
                .code("ok-code")
                .deviceType("APP-ANDROID")
                .build());
        assertThat(wxAppRes.getMemberId()).isEqualTo(700L);
        assertThat(wxAppRes.isNewMember()).isFalse();
        assertThat(wxAppRes.getDeviceType()).isEqualTo("APP-ANDROID");

        // Apple 首登建档，携带 refresh_token 落盘且不存 email
        when(socialTemplate.directExchangeUser(
                org.mockito.ArgumentMatchers.eq("extmember_social_t2001_APPLE_com.example.app"), any(SocialCallback.class)))
                .thenReturn(SocialExchangeResult.builder()
                        .socialUser(SocialUser.builder()
                                .openId("apple-sub-9999")
                                .email("relay@privaterelay.appleid.com")
                                .token(SocialToken.builder().refreshToken("apple-rt-initial").build())
                                .build())
                        .build());
        when(identityMapper.selectOne(any())).thenReturn(null);
        when(userMapper.insert(any(ExtMemberUser.class))).thenAnswer(inv -> {
            ExtMemberUser u = inv.getArgument(0);
            u.setId(801L);
            return 1;
        });

        MemberLoginResultDTO appleRes = authService.loginByApple(AppleLoginCommand.builder()
                .identityToken("valid-jwt")
                .authorizationCode("auth-code")
                .nickname("苹果用户昵称")
                .deviceType("APP-IOS")
                .build());
        assertThat(appleRes.getMemberId()).isEqualTo(801L);
        assertThat(appleRes.isNewMember()).isTrue();
        assertThat(appleRes.getNickname()).isEqualTo("苹果用户昵称");
        assertThat(appleRes.getDeviceType()).isEqualTo("APP-IOS");

        ArgumentCaptor<ExtMemberIdentity> idCaptor = ArgumentCaptor.forClass(ExtMemberIdentity.class);
        verify(identityMapper, times(2)).insert(idCaptor.capture());
        assertThat(idCaptor.getAllValues().get(1).getChannelType()).isEqualTo(MemberCryptoSupport.CHANNEL_APPLE);
        assertThat(idCaptor.getAllValues().get(1).getRevokeToken()).isEqualTo("apple-rt-initial");

        // Mock 登录透传自定义 deviceType
        when(userMapper.selectOne(any())).thenReturn(existingMember);
        MemberLoginResultDTO mockRes = authService.loginByMock(MockMemberLoginCommand.builder()
                .requestedTenantId("2001")
                .deviceType("APP-ANDROID")
                .build());
        assertThat(mockRes.getDeviceType()).isEqualTo("APP-ANDROID");
    }

    @Test
    @DisplayName("checkAppVersion 租户归属裁决：仅多租户 STANDALONE 查归属租户，其余场景一律锁死平台租户 0")
    void shouldPinAppVersionTenantResolutionForStandaloneVsAggregated() {
        MemberTenantRouteResolver routeResolver = mock(MemberTenantRouteResolver.class);
        MemberAppVersionAdminService versionService = mock(MemberAppVersionAdminService.class);
        MemberAppVersionCheckDTO upToDate = MemberAppVersionCheckDTO.builder()
                .updateType(MemberAppVersionCheckDTO.UPDATE_TYPE_UP_TO_DATE)
                .build();
        when(versionService.checkAppVersionForTenant(org.mockito.ArgumentMatchers.anyLong(), any(), any()))
                .thenReturn(upToDate);

        RemoteMemberAuthServiceImpl authService = new RemoteMemberAuthServiceImpl(
                mock(ExtMemberUserMapper.class),
                mock(ExtMemberIdentityMapper.class),
                routeResolver,
                null,
                null,
                new SolidExtMemberProperties(),
                new MockEnvironment(),
                null,
                new MemberSocialLoginHelper(null),
                versionService
        );

        // 1. 多租户 STANDALONE -> 查归属租户 2001
        when(routeResolver.resolve("brand-app", "MOBILE_APP", null, null, false))
                .thenReturn(new MemberTenantRouteResolver.ResolvedRoute(
                        true, 2001L, "独立品牌", null, MemberCryptoSupport.CLIENT_MODE_STANDALONE));
        authService.checkAppVersion(CheckAppVersionCommand.builder()
                .clientAppId("brand-app").clientChannel("MOBILE_APP").platform("ANDROID").versionCode(100).build());
        verify(versionService).checkAppVersionForTenant(2001L, "ANDROID", 100);

        // 2. 多租户 PLATFORM_AGGREGATED 即使切门店 X-Tenant-Id: 2002 -> 仍锁死 0L
        when(routeResolver.resolve("agg-app", "MOBILE_APP", null, "2002", false))
                .thenReturn(new MemberTenantRouteResolver.ResolvedRoute(
                        true, 2002L, "聚合门店", null, MemberCryptoSupport.CLIENT_MODE_PLATFORM_AGGREGATED));
        authService.checkAppVersion(CheckAppVersionCommand.builder()
                .clientAppId("agg-app").clientChannel("MOBILE_APP").requestedTenantId("2002")
                .platform("IOS").versionCode(105).build());
        verify(versionService).checkAppVersionForTenant(0L, "IOS", 105);

        // 3. 单租户或无客户端头 -> 锁死 0L
        when(routeResolver.resolve(null, null, null, "2002", false))
                .thenReturn(new MemberTenantRouteResolver.ResolvedRoute(true, 2002L, "门店", null, null));
        authService.checkAppVersion(CheckAppVersionCommand.builder()
                .requestedTenantId("2002").platform("ANDROID").versionCode(110).build());
        verify(versionService).checkAppVersionForTenant(0L, "ANDROID", 110);
    }

    private static ExtMemberClient buildClient(Long tenantId, String appId, int shared, int status) {
        return buildClient(tenantId, MemberCryptoSupport.CHANNEL_WECHAT_MP, appId, shared, status);
    }

    private static ExtMemberClient buildClient(Long tenantId, String channelType, String appId, int shared, int status) {
        ExtMemberClient c = new ExtMemberClient();
        c.setId(1L);
        c.setTenantId(tenantId);
        c.setChannelType(channelType);
        c.setAppId(appId);
        c.setPlatformShared(shared);
        c.setStatus(status);
        return c;
    }

    private static void initIfAbsent(MapperBuilderAssistant assistant, Class<?> entityClass) {
        if (TableInfoHelper.getTableInfo(entityClass) == null) {
            TableInfoHelper.initTableInfo(assistant, entityClass);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T instance) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(instance);
        return provider;
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> streamProviderOf(T instance) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.stream()).thenAnswer(inv -> Stream.of(instance));
        return provider;
    }
}
