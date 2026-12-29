package io.github.atengk.solid.ext.member.storage.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.social.model.SocialUser;
import io.github.atengk.boot.wechat.mp.exception.WechatMpException;
import io.github.atengk.boot.wechat.mp.model.WechatMpPhoneInfo;
import io.github.atengk.boot.wechat.mp.model.WechatMpSessionResult;
import io.github.atengk.boot.wechat.mp.template.WechatMpTemplate;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.ext.member.api.command.AppleLoginCommand;
import io.github.atengk.solid.ext.member.api.command.CheckAppVersionCommand;
import io.github.atengk.solid.ext.member.api.command.MockMemberLoginCommand;
import io.github.atengk.solid.ext.member.api.command.ResolveMemberBootConfigCommand;
import io.github.atengk.solid.ext.member.api.command.SmsMemberLoginCommand;
import io.github.atengk.solid.ext.member.api.command.WechatAppLoginCommand;
import io.github.atengk.solid.ext.member.api.command.WechatMpLoginCommand;
import io.github.atengk.solid.ext.member.api.dto.MemberAppVersionCheckDTO;
import io.github.atengk.solid.ext.member.api.dto.MemberBootConfigDTO;
import io.github.atengk.solid.ext.member.api.dto.MemberLoginResultDTO;
import io.github.atengk.solid.ext.member.api.properties.SolidExtMemberProperties;
import io.github.atengk.solid.ext.member.api.result.ExtMemberResultCode;
import io.github.atengk.solid.ext.member.api.service.RemoteMemberAuthService;
import io.github.atengk.solid.ext.member.storage.entity.ExtMemberClient;
import io.github.atengk.solid.ext.member.storage.entity.ExtMemberIdentity;
import io.github.atengk.solid.ext.member.storage.entity.ExtMemberUser;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberIdentityMapper;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberUserMapper;
import io.github.atengk.solid.ext.member.storage.support.MemberAvatarUrlResolver;
import io.github.atengk.solid.ext.member.storage.support.MemberCryptoSupport;
import io.github.atengk.solid.ext.member.storage.support.MemberSocialLoginHelper;
import io.github.atengk.solid.ext.member.storage.support.MemberTenantRouteResolver;
import io.github.atengk.solid.ext.member.storage.support.MemberWechatExceptionTranslator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * 面向认证切片的 C 端会员认证与建档远程服务实现：
 * 承载微信换码（{@code session_key} 瞬时使用、严禁入库/回传/打印日志）、路由真值表裁决、
 * 同租户身份自动归并与冲突拒绝不合并原则。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Slf4j
public class RemoteMemberAuthServiceImpl implements RemoteMemberAuthService {

    public static final String CHANNEL_SMS = "SMS";
    public static final String CHANNEL_MOCK = "MOCK";
    public static final String DEVICE_MP_WEIXIN = "MP-WEIXIN";
    public static final String DEVICE_MOBILE_APP = "MOBILE-APP";
    public static final String DEVICE_H5 = "H5";
    public static final String DEVICE_MOCK = "MOCK";

    private static final String DEFAULT_MOCK_OPEN_ID = "mock-open-id-0001";
    private static final String DEFAULT_MOCK_PHONE = "13800000001";
    private static final String DEFAULT_MOCK_NICKNAME = "体验会员_0001";
    private static final int GENDER_UNKNOWN = 2;

    private final ExtMemberUserMapper userMapper;
    private final ExtMemberIdentityMapper identityMapper;
    private final MemberTenantRouteResolver routeResolver;
    private final MemberAvatarUrlResolver avatarUrlResolver;
    private final ObjectProvider<WechatMpTemplate> wechatMpTemplateProvider;
    private final SolidExtMemberProperties properties;
    private final Environment environment;
    private final TransactionTemplate transactionTemplate;
    private final MemberSocialLoginHelper socialLoginHelper;
    private final MemberAppVersionAdminService appVersionAdminService;

    /**
     * 兼容历史 8 参构造器（未传入社交登录协作者与版本服务时默认降级）。
     */
    public RemoteMemberAuthServiceImpl(
            ExtMemberUserMapper userMapper,
            ExtMemberIdentityMapper identityMapper,
            MemberTenantRouteResolver routeResolver,
            MemberAvatarUrlResolver avatarUrlResolver,
            ObjectProvider<WechatMpTemplate> wechatMpTemplateProvider,
            SolidExtMemberProperties properties,
            Environment environment,
            TransactionTemplate transactionTemplate
    ) {
        this(
                userMapper,
                identityMapper,
                routeResolver,
                avatarUrlResolver,
                wechatMpTemplateProvider,
                properties,
                environment,
                transactionTemplate,
                new MemberSocialLoginHelper(null),
                null
        );
    }

    /**
     * 兼容 9 参构造器（包含微信 App 与 Sign in with Apple 原生登录协作者）。
     */
    public RemoteMemberAuthServiceImpl(
            ExtMemberUserMapper userMapper,
            ExtMemberIdentityMapper identityMapper,
            MemberTenantRouteResolver routeResolver,
            MemberAvatarUrlResolver avatarUrlResolver,
            ObjectProvider<WechatMpTemplate> wechatMpTemplateProvider,
            SolidExtMemberProperties properties,
            Environment environment,
            TransactionTemplate transactionTemplate,
            MemberSocialLoginHelper socialLoginHelper
    ) {
        this(
                userMapper,
                identityMapper,
                routeResolver,
                avatarUrlResolver,
                wechatMpTemplateProvider,
                properties,
                environment,
                transactionTemplate,
                socialLoginHelper,
                null
        );
    }

