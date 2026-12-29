package io.github.atengk.solid.ext.member.storage;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.github.atengk.boot.satoken.annotation.Anonymous;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.boot.social.factory.SocialAppFactory;
import io.github.atengk.boot.wechat.mp.model.WechatMpQrCodeResult;
import io.github.atengk.boot.wechat.mp.template.WechatMpTemplate;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.member.api.dto.MemberAppVersionCheckDTO;
import io.github.atengk.solid.ext.member.api.dto.MemberIdentityDTO;
import io.github.atengk.solid.ext.member.api.result.ExtMemberResultCode;
import io.github.atengk.solid.ext.member.storage.controller.MemberAdminController;
import io.github.atengk.solid.ext.member.storage.controller.MemberAppVersionAdminController;
import io.github.atengk.solid.ext.member.storage.controller.MemberClientAdminController;
import io.github.atengk.solid.ext.member.storage.controller.MemberProfileController;
import io.github.atengk.solid.ext.member.storage.vo.MemberAdminDetailVO;
import io.github.atengk.solid.ext.member.storage.entity.ExtMemberAppVersion;
import io.github.atengk.solid.ext.member.storage.entity.ExtMemberClient;
import io.github.atengk.solid.ext.member.storage.entity.ExtMemberIdentity;
import io.github.atengk.solid.ext.member.storage.entity.ExtMemberUser;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberAppVersionMapper;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberClientMapper;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberIdentityMapper;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberUserMapper;
import io.github.atengk.solid.ext.member.storage.request.MemberAppVersionCreateRequest;
import io.github.atengk.solid.ext.member.storage.request.MemberAppVersionUpdateRequest;
import io.github.atengk.solid.ext.member.storage.request.MemberClientCreateRequest;
import io.github.atengk.solid.ext.member.storage.request.MemberClientQrCodeRequest;
import io.github.atengk.solid.ext.member.storage.request.MemberClientUpdateRequest;
import io.github.atengk.solid.ext.member.storage.request.MemberStatusUpdateRequest;
import io.github.atengk.solid.ext.member.storage.service.MemberAdminService;
import io.github.atengk.solid.ext.member.storage.service.MemberAppVersionAdminService;
import io.github.atengk.solid.ext.member.storage.service.MemberClientAdminService;
import io.github.atengk.solid.ext.member.storage.support.MemberWechatEvictSupport;
import io.github.atengk.solid.ext.member.storage.vo.MemberAppVersionVO;
import io.github.atengk.solid.ext.member.storage.vo.MemberClientProbeVO;
import io.github.atengk.solid.ext.member.storage.vo.MemberClientVO;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.lang.reflect.Method;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 后台 14 个会员与终端应用治理端点鉴权注解、全端强退、只写掩码留空不覆盖、有绑定禁删与实时小程序码流单元测试。
 *
 * @author Ateng
 * @since 2026-12-24
 */
class MemberAdminAndClientControllerTest {

    @BeforeAll
    static void initTableInfos() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        for (Class<?> entity : List.of(
                ExtMemberUser.class, ExtMemberIdentity.class, ExtMemberClient.class, ExtMemberAppVersion.class)) {
            if (TableInfoHelper.getTableInfo(entity) == null) {
                TableInfoHelper.initTableInfo(assistant, entity);
            }
        }
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    @Test
    @DisplayName("20 个后台端点必须零 @Anonymous 且全部声明 @SaCheckPermission")
    void shouldProtectAllAdminEndpointsWithPermissionsAndZeroAnonymous() {
        int totalEndpoints = 0;
        for (Class<?> controller : List.of(
                MemberAdminController.class, MemberClientAdminController.class, MemberAppVersionAdminController.class)) {
            assertThat(controller.isAnnotationPresent(Anonymous.class)).isFalse();
            for (Method method : controller.getDeclaredMethods()) {
                assertThat(method.isAnnotationPresent(Anonymous.class)).isFalse();
                assertThat(method.isAnnotationPresent(SaCheckPermission.class))
                        .as("端点 %s.%s 必须标注 @SaCheckPermission", controller.getSimpleName(), method.getName())
                        .isTrue();
                totalEndpoints++;
            }
        }
        assertThat(totalEndpoints).isEqualTo(20);
    }