    /**
     * 全参构造器（包含社交登录协作者与三态版本发布检查服务）。
     */
    public RemoteMemberAuthServiceImpl(
            ExtMemberUserMapper userMapper,
            ExtMemberIdentityMapper identityMapper,
            MemberTenantRouteResolver routeResolver,
            MemberAvatarUrlResolver avatarUrlResolver,
            ObjectProvider<WechatMpTemplate> wechatMpTemplateProvider,
            SolidExtMemberProperties properties,
            Environment environment,
            TransactionTemplate transactionTemplate,
            MemberSocialLoginHelper socialLoginHelper,
            MemberAppVersionAdminService appVersionAdminService
    ) {
        this.userMapper = userMapper;
        this.identityMapper = identityMapper;
        this.routeResolver = routeResolver;
        this.avatarUrlResolver = avatarUrlResolver;
        this.wechatMpTemplateProvider = wechatMpTemplateProvider;
        this.properties = properties;
        this.environment = environment;
        this.transactionTemplate = transactionTemplate;
        this.socialLoginHelper = socialLoginHelper != null ? socialLoginHelper : new MemberSocialLoginHelper(null);
        this.appVersionAdminService = appVersionAdminService;
    }

    @Override
    public MemberBootConfigDTO resolveBootConfig(ResolveMemberBootConfigCommand command) {
        String clientAppId = command != null ? command.getClientAppId() : null;
        String clientChannel = command != null ? command.getClientChannel() : null;
        String mpAppId = command != null ? command.getMpAppId() : null;
        String requestedTenantId = command != null ? command.getRequestedTenantId() : null;
        MemberTenantRouteResolver.ResolvedRoute route =
                routeResolver.resolve(clientAppId, clientChannel, mpAppId, requestedTenantId, false);
        boolean mallEnabled = routeResolver.resolveMallEnabled(route.effectiveTenantId());
        boolean mockAllowed = isMockLoginAllowedNow();
        boolean wechatMpEnabled = route.client() != null
                && MemberCryptoSupport.CHANNEL_WECHAT_MP.equals(route.client().getChannelType());
        boolean wechatAppEnabled = routeResolver.findActiveCredentialClient(
                route, MemberCryptoSupport.CHANNEL_WECHAT_APP, null) != null;
        boolean appleLoginEnabled = routeResolver.findActiveCredentialClient(
                route, MemberCryptoSupport.CHANNEL_APPLE, null) != null;
        return MemberBootConfigDTO.builder()
                .tenantEnabled(route.tenantEnabled())
                .effectiveTenantId(route.effectiveTenantId())
                .tenantName(route.tenantName())
                .clientMode(route.clientMode())
                .wechatMpEnabled(wechatMpEnabled)
                .wechatAppEnabled(wechatAppEnabled)
                .appleLoginEnabled(appleLoginEnabled)
                .smsLoginEnabled(properties.getSms().isEnabled())
                .mallEnabled(mallEnabled)
                .mockLoginEnabled(mockAllowed)
                .publicTenantListEnabled(properties.isAllowPublicTenantList())
                .build();
    }

    @Override
    public MemberLoginResultDTO loginByWechatMp(WechatMpLoginCommand command) {
        if (command == null || !StringUtils.hasText(command.getJsCode())) {
            throw new BusinessException(ExtMemberResultCode.WECHAT_LOGIN_FAILED, "微信登录凭证不能为空");
        }
        MemberTenantRouteResolver.ResolvedRoute route =
                routeResolver.resolve(command.getMpAppId(), command.getRequestedTenantId(), true);
        ExtMemberClient client = route.client();
        String logicalKey = MemberCryptoSupport.buildLogicalAppKey(client.getTenantId(), client.getAppId());
        WechatMpTemplate template = requireWechatTemplate();

        WechatMpSessionResult session;
        try {
            session = template.code2Session(logicalKey, command.getJsCode().trim());
        } catch (WechatMpException ex) {
            throw MemberWechatExceptionTranslator.translate(ex);
        }
        if (session == null || !StringUtils.hasText(session.getOpenId())) {
            throw new BusinessException(ExtMemberResultCode.WECHAT_LOGIN_FAILED);
        }

        // session_key 仅在内存中瞬时丢弃，严禁写入数据库、缓存、响应体或日志
        String openId = session.getOpenId().trim();
        String unionId = StringUtils.hasText(session.getUnionId()) ? session.getUnionId().trim() : null;
        String resolvedPhone = StringUtils.hasText(command.getPhoneCode())
                ? fetchAndVerifyWechatPhone(template, logicalKey, client.getAppId(), command.getPhoneCode().trim())
                : null;

        long tenantId = route.effectiveTenantId();
        String appId = client.getAppId();
        String clientIp = trimToNull(command.getClientIp());

        return executeInTenantTx(tenantId, () -> mergeOrRegisterWechatMember(
                tenantId, appId, openId, unionId, resolvedPhone, clientIp
        ));
    }