    @Test
    @DisplayName("停用或强退会员应当立即调用 LoginHelper.kickoutByLoginType 踢除全部 app 设备会话")
    void shouldKickoutAllAppSessionsOnDisableOrKickout() {
        ExtMemberUserMapper userMapper = mock(ExtMemberUserMapper.class);
        ExtMemberIdentityMapper identityMapper = mock(ExtMemberIdentityMapper.class);
        ExtMemberUser member = new ExtMemberUser();
        member.setId(9001L);
        member.setTenantId(2001L);
        member.setStatus(0);
        when(userMapper.selectOne(any())).thenReturn(member);
        when(identityMapper.selectList(any())).thenReturn(List.of());

        TenantContextHolder.setTenantId(2001L);
        MemberAdminService adminService = new MemberAdminService(userMapper, identityMapper, null);
        MemberStatusUpdateRequest disableReq = new MemberStatusUpdateRequest();
        disableReq.setStatus(1);

        try (MockedStatic<LoginHelper> helper = Mockito.mockStatic(LoginHelper.class)) {
            helper.when(() -> LoginHelper.buildCompositeLoginId("2001", "9001")).thenReturn("2001:9001");
            adminService.updateMemberStatus(9001L, disableReq);
            helper.verify(() -> LoginHelper.kickoutByLoginType(SolidConstants.APP_LOGIN_TYPE, "2001:9001"));
        }
    }

    @Test
    @DisplayName("终端应用管理应当拦截非平台共享(127009)、保留空密钥原密文、有绑定禁删(127010)、脱敏探活与实时 PNG 流")
    void shouldEnforceClientGovernanceRulesProbeAndQrCodeStream() {
        ExtMemberClientMapper clientMapper = mock(ExtMemberClientMapper.class);
        ExtMemberIdentityMapper identityMapper = mock(ExtMemberIdentityMapper.class);
        WechatMpTemplate template = mock(WechatMpTemplate.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<WechatMpTemplate> templateProvider = mock(ObjectProvider.class);
        when(templateProvider.getIfAvailable()).thenReturn(template);
        MemberWechatEvictSupport evictSupport = new MemberWechatEvictSupport(templateProvider);
        MemberClientAdminService clientService =
                new MemberClientAdminService(clientMapper, identityMapper, evictSupport, templateProvider, null);

        // 1. 非平台租户禁止设 platformShared=1
        TenantContextHolder.setTenantId(2001L);
        MemberClientCreateRequest sharedReq = new MemberClientCreateRequest();
        sharedReq.setChannelType("WECHAT_MP");
        sharedReq.setClientName("非法共享");
        sharedReq.setAppId("wx2001");
        sharedReq.setAppSecret("secret123456");
        sharedReq.setPlatformShared(1);
        assertThatThrownBy(() -> clientService.createClient(sharedReq))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtMemberResultCode.CLIENT_PLATFORM_SHARED_FORBIDDEN.getCode());

        // 2. 编辑留空 appSecret 不覆盖原密文与掩码
        ExtMemberClient existing = new ExtMemberClient();
        existing.setId(55L);
        existing.setTenantId(2001L);
        existing.setChannelType("WECHAT_MP");
        existing.setAppId("wx2001");
        existing.setClientName("门店A小程序");
        existing.setSecretConfigJson("{\"appSecret\":\"old-secret-8888\"}");
        existing.setSecretMasked("old-****8888");
        existing.setPlatformShared(0);
        existing.setIsDefault(0);
        existing.setStatus(0);
        when(clientMapper.selectOne(any())).thenReturn(existing);

        MemberClientUpdateRequest updateReq = new MemberClientUpdateRequest();
        updateReq.setClientName("门店A新名");
        updateReq.setAppSecret("   ");
        MemberClientVO updated = clientService.updateClient(55L, updateReq);
        assertThat(updated.getSecretMasked()).isEqualTo("old-****8888");
        verify(template).evictConfig("extmember_t2001_wx2001", true);

        MemberStatusUpdateRequest statusReq = new MemberStatusUpdateRequest();
        statusReq.setStatus(1);
        clientService.updateClientStatus(55L, statusReq);
        clientService.setDefaultClient(55L);
        // 状态切换与设默认必须传 null 实体，防止 FieldStrategy.ALWAYS 误清空 remark
        verify(clientMapper, times(3)).update(isNull(), any());

        // 3. 存在绑定身份禁止删除 -> 127010
        when(identityMapper.selectCount(any())).thenReturn(3L);
        assertThatThrownBy(() -> clientService.deleteClient(55L))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtMemberResultCode.CLIENT_HAS_IDENTITIES.getCode());

        // 4. 探活成功不暴露 accessToken
        when(template.forceRefreshAccessToken("extmember_t2001_wx2001")).thenReturn("super-secret-access-token");
        MemberClientProbeVO probe = clientService.probeClient(55L);
        assertThat(probe.isSuccess()).isTrue();
        assertThat(probe.getMessage()).doesNotContain("super-secret-access-token");

        // 5. 小程序码接口返回 image/png 字节流
        byte[] png = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47};
        when(template.getUnlimitedQrCode(Mockito.eq("extmember_t2001_wx2001"), any()))
                .thenReturn(new WechatMpQrCodeResult(png, "image/png"));
        MemberClientAdminController controller = new MemberClientAdminController(clientService);
        MemberClientQrCodeRequest qrReq = new MemberClientQrCodeRequest();
        qrReq.setScene("m=1");
        ResponseEntity<byte[]> response = controller.qrcode(55L, qrReq);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.IMAGE_PNG);
        assertThat(response.getBody()).isEqualTo(png);
    }

    @Test
    @DisplayName("四渠道治理：Apple 三件套全空/全填/留空保留/半成品拦截、MOBILE_APP 零密钥、非 WECHAT_MP 禁探活与二维码及社交驱逐")
    void shouldGovernFourClientChannelsAndEvictSocialHttpClient() {
        ExtMemberClientMapper clientMapper = mock(ExtMemberClientMapper.class);
        ExtMemberIdentityMapper identityMapper = mock(ExtMemberIdentityMapper.class);
        WechatMpTemplate template = mock(WechatMpTemplate.class);
        SocialAppFactory socialAppFactory = mock(SocialAppFactory.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<WechatMpTemplate> templateProvider = mock(ObjectProvider.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<SocialAppFactory> socialFactoryProvider = mock(ObjectProvider.class);
        when(templateProvider.getIfAvailable()).thenReturn(template);
        when(socialFactoryProvider.getIfAvailable()).thenReturn(socialAppFactory);
        MemberWechatEvictSupport evictSupport = new MemberWechatEvictSupport(templateProvider, socialFactoryProvider);
        MemberClientAdminService clientService =
                new MemberClientAdminService(clientMapper, identityMapper, evictSupport, templateProvider, null);

        TenantContextHolder.setTenantId(0L);
        when(clientMapper.selectCount(any())).thenReturn(0L);

        // 1. Apple 半成品提交 -> 127012
        MemberClientCreateRequest partialApple = new MemberClientCreateRequest();
        partialApple.setChannelType("APPLE");
        partialApple.setClientName("Apple 半成品");
        partialApple.setAppId("com.ateng.partial");
        partialApple.setAppleTeamId("TEAM000001");
        assertThatThrownBy(() -> clientService.createClient(partialApple))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtMemberResultCode.CLIENT_CONFIG_INVALID.getCode());

        // 2. Apple 全空模式创建成功（仅 identityToken 验签）
        MemberClientCreateRequest emptyApple = new MemberClientCreateRequest();
        emptyApple.setChannelType("APPLE");
        emptyApple.setClientName("Apple 仅验签");
        emptyApple.setAppId("com.ateng.verifyonly");
        MemberClientVO emptyAppleVo = clientService.createClient(emptyApple);
        assertThat(emptyAppleVo.getSecretMasked()).isNull();
        assertThat(emptyAppleVo.getAppleTeamId()).isNull();
        verify(socialAppFactory).unregisterAppRestClient("extmember_social_t0_APPLE_com.ateng.verifyonly");

        // 3. Apple 三项全填创建成功且私钥不回显
        MemberClientCreateRequest fullApple = new MemberClientCreateRequest();
        fullApple.setChannelType("APPLE");
        fullApple.setClientName("Apple 完整");
        fullApple.setAppId("com.ateng.full");
        fullApple.setAppleTeamId("TEAM123456");
        fullApple.setAppleKeyId("KEY1234567");
        fullApple.setApplePrivateKeyPem("-----BEGIN PRIVATE KEY-----\nDEMO\n-----END PRIVATE KEY-----");
        MemberClientVO fullAppleVo = clientService.createClient(fullApple);
        assertThat(fullAppleVo.getAppleTeamId()).isEqualTo("TEAM123456");
        assertThat(fullAppleVo.getAppleKeyId()).isEqualTo("KEY1234567");
        assertThat(fullAppleVo.getSecretMasked()).isEqualTo("P8****已配置");
        verify(socialAppFactory).unregisterAppRestClient("extmember_social_t0_APPLE_com.ateng.full");

        // 4. Apple 编辑态保留原私钥（只传 teamId 与 keyId）
        ExtMemberClient existingApple = new ExtMemberClient();
        existingApple.setId(88L);
        existingApple.setTenantId(0L);
        existingApple.setChannelType("APPLE");
        existingApple.setAppId("com.ateng.full");
        existingApple.setClientName("Apple 完整");
        existingApple.setPublicConfigJson("{\"appleTeamId\":\"TEAM123456\",\"appleKeyId\":\"KEY1234567\"}");
        existingApple.setSecretConfigJson("{\"applePrivateKeyPem\":\"-----BEGIN PRIVATE KEY-----\\nOLD\\n-----END PRIVATE KEY-----\"}");
        existingApple.setSecretMasked("P8****已配置");
        existingApple.setPlatformShared(1);
        existingApple.setIsDefault(1);
        existingApple.setStatus(0);
        when(clientMapper.selectOne(any())).thenReturn(existingApple);

        MemberClientUpdateRequest appleUpdate = new MemberClientUpdateRequest();
        appleUpdate.setClientName("Apple 新名");
        appleUpdate.setAppleTeamId("TEAM999999");
        appleUpdate.setAppleKeyId("KEY9999999");
        MemberClientVO updatedApple = clientService.updateClient(88L, appleUpdate);
        assertThat(updatedApple.getAppleTeamId()).isEqualTo("TEAM999999");
        assertThat(updatedApple.getSecretMasked()).isEqualTo("P8****已配置");

        // 5. MOBILE_APP 拒绝携带密钥，零密钥创建成功
        MemberClientCreateRequest badMobile = new MemberClientCreateRequest();
        badMobile.setChannelType("MOBILE_APP");
        badMobile.setClientName("非法壳");
        badMobile.setAppId("solid-app-bad");
        badMobile.setAppSecret("forbidden-secret");
        assertThatThrownBy(() -> clientService.createClient(badMobile))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtMemberResultCode.CLIENT_CONFIG_INVALID.getCode());

        MemberClientCreateRequest okMobile = new MemberClientCreateRequest();
        okMobile.setChannelType("MOBILE_APP");
        okMobile.setClientName("官方聚合 App 壳");
        okMobile.setAppId("solid-app-main");
        okMobile.setPlatformShared(1);
        MemberClientVO mobileVo = clientService.createClient(okMobile);
        assertThat(mobileVo.getChannelType()).isEqualTo("MOBILE_APP");
        assertThat(mobileVo.getSecretMasked()).isNull();

        // 6. WECHAT_APP 创建后驱逐社交客户端，且禁用 probe / qrcode
        MemberClientCreateRequest wxAppReq = new MemberClientCreateRequest();
        wxAppReq.setChannelType("WECHAT_APP");
        wxAppReq.setClientName("微信移动应用");
        wxAppReq.setAppId("wxopen-001");
        wxAppReq.setAppSecret("open-secret-1234");
        MemberClientVO wxAppVo = clientService.createClient(wxAppReq);
        assertThat(wxAppVo.getSecretMasked()).isEqualTo("open****1234");
        verify(socialAppFactory).unregisterAppRestClient("extmember_social_t0_WECHAT_APP_wxopen-001");

        ExtMemberClient existingMobile = new ExtMemberClient();
        existingMobile.setId(99L);
        existingMobile.setTenantId(0L);
        existingMobile.setChannelType("MOBILE_APP");
        existingMobile.setAppId("solid-app-main");
        when(clientMapper.selectOne(any())).thenReturn(existingMobile);
        assertThatThrownBy(() -> clientService.probeClient(99L))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtMemberResultCode.CLIENT_CONFIG_INVALID.getCode());
        MemberClientQrCodeRequest qrReq = new MemberClientQrCodeRequest();
        qrReq.setScene("s=1");
        assertThatThrownBy(() -> clientService.generateQrCode(99L, qrReq))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtMemberResultCode.CLIENT_CONFIG_INVALID.getCode());
    }

    @Test
    @DisplayName("版本发布治理：参数与协议白名单校验(127031)、构建号冲突(127030)、默认草稿与直接发布、已发布禁删(127029)及三态检查")
    void shouldGovernAppVersionsAndEvaluateTriStateChecks() {
        ExtMemberAppVersionMapper versionMapper = mock(ExtMemberAppVersionMapper.class);
        MemberAppVersionAdminService versionService = new MemberAppVersionAdminService(versionMapper, null);
        TenantContextHolder.setTenantId(0L);

        // 1. 非法平台、构建号与协议白名单 -> 127031
        MemberAppVersionCreateRequest badPlatform = validVersionCreateReq("HARMONY", 100, 90, "https://cdn.example.com/a.apk");
        assertBizCode(() -> versionService.createVersion(badPlatform), ExtMemberResultCode.APP_VERSION_INVALID);
        MemberAppVersionCreateRequest badCode = validVersionCreateReq("ANDROID", 0, 0, "https://cdn.example.com/a.apk");
        assertBizCode(() -> versionService.createVersion(badCode), ExtMemberResultCode.APP_VERSION_INVALID);
        MemberAppVersionCreateRequest badMin = validVersionCreateReq("ANDROID", 100, 101, "https://cdn.example.com/a.apk");
        assertBizCode(() -> versionService.createVersion(badMin), ExtMemberResultCode.APP_VERSION_INVALID);
        MemberAppVersionCreateRequest badHttp = validVersionCreateReq("ANDROID", 100, 90, "http://cdn.example.com/a.apk");
        assertBizCode(() -> versionService.createVersion(badHttp), ExtMemberResultCode.APP_VERSION_INVALID);
        MemberAppVersionCreateRequest badJs = validVersionCreateReq("IOS", 100, 90, "javascript:alert(1)");
        assertBizCode(() -> versionService.createVersion(badJs), ExtMemberResultCode.APP_VERSION_INVALID);

        // 合法白名单协议：https / itms-apps / market
        assertThat(MemberAppVersionAdminService.validateAndNormalizeDownloadUrl("https://cdn.example.com/app.apk"))
                .startsWith("https://");
        assertThat(MemberAppVersionAdminService.validateAndNormalizeDownloadUrl("itms-apps://apps.apple.com/app/id123456"))
                .startsWith("itms-apps://");
        assertThat(MemberAppVersionAdminService.validateAndNormalizeDownloadUrl("market://details?id=com.solid.app"))
                .startsWith("market://");

        // 2. 重复构建号 -> 127030
        when(versionMapper.selectCount(any())).thenReturn(1L);
        assertBizCode(() -> versionService.createVersion(
                validVersionCreateReq("ANDROID", 120, 100, "https://cdn.example.com/app.apk")),
                ExtMemberResultCode.APP_VERSION_DUPLICATE);

        // 3. 新增默认草稿，显式传 0 自动填充 publishTime
        when(versionMapper.selectCount(any())).thenReturn(0L);
        MemberAppVersionVO draft = versionService.createVersion(
                validVersionCreateReq("ANDROID", 120, 100, "https://cdn.example.com/app.apk"));
        assertThat(draft.getStatus()).isEqualTo(1);
        assertThat(draft.getPublishTime()).isNull();

        MemberAppVersionCreateRequest directPublish = validVersionCreateReq("IOS", 120, 110, "itms-apps://apps.apple.com/app/id1");
        directPublish.setStatus(0);
        MemberAppVersionVO published = versionService.createVersion(directPublish);
        assertThat(published.getStatus()).isEqualTo(0);
        assertThat(published.getPublishTime()).isNotNull();

        // 4. 已发布版本禁止直接删除 -> 127029；下线后允许逻辑删除
        ExtMemberAppVersion pubEntity = new ExtMemberAppVersion();
        pubEntity.setId(301L);
        pubEntity.setTenantId(0L);
        pubEntity.setPlatform("ANDROID");
        pubEntity.setVersionName("1.2.0");
        pubEntity.setVersionCode(120);
        pubEntity.setMinSupportedCode(110);
        pubEntity.setDownloadUrl("market://details?id=com.solid.app");
        pubEntity.setStatus(0);
        when(versionMapper.selectOne(any())).thenReturn(pubEntity);
        assertBizCode(() -> versionService.deleteVersion(301L), ExtMemberResultCode.VERSION_PUBLISHED_CANNOT_DELETE);

        MemberStatusUpdateRequest offlineReq = new MemberStatusUpdateRequest();
        offlineReq.setStatus(1);
        versionService.updateVersionStatus(301L, offlineReq);
        // 状态切换必须传 null 实体，防止 FieldStrategy.ALWAYS 将 updateLog / remark 清空为 NULL
        verify(versionMapper).update(isNull(), any());
        pubEntity.setStatus(1);
        versionService.deleteVersion(301L);
        verify(versionMapper).deleteById(301L);

        // 编辑复核唯一性与非法下载链接
        MemberAppVersionUpdateRequest badUpdate = new MemberAppVersionUpdateRequest();
        badUpdate.setVersionName("1.2.1");
        badUpdate.setVersionCode(121);
        badUpdate.setMinSupportedCode(122);
        badUpdate.setDownloadUrl("https://cdn.example.com/app.apk");
        assertBizCode(() -> versionService.updateVersion(301L, badUpdate), ExtMemberResultCode.APP_VERSION_INVALID);

        // 5. 三态检查：无发布记录 / FORCE / OPTIONAL / UP_TO_DATE
        when(versionMapper.selectOne(any())).thenReturn(null);
        assertThat(versionService.checkAppVersionForTenant(0L, "ANDROID", 100).getUpdateType())
                .isEqualTo(MemberAppVersionCheckDTO.UPDATE_TYPE_UP_TO_DATE);

        pubEntity.setStatus(0);
        when(versionMapper.selectOne(any())).thenReturn(pubEntity);
        assertThat(versionService.checkAppVersionForTenant(0L, "ANDROID", 109).getUpdateType())
                .isEqualTo(MemberAppVersionCheckDTO.UPDATE_TYPE_FORCE);
        assertThat(versionService.checkAppVersionForTenant(0L, "ANDROID", 110).getUpdateType())
                .isEqualTo(MemberAppVersionCheckDTO.UPDATE_TYPE_OPTIONAL);
        assertThat(versionService.checkAppVersionForTenant(0L, "ANDROID", 120).getUpdateType())
                .isEqualTo(MemberAppVersionCheckDTO.UPDATE_TYPE_UP_TO_DATE);
    }

    @Test
    @DisplayName("MemberProfileController 须类级挂载 @SaCheckLogin(app) 且全部端点零 @Anonymous；后台详情身份零暴露 revokeToken")
    void shouldProtectProfileControllerAndHideRevokeTokenInAdminDetail() {
        SaCheckLogin loginAnnotation = MemberProfileController.class.getAnnotation(SaCheckLogin.class);
        assertThat(loginAnnotation).isNotNull();
        assertThat(loginAnnotation.type()).isEqualTo(SolidConstants.APP_LOGIN_TYPE);
        assertThat(MemberProfileController.class.isAnnotationPresent(Anonymous.class)).isFalse();
        for (Method method : MemberProfileController.class.getDeclaredMethods()) {
            assertThat(method.isAnnotationPresent(Anonymous.class)).isFalse();
        }

        ExtMemberUserMapper userMapper = mock(ExtMemberUserMapper.class);
        ExtMemberIdentityMapper identityMapper = mock(ExtMemberIdentityMapper.class);
        ExtMemberUser member = new ExtMemberUser();
        member.setId(77L);
        member.setTenantId(0L);
        member.setMemberNo("M77");
        member.setStatus(0);
        ExtMemberIdentity appleIdentity = new ExtMemberIdentity();
        appleIdentity.setId(88L);
        appleIdentity.setTenantId(0L);
        appleIdentity.setMemberId(77L);
        appleIdentity.setChannelType("APPLE");
        appleIdentity.setAppId("com.solid.app");
        appleIdentity.setOpenId("apple-sub-77");
        appleIdentity.setRevokeToken("super-secret-refresh-token");
        when(userMapper.selectOne(any())).thenReturn(member);
        when(identityMapper.selectList(any())).thenReturn(List.of(appleIdentity));

        TenantContextHolder.setTenantId(0L);
        MemberAdminDetailVO detail = new MemberAdminService(userMapper, identityMapper, null).getMemberDetail(77L);
        assertThat(detail.getIdentities()).hasSize(1);
        assertThat(MemberIdentityDTO.class.getDeclaredFields())
                .extracting(java.lang.reflect.Field::getName)
                .doesNotContain("revokeToken");
    }

    private static MemberAppVersionCreateRequest validVersionCreateReq(
            String platform, int versionCode, int minSupportedCode, String downloadUrl) {
        MemberAppVersionCreateRequest req = new MemberAppVersionCreateRequest();
        req.setPlatform(platform);
        req.setVersionName("1.2.0");
        req.setVersionCode(versionCode);
        req.setMinSupportedCode(minSupportedCode);
        req.setDownloadUrl(downloadUrl);
        return req;
    }

    private static void assertBizCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable action, ExtMemberResultCode code) {
        assertThatThrownBy(action)
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(code.getCode());
    }
}