    @Override
    public MemberLoginResultDTO loginByWechatApp(WechatAppLoginCommand command) {
        if (command == null || !StringUtils.hasText(command.getCode())) {
            throw new BusinessException(ExtMemberResultCode.WECHAT_APP_LOGIN_FAILED, "微信 App 登录凭证不能为空");
        }
        MemberTenantRouteResolver.ResolvedRoute route = routeResolver.resolve(
                command.getClientAppId(), command.getClientChannel(), null, command.getRequestedTenantId(), false);
        ExtMemberClient client = routeResolver.requireActiveCredentialClient(
                route, MemberCryptoSupport.CHANNEL_WECHAT_APP, command.getAppId());
        String logicalKey = MemberCryptoSupport.buildSocialLogicalAppKey(
                client.getTenantId(), MemberCryptoSupport.CHANNEL_WECHAT_APP, client.getAppId());

        SocialUser socialUser = socialLoginHelper.exchangeWechatAppUser(logicalKey, command.getCode());
        String openId = MemberSocialLoginHelper.firstNonBlank(socialUser.getOpenId(), socialUser.getProviderUserId());
        String unionId = trimToNull(socialUser.getUnionId());
        String rawNickname = socialUser.getNickname();
        String rawAvatar = socialUser.getAvatar();
        String deviceType = normalizeDeviceType(command.getDeviceType(), DEVICE_MOBILE_APP);
        String clientIp = trimToNull(command.getClientIp());
        long tenantId = route.effectiveTenantId();
        String appId = client.getAppId();

        return executeInTenantTx(tenantId, () -> mergeOrRegisterWechatAppMember(
                tenantId, appId, openId, unionId, rawNickname, rawAvatar, deviceType, clientIp
        ));
    }

    @Override
    public MemberLoginResultDTO loginByApple(AppleLoginCommand command) {
        if (command == null || !StringUtils.hasText(command.getIdentityToken())) {
            throw new BusinessException(ExtMemberResultCode.APPLE_LOGIN_FAILED, "Apple 身份令牌不能为空");
        }
        MemberTenantRouteResolver.ResolvedRoute route = routeResolver.resolve(
                command.getClientAppId(), command.getClientChannel(), null, command.getRequestedTenantId(), false);
        ExtMemberClient client = routeResolver.requireActiveCredentialClient(
                route, MemberCryptoSupport.CHANNEL_APPLE, command.getAppId());
        String logicalKey = MemberCryptoSupport.buildSocialLogicalAppKey(
                client.getTenantId(), MemberCryptoSupport.CHANNEL_APPLE, client.getAppId());

        SocialUser socialUser = socialLoginHelper.exchangeAppleUser(
                logicalKey,
                command.getIdentityToken(),
                command.getAuthorizationCode(),
                command.getRawNonce(),
                command.getNonce()
        );
        String sub = MemberSocialLoginHelper.firstNonBlank(socialUser.getOpenId(), socialUser.getProviderUserId());
        // 严禁读取或落盘 Apple 隐私中继邮箱，仅在换得非空 refresh_token 时加密保存供账号注销吊销使用
        String refreshToken = socialUser.getToken() != null
                ? trimToNull(socialUser.getToken().getRefreshToken())
                : null;
        String requestedNickname = command.getNickname();
        String deviceType = normalizeDeviceType(command.getDeviceType(), DEVICE_MOBILE_APP);
        String clientIp = trimToNull(command.getClientIp());
        long tenantId = route.effectiveTenantId();
        String appId = client.getAppId();

        return executeInTenantTx(tenantId, () -> loginOrRegisterAppleMember(
                tenantId, appId, sub, refreshToken, requestedNickname, deviceType, clientIp
        ));
    }

    @Override
    public MemberLoginResultDTO loginOrRegisterBySms(SmsMemberLoginCommand command) {
        if (!properties.getSms().isEnabled()) {
            throw new BusinessException(ExtMemberResultCode.SMS_CHANNEL_DISABLED);
        }
        if (command == null) {
            throw new BusinessException(ExtMemberResultCode.PHONE_INVALID);
        }
        String phone = MemberCryptoSupport.requireValidPhone(command.getPhone());
        MemberTenantRouteResolver.ResolvedRoute route = routeResolver.resolve(
                command.getClientAppId(), command.getClientChannel(), null, command.getRequestedTenantId(), false);
        long tenantId = route.effectiveTenantId();
        String clientIp = trimToNull(command.getClientIp());
        String deviceType = StringUtils.hasText(command.getDeviceType())
                ? command.getDeviceType().trim().toUpperCase(Locale.ROOT)
                : DEVICE_H5;

        return executeInTenantTx(tenantId, () -> {
            LocalDateTime now = LocalDateTime.now();
            ExtMemberUser existing = findUserByPhone(tenantId, phone);
            if (existing != null) {
                assertMemberEnabled(existing);
                touchLastLogin(existing, now, clientIp);
                return toLoginResult(existing, false, deviceType);
            }
            ExtMemberUser created = createMember(
                    tenantId,
                    phone,
                    "会员_" + tail4(phone),
                    CHANNEL_SMS,
                    now,
                    clientIp
            );
            return toLoginResult(created, true, deviceType);
        });
    }

    @Override
    public boolean isPhoneDisabled(Long tenantId, String phone) {
        if (tenantId == null || !StringUtils.hasText(phone)) {
            return false;
        }
        String encrypted = MemberCryptoSupport.encryptPhoneForQuery(phone);
        if (encrypted == null) {
            return false;
        }
        ExtMemberUser user = TenantContextHolder.runWithTenant(tenantId, () -> userMapper.selectOne(
                Wrappers.<ExtMemberUser>lambdaQuery()
                        .select(ExtMemberUser::getId, ExtMemberUser::getStatus)
                        .eq(ExtMemberUser::getTenantId, tenantId)
                        .eq(ExtMemberUser::getPhone, encrypted)
                        .last("LIMIT 1")
        ));
        return user != null && !CommonStatusEnum.NORMAL.getCode().equals(user.getStatus());
    }

    @Override
    public String getMemberBoundPhone(Long tenantId, Long memberId) {
        if (tenantId == null || memberId == null) {
            return null;
        }
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtMemberUser member = requireMember(tenantId, memberId);
            assertMemberEnabled(member);
            return MemberCryptoSupport.normalizePhoneOrNull(member.getPhone());
        });
    }

    @Override
    public MemberLoginResultDTO loginByMock(MockMemberLoginCommand command) {
        if (!isMockLoginAllowedNow()) {
            throw new BusinessException(ExtMemberResultCode.MOCK_LOGIN_DISABLED);
        }
        String requestedTenantId = command != null ? command.getRequestedTenantId() : null;
        String mpAppId = command != null ? command.getMpAppId() : null;
        String clientAppId = command != null ? command.getClientAppId() : null;
        String clientChannel = command != null ? command.getClientChannel() : null;
        MemberTenantRouteResolver.ResolvedRoute route =
                routeResolver.resolve(clientAppId, clientChannel, mpAppId, requestedTenantId, false);
        long tenantId = route.effectiveTenantId();

        String rawPhone = command != null && StringUtils.hasText(command.getPhone())
                ? MemberCryptoSupport.requireValidPhone(command.getPhone())
                : DEFAULT_MOCK_PHONE;
        String nickname = command != null && StringUtils.hasText(command.getNickname())
                ? command.getNickname().trim()
                : DEFAULT_MOCK_NICKNAME;
        String openId = command != null && StringUtils.hasText(command.getOpenId())
                ? command.getOpenId().trim()
                : (DEFAULT_MOCK_PHONE.equals(rawPhone) ? DEFAULT_MOCK_OPEN_ID : deriveMockOpenId(rawPhone));
        String clientIp = command != null ? trimToNull(command.getClientIp()) : null;
        String deviceType = normalizeDeviceType(command != null ? command.getDeviceType() : null, DEVICE_MOCK);

        return executeInTenantTx(tenantId, () -> {
            LocalDateTime now = LocalDateTime.now();
            ExtMemberIdentity existingIdentity = identityMapper.selectOne(
                    Wrappers.<ExtMemberIdentity>lambdaQuery()
                            .eq(ExtMemberIdentity::getTenantId, tenantId)
                            .eq(ExtMemberIdentity::getChannelType, CHANNEL_MOCK)
                            .eq(ExtMemberIdentity::getAppId, "mock-app")
                            .eq(ExtMemberIdentity::getOpenId, openId)
                            .last("LIMIT 1")
            );
            if (existingIdentity != null) {
                ExtMemberUser byIdentity = userMapper.selectOne(
                        Wrappers.<ExtMemberUser>lambdaQuery()
                                .eq(ExtMemberUser::getTenantId, tenantId)
                                .eq(ExtMemberUser::getId, existingIdentity.getMemberId())
                );
                if (byIdentity != null) {
                    assertMemberEnabled(byIdentity);
                    refreshIdentityLogin(existingIdentity, null, null, now);
                    touchLastLogin(byIdentity, now, clientIp);
                    return toLoginResult(byIdentity, false, deviceType);
                }
                // 仅当关联会员已被清理残留孤儿身份记录时移除旧记录后再重建，避免撞 uk_ext_mem_id_open
                identityMapper.deleteById(existingIdentity.getId());
            }
            ExtMemberUser existing = findUserByPhone(tenantId, rawPhone);
            if (existing != null) {
                assertMemberEnabled(existing);
                touchLastLogin(existing, now, clientIp);
                return toLoginResult(existing, false, deviceType);
            }
            ExtMemberUser created = createMember(tenantId, rawPhone, nickname, null, CHANNEL_MOCK, now, clientIp);
            upsertIdentity(tenantId, created.getId(), CHANNEL_MOCK, "mock-app", openId, null, null, now);
            return toLoginResult(created, true, deviceType);
        });
    }

    @Override
    public MemberAppVersionCheckDTO checkAppVersion(CheckAppVersionCommand command) {
        if (command == null || appVersionAdminService == null) {
            throw new BusinessException(ExtMemberResultCode.APP_VERSION_INVALID);
        }
        String platform = MemberAppVersionAdminService.normalizeAndValidatePlatform(command.getPlatform());
        if (command.getVersionCode() == null || command.getVersionCode() <= 0) {
            throw new BusinessException(ExtMemberResultCode.APP_VERSION_INVALID, "当前版本构建号必须为正整数");
        }
        MemberTenantRouteResolver.ResolvedRoute route = routeResolver.resolve(
                command.getClientAppId(),
                command.getClientChannel(),
                command.getMpAppId(),
                command.getRequestedTenantId(),
                false
        );
        // 仅独立品牌 STANDALONE 模式读取归属租户版本；单租户、聚合态或无客户端头一律固定查询平台租户 0 防漂移
        long targetTenantId = route.tenantEnabled()
                && MemberCryptoSupport.CLIENT_MODE_STANDALONE.equals(route.clientMode())
                ? route.effectiveTenantId()
                : SolidConstants.PLATFORM_TENANT_ID;
        return appVersionAdminService.checkAppVersionForTenant(targetTenantId, platform, command.getVersionCode());
    }

    /**
     * 已登录会员自助绑定或更换手机号（严格执行冲突拒绝不合并原则：命中同租户其他会员直接抛 {@code 127003}）。
     *
     * @param tenantId 显式定界租户ID
     * @param memberId 当前登录会员ID
     * @param rawPhone 目标手机号
     * @return 更新后的会员实体
     */
    public ExtMemberUser bindPhoneForMember(Long tenantId, Long memberId, String rawPhone) {
        String normalizedPhone = MemberCryptoSupport.requireValidPhone(rawPhone);
        return executeInTenantTx(tenantId, () -> {
            ExtMemberUser member = userMapper.selectOne(
                    Wrappers.<ExtMemberUser>lambdaQuery()
                            .eq(ExtMemberUser::getTenantId, tenantId)
                            .eq(ExtMemberUser::getId, memberId)
            );
            if (member == null) {
                throw new BusinessException(ExtMemberResultCode.MEMBER_NOT_FOUND);
            }
            assertMemberEnabled(member);
            ExtMemberUser owner = findUserByPhone(tenantId, normalizedPhone);
            if (owner != null && !Objects.equals(owner.getId(), memberId)) {
                throw new BusinessException(ExtMemberResultCode.PHONE_ALREADY_BOUND);
            }
            String encrypted = MemberCryptoSupport.encryptPhoneForQuery(normalizedPhone);
            userMapper.update(
                    new ExtMemberUser(),
                    Wrappers.<ExtMemberUser>lambdaUpdate()
                            .eq(ExtMemberUser::getTenantId, tenantId)
                            .eq(ExtMemberUser::getId, memberId)
                            .set(ExtMemberUser::getPhone, encrypted)
            );
            member.setPhone(normalizedPhone);
            return member;
        });
    }

    /**
     * 调用微信 {@code getPhoneNumber} 并强制校验水印 {@code appid} 一致。
     *
     * @param template    微信模板
     * @param logicalKey  逻辑应用键
     * @param expectedApp 预期 AppID
     * @param phoneCode   临时手机号凭证
     * @return 纯手机号
     */
    public String fetchAndVerifyWechatPhone(
            WechatMpTemplate template,
            String logicalKey,
            String expectedApp,
            String phoneCode
    ) {
        WechatMpPhoneInfo info;
        try {
            info = template.getPhoneNumber(logicalKey, phoneCode);
        } catch (WechatMpException ex) {
            throw MemberWechatExceptionTranslator.translate(ex);
        }
        if (info == null || !StringUtils.hasText(info.getWatermarkAppId())
                || !expectedApp.equals(info.getWatermarkAppId().trim())) {
            log.warn("微信手机号水印 appId 校验失败: expectedApp={}", expectedApp);
            throw new BusinessException(ExtMemberResultCode.WECHAT_PHONE_FAILED);
        }
        String phone = StringUtils.hasText(info.getPurePhoneNumber())
                ? info.getPurePhoneNumber().trim()
                : info.getPhoneNumber();
        if (!StringUtils.hasText(phone)) {
            throw new BusinessException(ExtMemberResultCode.WECHAT_PHONE_FAILED);
        }
        return MemberCryptoSupport.requireValidPhone(phone);
    }

    private MemberLoginResultDTO mergeOrRegisterWechatMember(
            long tenantId,
            String appId,
            String openId,
            String unionId,
            String resolvedPhone,
            String clientIp
    ) {
        LocalDateTime now = LocalDateTime.now();
        ExtMemberIdentity byOpenId = identityMapper.selectOne(
                Wrappers.<ExtMemberIdentity>lambdaQuery()
                        .eq(ExtMemberIdentity::getTenantId, tenantId)
                        .eq(ExtMemberIdentity::getChannelType, MemberCryptoSupport.CHANNEL_WECHAT_MP)
                        .eq(ExtMemberIdentity::getAppId, appId)
                        .eq(ExtMemberIdentity::getOpenId, openId)
                        .last("LIMIT 1")
        );
        if (byOpenId != null) {
            ExtMemberUser member = requireMember(tenantId, byOpenId.getMemberId());
            assertMemberEnabled(member);
            if (resolvedPhone != null) {
                attachPhoneWithoutMerge(tenantId, member, resolvedPhone);
            }
            refreshIdentityLogin(byOpenId, unionId, null, now);
            touchLastLogin(member, now, clientIp);
            return toLoginResult(member, false, DEVICE_MP_WEIXIN);
        }

        // 未命中 openId 时按同租户 unionId 归并
        if (unionId != null) {
            ExtMemberIdentity byUnionId = identityMapper.selectOne(
                    Wrappers.<ExtMemberIdentity>lambdaQuery()
                            .eq(ExtMemberIdentity::getTenantId, tenantId)
                            .eq(ExtMemberIdentity::getUnionId, unionId)
                            .orderByAsc(ExtMemberIdentity::getBoundTime)
                            .last("LIMIT 1")
            );
            if (byUnionId != null) {
                ExtMemberUser member = requireMember(tenantId, byUnionId.getMemberId());
                assertMemberEnabled(member);
                if (resolvedPhone != null) {
                    attachPhoneWithoutMerge(tenantId, member, resolvedPhone);
                }
                upsertIdentity(tenantId, member.getId(), MemberCryptoSupport.CHANNEL_WECHAT_MP, appId, openId, unionId, null, now);
                touchLastLogin(member, now, clientIp);
                return toLoginResult(member, false, DEVICE_MP_WEIXIN);
            }
        }

        // 未命中身份但携解密手机号时按同租户手机号归并既有会员
        if (resolvedPhone != null) {
            ExtMemberUser byPhone = findUserByPhone(tenantId, resolvedPhone);
            if (byPhone != null) {
                assertMemberEnabled(byPhone);
                upsertIdentity(tenantId, byPhone.getId(), MemberCryptoSupport.CHANNEL_WECHAT_MP, appId, openId, unionId, null, now);
                touchLastLogin(byPhone, now, clientIp);
                return toLoginResult(byPhone, false, DEVICE_MP_WEIXIN);
            }
        }

        ExtMemberUser created = createMember(
                tenantId,
                resolvedPhone,
                "微信用户_" + tail4(openId),
                null,
                MemberCryptoSupport.CHANNEL_WECHAT_MP,
                now,
                clientIp
        );
        upsertIdentity(tenantId, created.getId(), MemberCryptoSupport.CHANNEL_WECHAT_MP, appId, openId, unionId, null, now);
        return toLoginResult(created, true, DEVICE_MP_WEIXIN);
    }

    private MemberLoginResultDTO mergeOrRegisterWechatAppMember(
            long tenantId,
            String appId,
            String openId,
            String unionId,
            String rawNickname,
            String rawAvatar,
            String deviceType,
            String clientIp
    ) {
        LocalDateTime now = LocalDateTime.now();
        ExtMemberIdentity byOpenId = identityMapper.selectOne(
                Wrappers.<ExtMemberIdentity>lambdaQuery()
                        .eq(ExtMemberIdentity::getTenantId, tenantId)
                        .eq(ExtMemberIdentity::getChannelType, MemberCryptoSupport.CHANNEL_WECHAT_APP)
                        .eq(ExtMemberIdentity::getAppId, appId)
                        .eq(ExtMemberIdentity::getOpenId, openId)
                        .last("LIMIT 1")
        );
        if (byOpenId != null) {
            ExtMemberUser member = requireMember(tenantId, byOpenId.getMemberId());
            assertMemberEnabled(member);
            refreshIdentityLogin(byOpenId, unionId, null, now);
            touchLastLogin(member, now, clientIp);
            return toLoginResult(member, false, deviceType);
        }

        // 未命中 openId 时按同租户微信生态（WECHAT_MP / WECHAT_APP）unionId 自动归并并补写 WECHAT_APP 身份行
        if (unionId != null) {
            ExtMemberIdentity byUnionId = identityMapper.selectOne(
                    Wrappers.<ExtMemberIdentity>lambdaQuery()
                            .eq(ExtMemberIdentity::getTenantId, tenantId)
                            .in(ExtMemberIdentity::getChannelType,
                                    List.of(MemberCryptoSupport.CHANNEL_WECHAT_MP, MemberCryptoSupport.CHANNEL_WECHAT_APP))
                            .eq(ExtMemberIdentity::getUnionId, unionId)
                            .orderByAsc(ExtMemberIdentity::getBoundTime)
                            .last("LIMIT 1")
            );
            if (byUnionId != null) {
                ExtMemberUser member = requireMember(tenantId, byUnionId.getMemberId());
                assertMemberEnabled(member);
                upsertIdentity(tenantId, member.getId(), MemberCryptoSupport.CHANNEL_WECHAT_APP,
                        appId, openId, unionId, null, now);
                touchLastLogin(member, now, clientIp);
                return toLoginResult(member, false, deviceType);
            }
        }

        String nickname = MemberSocialLoginHelper.sanitizeNickname(rawNickname, "微信用户_" + tail4(openId));
        String avatarUrl = MemberSocialLoginHelper.sanitizeExternalHttpsAvatarUrl(rawAvatar);
        ExtMemberUser created = createMember(
                tenantId,
                null,
                nickname,
                avatarUrl,
                MemberCryptoSupport.CHANNEL_WECHAT_APP,
                now,
                clientIp
        );
        upsertIdentity(tenantId, created.getId(), MemberCryptoSupport.CHANNEL_WECHAT_APP,
                appId, openId, unionId, null, now);
        return toLoginResult(created, true, deviceType);
    }

    private MemberLoginResultDTO loginOrRegisterAppleMember(
            long tenantId,
            String appId,
            String sub,
            String refreshToken,
            String requestedNickname,
            String deviceType,
            String clientIp
    ) {
        LocalDateTime now = LocalDateTime.now();
        ExtMemberIdentity bySub = identityMapper.selectOne(
                Wrappers.<ExtMemberIdentity>lambdaQuery()
                        .eq(ExtMemberIdentity::getTenantId, tenantId)
                        .eq(ExtMemberIdentity::getChannelType, MemberCryptoSupport.CHANNEL_APPLE)
                        .eq(ExtMemberIdentity::getAppId, appId)
                        .eq(ExtMemberIdentity::getOpenId, sub)
                        .last("LIMIT 1")
        );
        if (bySub != null) {
            ExtMemberUser member = requireMember(tenantId, bySub.getMemberId());
            assertMemberEnabled(member);
            refreshIdentityLogin(bySub, null, refreshToken, now);
            touchLastLogin(member, now, clientIp);
            return toLoginResult(member, false, deviceType);
        }

        // Apple 身份独立建档，不与微信生态跨渠道自动归并，且不持久化隐私中继邮箱
        String nickname = MemberSocialLoginHelper.sanitizeNickname(requestedNickname, "Apple用户_" + tail4(sub));
        ExtMemberUser created = createMember(
                tenantId,
                null,
                nickname,
                null,
                MemberCryptoSupport.CHANNEL_APPLE,
                now,
                clientIp
        );
        upsertIdentity(tenantId, created.getId(), MemberCryptoSupport.CHANNEL_APPLE,
                appId, sub, null, refreshToken, now);
        return toLoginResult(created, true, deviceType);
    }

    private void attachPhoneWithoutMerge(long tenantId, ExtMemberUser member, String resolvedPhone) {
        if (Objects.equals(member.getPhone(), resolvedPhone)) {
            return;
        }
        ExtMemberUser owner = findUserByPhone(tenantId, resolvedPhone);
        if (owner != null && !Objects.equals(owner.getId(), member.getId())) {
            throw new BusinessException(ExtMemberResultCode.PHONE_ALREADY_BOUND);
        }
        String encrypted = MemberCryptoSupport.encryptPhoneForQuery(resolvedPhone);
        userMapper.update(
                new ExtMemberUser(),
                Wrappers.<ExtMemberUser>lambdaUpdate()
                        .eq(ExtMemberUser::getTenantId, tenantId)
                        .eq(ExtMemberUser::getId, member.getId())
                        .set(ExtMemberUser::getPhone, encrypted)
        );
        member.setPhone(resolvedPhone);
    }

    private ExtMemberUser createMember(
            long tenantId,
            String phoneOrNull,
            String nickname,
            String registerChannel,
            LocalDateTime now,
            String clientIp
    ) {
        return createMember(tenantId, phoneOrNull, nickname, null, registerChannel, now, clientIp);
    }

    private ExtMemberUser createMember(
            long tenantId,
            String phoneOrNull,
            String nickname,
            String avatarUrl,
            String registerChannel,
            LocalDateTime now,
            String clientIp
    ) {
        ExtMemberUser entity = new ExtMemberUser();
        entity.setTenantId(tenantId);
        entity.setMemberNo("M" + IdWorker.getIdStr());
        entity.setPhone(MemberCryptoSupport.normalizePhoneOrNull(phoneOrNull));
        entity.setNickname(nickname);
        entity.setAvatarUrl(avatarUrl);
        entity.setGender(GENDER_UNKNOWN);
        entity.setStatus(CommonStatusEnum.NORMAL.getCode());
        entity.setRegisterChannel(registerChannel);
        entity.setLastLoginTime(now);
        entity.setLastLoginIp(clientIp);
        userMapper.insert(entity);
        return entity;
    }

    private void upsertIdentity(
            long tenantId,
            long memberId,
            String channelType,
            String appId,
            String openId,
            String unionId,
            String revokeToken,
            LocalDateTime now
    ) {
        ExtMemberIdentity identity = new ExtMemberIdentity();
        identity.setTenantId(tenantId);
        identity.setMemberId(memberId);
        identity.setChannelType(channelType);
        identity.setAppId(appId);
        identity.setOpenId(openId);
        identity.setUnionId(unionId);
        identity.setBoundTime(now);
        identity.setLastLoginTime(now);
        // 通过实体 insert 落盘，自动经 StrictEncryptTypeHandler 透明加密 revoke_token
        identity.setRevokeToken(trimToNull(revokeToken));
        identityMapper.insert(identity);
    }

    private void refreshIdentityLogin(
            ExtMemberIdentity identity,
            String unionId,
            String revokeToken,
            LocalDateTime now
    ) {
        // 使用实体补丁对象触发 StrictEncryptTypeHandler，避免 LambdaUpdateWrapper#set 绕过加密写入明文
        ExtMemberIdentity patch = new ExtMemberIdentity();
        patch.setLastLoginTime(now);
        if (!StringUtils.hasText(identity.getUnionId()) && StringUtils.hasText(unionId)) {
            patch.setUnionId(unionId);
        }
        String trimmedRevokeToken = trimToNull(revokeToken);
        if (trimmedRevokeToken != null) {
            patch.setRevokeToken(trimmedRevokeToken);
        }
        identityMapper.update(
                patch,
                Wrappers.<ExtMemberIdentity>lambdaUpdate()
                        .eq(ExtMemberIdentity::getTenantId, identity.getTenantId())
                        .eq(ExtMemberIdentity::getId, identity.getId())
        );
    }

    private void touchLastLogin(ExtMemberUser member, LocalDateTime now, String clientIp) {
        userMapper.update(
                new ExtMemberUser(),
                Wrappers.<ExtMemberUser>lambdaUpdate()
                        .eq(ExtMemberUser::getTenantId, member.getTenantId())
                        .eq(ExtMemberUser::getId, member.getId())
                        .set(ExtMemberUser::getLastLoginTime, now)
                        .set(ExtMemberUser::getLastLoginIp, clientIp)
        );
        member.setLastLoginTime(now);
        member.setLastLoginIp(clientIp);
    }

    private ExtMemberUser findUserByPhone(long tenantId, String normalizedPhone) {
        String encrypted = MemberCryptoSupport.encryptPhoneForQuery(normalizedPhone);
        if (encrypted == null) {
            return null;
        }
        return userMapper.selectOne(
                Wrappers.<ExtMemberUser>lambdaQuery()
                        .eq(ExtMemberUser::getTenantId, tenantId)
                        .eq(ExtMemberUser::getPhone, encrypted)
                        .last("LIMIT 1")
        );
    }

    private ExtMemberUser requireMember(long tenantId, long memberId) {
        ExtMemberUser member = userMapper.selectOne(
                Wrappers.<ExtMemberUser>lambdaQuery()
                        .eq(ExtMemberUser::getTenantId, tenantId)
                        .eq(ExtMemberUser::getId, memberId)
        );
        if (member == null) {
            throw new BusinessException(ExtMemberResultCode.MEMBER_NOT_FOUND);
        }
        return member;
    }

    private static void assertMemberEnabled(ExtMemberUser member) {
        if (!CommonStatusEnum.NORMAL.getCode().equals(member.getStatus())) {
            throw new BusinessException(ExtMemberResultCode.MEMBER_DISABLED);
        }
    }

    private WechatMpTemplate requireWechatTemplate() {
        WechatMpTemplate template = wechatMpTemplateProvider != null ? wechatMpTemplateProvider.getIfAvailable() : null;
        if (template == null) {
            throw new BusinessException(ExtMemberResultCode.WECHAT_API_FAILED, "微信小程序客户端未装配");
        }
        return template;
    }

    private boolean isMockLoginAllowedNow() {
        if (!properties.isMockLoginEnabled()) {
            return false;
        }
        return !isProdProfileActive(environment);
    }

    private MemberLoginResultDTO toLoginResult(ExtMemberUser user, boolean isNew, String deviceType) {
        String resolvedAvatar = avatarUrlResolver != null
                ? avatarUrlResolver.resolve(user.getAvatarUrl())
                : user.getAvatarUrl();
        return MemberLoginResultDTO.builder()
                .tenantId(user.getTenantId())
                .memberId(user.getId())
                .memberNo(user.getMemberNo())
                .nickname(user.getNickname())
                .avatarUrl(resolvedAvatar)
                .phoneBound(StringUtils.hasText(user.getPhone()))
                .newMember(isNew)
                .deviceType(deviceType)
                .build();
    }

    private <T> T executeInTenantTx(long tenantId, java.util.function.Supplier<T> action) {
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            if (transactionTemplate == null) {
                return action.get();
            }
            return transactionTemplate.execute(status -> action.get());
        });
    }

    /**
     * 基于手机号 SHA-256 截断派生确定性脱敏 MOCK openId：
     * 避免同租户多自定义演示手机号共用固定 openId 撞唯一键 {@code uk_ext_mem_id_open}，同时杜绝明文手机号进入索引列。
     */
    private static String deriveMockOpenId(String rawPhone) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(rawPhone.getBytes(StandardCharsets.UTF_8));
            return "mock-open-id-" + HexFormat.of().formatHex(hash).substring(0, 16);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("JDK 缺少 SHA-256 摘要算法", ex);
        }
    }

    private static String normalizeDeviceType(String deviceType, String fallback) {
        return StringUtils.hasText(deviceType)
                ? deviceType.trim().toUpperCase(Locale.ROOT)
                : fallback;
    }

    private static String tail4(String value) {
        if (!StringUtils.hasText(value)) {
            return "0000";
        }
        String trimmed = value.trim();
        return trimmed.length() <= 4 ? trimmed : trimmed.substring(trimmed.length() - 4);
    }

    private static String trimToNull(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    static boolean isProdProfileActive(Environment env) {
        if (env == null) {
            return false;
        }
        for (String profile : env.getActiveProfiles()) {
            if (!StringUtils.hasText(profile)) {
                continue;
            }
            String lower = profile.trim().toLowerCase(Locale.ROOT);
            if ("prod".equals(lower)
                    || "production".equals(lower)
                    || lower.startsWith("prod-")
                    || lower.startsWith("prod_")) {
                return true;
            }
        }
        return false;
    }
}
