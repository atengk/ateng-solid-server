package io.github.atengk.solid.ext.member.storage.service;

import cn.dev33.satoken.session.SaTerminalInfo;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.boot.social.model.SocialUser;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.boot.wechat.mp.template.WechatMpTemplate;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.common.spi.member.MemberAccountDeletionGuard;
import io.github.atengk.solid.common.spi.member.MemberDeletionBlockResult;
import io.github.atengk.solid.ext.member.api.enums.MemberSmsScene;
import io.github.atengk.solid.ext.member.api.enums.MemberSmsVerifyStatus;
import io.github.atengk.solid.ext.member.api.properties.SolidExtMemberProperties;
import io.github.atengk.solid.ext.member.api.result.ExtMemberResultCode;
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
import io.github.atengk.solid.ext.member.storage.request.MemberBindWxPhoneRequest;
import io.github.atengk.solid.ext.member.storage.request.MemberDeleteAccountRequest;
import io.github.atengk.solid.ext.member.storage.request.MemberProfileUpdateRequest;
import io.github.atengk.solid.ext.member.storage.support.MemberAvatarStorageHelper;
import io.github.atengk.solid.ext.member.storage.support.MemberAvatarUrlResolver;
import io.github.atengk.solid.ext.member.storage.support.MemberCryptoSupport;
import io.github.atengk.solid.ext.member.storage.support.MemberSocialLoginHelper;
import io.github.atengk.solid.ext.member.storage.support.MemberTenantRouteResolver;
import io.github.atengk.solid.ext.member.storage.vo.MemberAvatarUploadVO;
import io.github.atengk.solid.ext.member.storage.vo.MemberBoundIdentityVO;
import io.github.atengk.solid.ext.member.storage.vo.MemberProfileVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * C 端会员个人中心核心服务（零 {@code jakarta.servlet} 依赖）：
 * 承载个人资料读写、独立守卫头像上传与事务补偿、微信水印手机号绑定、短信自助绑号、
 * 第三方身份管理（{@code WECHAT_MP}/{@code WECHAT_APP}/{@code APPLE}）与满足合规要求的即时自助账号注销闭环。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Slf4j
public class MemberProfileService {

    /**
     * 终端会话扩展属性键：签发时刻 Unix 秒级时间戳（须与 {@code MemberSessionService} 保持一致）
     */
    public static final String TERMINAL_EXTRA_LOGIN_AT_EPOCH_SEC = "loginAtEpochSec";

    /**
     * 注销后的匿名占位昵称
     */
    public static final String ANONYMIZED_NICKNAME = "已注销用户";

    private static final String HTTPS_PREFIX = "https://";
    private static final int GENDER_UNKNOWN = 2;
    private static final Set<String> FORMAL_IDENTITY_CHANNELS = Set.of(
            MemberCryptoSupport.CHANNEL_WECHAT_MP,
            MemberCryptoSupport.CHANNEL_WECHAT_APP,
            MemberCryptoSupport.CHANNEL_APPLE
    );

    private final ExtMemberUserMapper userMapper;
    private final ExtMemberIdentityMapper identityMapper;
    private final ExtMemberClientMapper clientMapper;
    private final MemberAvatarUrlResolver avatarUrlResolver;
    private final MemberAvatarStorageHelper avatarStorageHelper;
    private final MemberTenantRouteResolver routeResolver;
    private final RemoteMemberAuthServiceImpl remoteMemberAuthService;
    private final ObjectProvider<WechatMpTemplate> wechatMpTemplateProvider;
    private final ObjectProvider<MemberSmsOtpStore> otpStoreProvider;
    private final ObjectProvider<StorageOperations> storageOperationsProvider;
    private final SolidExtMemberProperties properties;
    private final TransactionTemplate transactionTemplate;
    private final MemberSocialLoginHelper socialLoginHelper;
    private final ObjectProvider<MemberAccountDeletionGuard> deletionGuardsProvider;
    private final Clock clock;

    /**
     * 兼容历史 12 参构造器（未注入社交协作者、注销阻断守卫与自定义时钟时安全降级）。
     */
    public MemberProfileService(
            ExtMemberUserMapper userMapper,
            ExtMemberIdentityMapper identityMapper,
            ExtMemberClientMapper clientMapper,
            MemberAvatarUrlResolver avatarUrlResolver,
            MemberAvatarStorageHelper avatarStorageHelper,
            MemberTenantRouteResolver routeResolver,
            RemoteMemberAuthServiceImpl remoteMemberAuthService,
            ObjectProvider<WechatMpTemplate> wechatMpTemplateProvider,
            ObjectProvider<MemberSmsOtpStore> otpStoreProvider,
            ObjectProvider<StorageOperations> storageOperationsProvider,
            SolidExtMemberProperties properties,
            TransactionTemplate transactionTemplate
    ) {
        this(
                userMapper,
                identityMapper,
                clientMapper,
                avatarUrlResolver,
                avatarStorageHelper,
                routeResolver,
                remoteMemberAuthService,
                wechatMpTemplateProvider,
                otpStoreProvider,
                storageOperationsProvider,
                properties,
                transactionTemplate,
                null,
                null,
                null
        );
    }

    /**
     * 全参构造器（含微信 App / Apple 社交直换与吊销协作者、注销前置阻断守卫集合与时钟）。
     */
    public MemberProfileService(
            ExtMemberUserMapper userMapper,
            ExtMemberIdentityMapper identityMapper,
            ExtMemberClientMapper clientMapper,
            MemberAvatarUrlResolver avatarUrlResolver,
            MemberAvatarStorageHelper avatarStorageHelper,
            MemberTenantRouteResolver routeResolver,
            RemoteMemberAuthServiceImpl remoteMemberAuthService,
            ObjectProvider<WechatMpTemplate> wechatMpTemplateProvider,
            ObjectProvider<MemberSmsOtpStore> otpStoreProvider,
            ObjectProvider<StorageOperations> storageOperationsProvider,
            SolidExtMemberProperties properties,
            TransactionTemplate transactionTemplate,
            MemberSocialLoginHelper socialLoginHelper,
            ObjectProvider<MemberAccountDeletionGuard> deletionGuardsProvider,
            Clock clock
    ) {
        this.userMapper = userMapper;
        this.identityMapper = identityMapper;
        this.clientMapper = clientMapper;
        this.avatarUrlResolver = avatarUrlResolver;
        this.avatarStorageHelper = avatarStorageHelper;
        this.routeResolver = routeResolver;
        this.remoteMemberAuthService = remoteMemberAuthService;
        this.wechatMpTemplateProvider = wechatMpTemplateProvider;
        this.otpStoreProvider = otpStoreProvider;
        this.storageOperationsProvider = storageOperationsProvider;
        this.properties = properties;
        this.transactionTemplate = transactionTemplate;
        this.socialLoginHelper = socialLoginHelper != null ? socialLoginHelper : new MemberSocialLoginHelper(null);
        this.deletionGuardsProvider = deletionGuardsProvider;
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    /**
     * 查询当前登录会员个人资料（仅返回脱敏手机号与 {@code phoneBound}）。
     *
     * @param tenantId 当前会话租户ID
     * @param memberId 当前登录会员ID
     * @return 脱敏个人资料视图
     */
    public MemberProfileVO getProfile(Long tenantId, Long memberId) {
        ExtMemberUser member = TenantContextHolder.runWithTenant(tenantId, () -> requireActiveMember(tenantId, memberId));
        return toProfileVO(member);
    }

    /**
     * 更新当前会员昵称、性别或合法头像地址。
     *
     * @param tenantId 当前会话租户ID
     * @param memberId 当前登录会员ID
     * @param request  资料更新请求
     * @return 更新后的脱敏个人资料视图
     */
    public MemberProfileVO updateProfile(Long tenantId, Long memberId, MemberProfileUpdateRequest request) {
        String normalizedAvatar = request != null && StringUtils.hasText(request.getAvatarUrl())
                ? validateAndNormalizeAvatarUrl(tenantId, memberId, request.getAvatarUrl())
                : null;
        String normalizedNickname = request != null && StringUtils.hasText(request.getNickname())
                ? request.getNickname().trim()
                : null;
        Integer gender = request != null ? request.getGender() : null;

        ExtMemberUser updated = executeInTenantTx(tenantId, () -> {
            ExtMemberUser member = requireActiveMember(tenantId, memberId);
            String oldAvatarKey = member.getAvatarUrl();

            var update = Wrappers.<ExtMemberUser>lambdaUpdate()
                    .eq(ExtMemberUser::getTenantId, tenantId)
                    .eq(ExtMemberUser::getId, memberId);
            boolean hasChange = false;
            if (normalizedNickname != null) {
                update.set(ExtMemberUser::getNickname, normalizedNickname);
                member.setNickname(normalizedNickname);
                hasChange = true;
            }
            if (gender != null) {
                update.set(ExtMemberUser::getGender, gender);
                member.setGender(gender);
                hasChange = true;
            }
            if (normalizedAvatar != null) {
                update.set(ExtMemberUser::getAvatarUrl, normalizedAvatar);
                member.setAvatarUrl(normalizedAvatar);
                hasChange = true;
            }
            if (hasChange) {
                userMapper.update(new ExtMemberUser(), update);
                if (normalizedAvatar != null && !Objects.equals(oldAvatarKey, normalizedAvatar)) {
                    StorageOperations storage = storageOperationsProvider != null
                            ? storageOperationsProvider.getIfAvailable()
                            : null;
                    avatarStorageHelper.scheduleDeleteOldAvatarAfterCommit(storage, oldAvatarKey, normalizedAvatar);
                }
            }
            return member;
        });
        return toProfileVO(updated);
    }

    /**
     * 执行事务外头像上传 + 短事务写库更新 + 失败静默反向补偿 + 提交后异步删旧对象。
     *
     * @param tenantId         当前会话租户ID
     * @param memberId         当前登录会员ID
     * @param content          文件字节内容
     * @param originalFilename 原始文件名
     * @param contentType      声明的 MIME 类型
     * @return 新头像对象键与 2 小时预签名访问直链
     */
    public MemberAvatarUploadVO uploadAvatar(
            Long tenantId,
            Long memberId,
            byte[] content,
            String originalFilename,
            String contentType
    ) {
        TenantContextHolder.runWithTenant(tenantId, () -> requireActiveMember(tenantId, memberId));
        MemberAvatarStorageHelper.ValidatedAvatar validated =
                avatarStorageHelper.validateUpload(content, originalFilename, contentType);
        StorageOperations storage = avatarStorageHelper.requireStorageOperations();

        // 数据库事务外落盘对象，避免大文件 IO 长期持有数据库连接
        String newKey = avatarStorageHelper.uploadWithoutTransaction(storage, tenantId, memberId, content, validated);
        try {
            executeInTenantTx(tenantId, () -> {
                ExtMemberUser member = requireActiveMember(tenantId, memberId);
                String oldAvatarKey = member.getAvatarUrl();
                userMapper.update(
                        new ExtMemberUser(),
                        Wrappers.<ExtMemberUser>lambdaUpdate()
                                .eq(ExtMemberUser::getTenantId, tenantId)
                                .eq(ExtMemberUser::getId, memberId)
                                .set(ExtMemberUser::getAvatarUrl, newKey)
                );
                avatarStorageHelper.scheduleDeleteOldAvatarAfterCommit(storage, oldAvatarKey, newKey);
                return null;
            });
        } catch (RuntimeException | Error ex) {
            avatarStorageHelper.deleteQuietly(storage, newKey);
            throw ex;
        }
        return new MemberAvatarUploadVO(newKey, avatarStorageHelper.resolvePreviewUrl(newKey));
    }

    /**
     * 通过微信 {@code getPhoneNumber} 快速验证凭证绑定或更换手机号（严格强校水印与拒绝冲突合并）。
     *
     * @param tenantId    当前会话租户ID
     * @param memberId    当前登录会员ID
     * @param request     微信绑定请求
     * @param headerAppId 可选请求头 {@code X-Mp-App-Id}
     * @return 更新后的个人资料视图
     */
    public MemberProfileVO bindWxPhone(
            Long tenantId,
            Long memberId,
            MemberBindWxPhoneRequest request,
            String headerAppId
    ) {
        if (request == null || !StringUtils.hasText(request.getPhoneCode())) {
            throw new BusinessException(ExtMemberResultCode.WECHAT_PHONE_FAILED, "微信手机号凭证不能为空");
        }
        TenantContextHolder.runWithTenant(tenantId, () -> requireActiveMember(tenantId, memberId));

        String effectiveAppId = StringUtils.hasText(headerAppId)
                ? headerAppId.trim()
                : (StringUtils.hasText(request.getAppId()) ? request.getAppId().trim() : null);
        ExtMemberClient client = resolveClientForBindPhone(tenantId, memberId, effectiveAppId);
        WechatMpTemplate template = wechatMpTemplateProvider != null ? wechatMpTemplateProvider.getIfAvailable() : null;
        if (template == null) {
            throw new BusinessException(ExtMemberResultCode.WECHAT_API_FAILED, "微信小程序客户端未装配");
        }

        String logicalKey = MemberCryptoSupport.buildLogicalAppKey(client.getTenantId(), client.getAppId());
        String phone = remoteMemberAuthService.fetchAndVerifyWechatPhone(
                template, logicalKey, client.getAppId(), request.getPhoneCode().trim()
        );
        ExtMemberUser updated = remoteMemberAuthService.bindPhoneForMember(tenantId, memberId, phone);
        return toProfileVO(updated);
    }

    /**
     * 通过 {@code BIND_PHONE} 场景短信验证码自助绑定或更换手机号（单体共享 Bean / Cloud 只读共享 Redis）。
     *
     * @param tenantId 当前会话租户ID
     * @param memberId 当前登录会员ID
     * @param request  短信绑号请求
     * @return 更新后的个人资料视图
     */
    public MemberProfileVO bindPhone(Long tenantId, Long memberId, MemberBindPhoneRequest request) {
        if (!properties.getSms().isEnabled()) {
            throw new BusinessException(ExtMemberResultCode.SMS_CHANNEL_DISABLED);
        }
        String normalizedPhone = MemberCryptoSupport.requireValidPhone(request != null ? request.getPhone() : null);
        String code = request != null && StringUtils.hasText(request.getCode()) ? request.getCode().trim() : null;
        if (code == null) {
            throw new BusinessException(ExtMemberResultCode.SMS_CODE_INVALID);
        }
        TenantContextHolder.runWithTenant(tenantId, () -> requireActiveMember(tenantId, memberId));

        MemberSmsOtpStore otpStore = otpStoreProvider != null ? otpStoreProvider.getIfAvailable() : null;
        if (otpStore == null) {
            throw new BusinessException(ExtMemberResultCode.SMS_SEND_FAILED);
        }
        MemberSmsVerifyStatus status = otpStore.verifyAndConsume(
                tenantId, MemberSmsScene.BIND_PHONE, normalizedPhone, code
        );
        if (status != MemberSmsVerifyStatus.CONSUMED) {
            throw new BusinessException(ExtMemberResultCode.SMS_CODE_INVALID);
        }
        ExtMemberUser updated = remoteMemberAuthService.bindPhoneForMember(tenantId, memberId, normalizedPhone);
        return toProfileVO(updated);
    }

    /**
     * 查询当前会员已绑定的正式外部渠道列表（过滤 {@code MOCK}，零 {@code openId}/{@code unionId}/{@code revokeToken} 泄漏）。
     *
     * @param tenantId 当前会话租户ID
     * @param memberId 当前登录会员ID
     * @return 含服务端 {@code unbindable} 计算结果的脱敏身份列表
     */
    public List<MemberBoundIdentityVO> listIdentities(Long tenantId, Long memberId) {
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtMemberUser member = requireActiveMember(tenantId, memberId);
            List<ExtMemberIdentity> identities = loadMemberIdentities(tenantId, memberId);
            return buildBoundIdentityVOs(member, identities);
        });
    }

    /**
     * 换取微信 App 授权码并绑定至当前会员（同租户他人 {@code openId} 或微信 {@code unionId} 冲突严格抛 {@code 127024}）。
     *
     * @param tenantId      当前会话租户ID
     * @param memberId      当前登录会员ID
     * @param request       绑定请求
     * @param clientAppId   可选请求头 {@code X-Client-App-Id}
     * @param clientChannel 可选请求头 {@code X-Client-Channel}
     * @return 更新后的脱敏身份列表
     */
    public List<MemberBoundIdentityVO> bindWxApp(
            Long tenantId,
            Long memberId,
            MemberBindWxAppRequest request,
            String clientAppId,
            String clientChannel
    ) {
        if (request == null || !StringUtils.hasText(request.getCode())) {
            throw new BusinessException(ExtMemberResultCode.WECHAT_APP_LOGIN_FAILED, "微信授权码不能为空");
        }
        TenantContextHolder.runWithTenant(tenantId, () -> requireActiveMember(tenantId, memberId));

        MemberTenantRouteResolver.ResolvedRoute route = routeResolver.resolve(
                trimToNull(clientAppId), trimToNull(clientChannel), null, String.valueOf(tenantId), false
        );
        ExtMemberClient client = routeResolver.requireActiveCredentialClient(
                route, MemberCryptoSupport.CHANNEL_WECHAT_APP, trimToNull(request.getAppId())
        );
        String logicalKey = MemberCryptoSupport.buildSocialLogicalAppKey(
                client.getTenantId(), MemberCryptoSupport.CHANNEL_WECHAT_APP, client.getAppId()
        );

        // 事务外调用微信开放平台换码，避免网络 IO 占用数据库连接
        SocialUser socialUser = socialLoginHelper.exchangeWechatAppUser(logicalKey, request.getCode());
        String openId = MemberSocialLoginHelper.firstNonBlank(socialUser.getOpenId(), socialUser.getProviderUserId());
        String unionId = trimToNull(socialUser.getUnionId());
        String appId = client.getAppId();

        return executeInTenantTx(tenantId, () -> {
            ExtMemberUser member = requireActiveMember(tenantId, memberId);
            LocalDateTime now = LocalDateTime.now(clock);

            ExtMemberIdentity byOpenId = identityMapper.selectOne(
                    Wrappers.<ExtMemberIdentity>lambdaQuery()
                            .eq(ExtMemberIdentity::getTenantId, tenantId)
                            .eq(ExtMemberIdentity::getChannelType, MemberCryptoSupport.CHANNEL_WECHAT_APP)
                            .eq(ExtMemberIdentity::getAppId, appId)
                            .eq(ExtMemberIdentity::getOpenId, openId)
                            .last("LIMIT 1")
            );
            if (byOpenId != null && !Objects.equals(byOpenId.getMemberId(), memberId)) {
                throw new BusinessException(ExtMemberResultCode.IDENTITY_ALREADY_BOUND);
            }
            if (unionId != null) {
                ExtMemberIdentity otherByUnionId = identityMapper.selectOne(
                        Wrappers.<ExtMemberIdentity>lambdaQuery()
                                .eq(ExtMemberIdentity::getTenantId, tenantId)
                                .in(ExtMemberIdentity::getChannelType,
                                        List.of(MemberCryptoSupport.CHANNEL_WECHAT_MP, MemberCryptoSupport.CHANNEL_WECHAT_APP))
                                .eq(ExtMemberIdentity::getUnionId, unionId)
                                .ne(ExtMemberIdentity::getMemberId, memberId)
                                .last("LIMIT 1")
                );
                if (otherByUnionId != null) {
                    throw new BusinessException(ExtMemberResultCode.IDENTITY_ALREADY_BOUND);
                }
            }

            if (byOpenId != null) {
                ExtMemberIdentity patch = new ExtMemberIdentity();
                patch.setLastLoginTime(now);
                if (!StringUtils.hasText(byOpenId.getUnionId()) && unionId != null) {
                    patch.setUnionId(unionId);
                }
                identityMapper.update(
                        patch,
                        Wrappers.<ExtMemberIdentity>lambdaUpdate()
                                .eq(ExtMemberIdentity::getTenantId, tenantId)
                                .eq(ExtMemberIdentity::getId, byOpenId.getId())
                );
            } else {
                ExtMemberIdentity identity = new ExtMemberIdentity();
                identity.setTenantId(tenantId);
                identity.setMemberId(memberId);
                identity.setChannelType(MemberCryptoSupport.CHANNEL_WECHAT_APP);
                identity.setAppId(appId);
                identity.setOpenId(openId);
                identity.setUnionId(unionId);
                identity.setBoundTime(now);
                identity.setLastLoginTime(now);
                identityMapper.insert(identity);
            }
            return buildBoundIdentityVOs(member, loadMemberIdentities(tenantId, memberId));
        });
    }

    /**
     * 验签 Sign in with Apple 身份令牌（可选换取 {@code refresh_token} 加密保存）并绑定至当前会员（冲突拒绝抛 {@code 127024}）。
     *
     * @param tenantId      当前会话租户ID
     * @param memberId      当前登录会员ID
     * @param request       绑定请求
     * @param clientAppId   可选请求头 {@code X-Client-App-Id}
     * @param clientChannel 可选请求头 {@code X-Client-Channel}
     * @return 更新后的脱敏身份列表
     */
    public List<MemberBoundIdentityVO> bindApple(
            Long tenantId,
            Long memberId,
            MemberBindAppleRequest request,
            String clientAppId,
            String clientChannel
    ) {
        if (request == null || !StringUtils.hasText(request.getIdentityToken())) {
            throw new BusinessException(ExtMemberResultCode.APPLE_LOGIN_FAILED, "Apple 身份令牌不能为空");
        }
        TenantContextHolder.runWithTenant(tenantId, () -> requireActiveMember(tenantId, memberId));

        MemberTenantRouteResolver.ResolvedRoute route = routeResolver.resolve(
                trimToNull(clientAppId), trimToNull(clientChannel), null, String.valueOf(tenantId), false
        );
        ExtMemberClient client = routeResolver.requireActiveCredentialClient(
                route, MemberCryptoSupport.CHANNEL_APPLE, trimToNull(request.getAppId())
        );
        String logicalKey = MemberCryptoSupport.buildSocialLogicalAppKey(
                client.getTenantId(), MemberCryptoSupport.CHANNEL_APPLE, client.getAppId()
        );

        // 事务外完成 JWKS 验签与可选 authorizationCode 换取 refresh_token
        SocialUser socialUser = socialLoginHelper.exchangeAppleUser(
                logicalKey,
                request.getIdentityToken(),
                request.getAuthorizationCode(),
                request.getRawNonce(),
                request.getNonce()
        );
        String sub = MemberSocialLoginHelper.firstNonBlank(socialUser.getOpenId(), socialUser.getProviderUserId());
        String refreshToken = socialUser.getToken() != null
                ? trimToNull(socialUser.getToken().getRefreshToken())
                : null;
        String appId = client.getAppId();

        return executeInTenantTx(tenantId, () -> {
            ExtMemberUser member = requireActiveMember(tenantId, memberId);
            LocalDateTime now = LocalDateTime.now(clock);

            ExtMemberIdentity bySub = identityMapper.selectOne(
                    Wrappers.<ExtMemberIdentity>lambdaQuery()
                            .eq(ExtMemberIdentity::getTenantId, tenantId)
                            .eq(ExtMemberIdentity::getChannelType, MemberCryptoSupport.CHANNEL_APPLE)
                            .eq(ExtMemberIdentity::getAppId, appId)
                            .eq(ExtMemberIdentity::getOpenId, sub)
                            .last("LIMIT 1")
            );
            if (bySub != null && !Objects.equals(bySub.getMemberId(), memberId)) {
                throw new BusinessException(ExtMemberResultCode.IDENTITY_ALREADY_BOUND);
            }

            if (bySub != null) {
                // 使用实体补丁对象触发 StrictEncryptTypeHandler，避免 LambdaUpdateWrapper#set 绕过加密写入明文
                ExtMemberIdentity patch = new ExtMemberIdentity();
                patch.setLastLoginTime(now);
                if (refreshToken != null) {
                    patch.setRevokeToken(refreshToken);
                }
                identityMapper.update(
                        patch,
                        Wrappers.<ExtMemberIdentity>lambdaUpdate()
                                .eq(ExtMemberIdentity::getTenantId, tenantId)
                                .eq(ExtMemberIdentity::getId, bySub.getId())
                );
            } else {
                ExtMemberIdentity identity = new ExtMemberIdentity();
                identity.setTenantId(tenantId);
                identity.setMemberId(memberId);
                identity.setChannelType(MemberCryptoSupport.CHANNEL_APPLE);
                identity.setAppId(appId);
                identity.setOpenId(sub);
                identity.setBoundTime(now);
                identity.setLastLoginTime(now);
                identity.setRevokeToken(refreshToken);
                identityMapper.insert(identity);
            }
            return buildBoundIdentityVOs(member, loadMemberIdentities(tenantId, memberId));
        });
    }

    /**
     * 解绑当前会员指定的正式外部渠道（守住最后登录凭证底线，解绑 Apple 含 {@code revoke_token} 时提交后尽力吊销）。
     *
     * @param tenantId       当前会话租户ID
     * @param memberId       当前登录会员ID
     * @param rawChannelType 目标渠道类型（仅支持 {@code WECHAT_MP} / {@code WECHAT_APP} / {@code APPLE}）
     * @return 解绑后的脱敏身份列表
     */
    public List<MemberBoundIdentityVO> unbindIdentity(Long tenantId, Long memberId, String rawChannelType) {
        String channelType = normalizeFormalChannelOrThrow(rawChannelType);
        List<AppleRevokeTask> revokeTasks = new ArrayList<>();

        List<MemberBoundIdentityVO> remainingVOs = executeInTenantTx(tenantId, () -> {
            ExtMemberUser member = requireActiveMember(tenantId, memberId);
            List<ExtMemberIdentity> identities = loadMemberIdentities(tenantId, memberId);

            List<ExtMemberIdentity> matchedTargets = new ArrayList<>();
            Map<String, List<ExtMemberIdentity>> remainingByChannel = new LinkedHashMap<>();
            for (ExtMemberIdentity item : identities) {
                if (item == null || !StringUtils.hasText(item.getChannelType())) {
                    continue;
                }
                String normalized = item.getChannelType().trim().toUpperCase(Locale.ROOT);
                if (!FORMAL_IDENTITY_CHANNELS.contains(normalized)) {
                    continue;
                }
                if (channelType.equals(normalized)) {
                    matchedTargets.add(item);
                } else {
                    remainingByChannel.computeIfAbsent(normalized, k -> new ArrayList<>()).add(item);
                }
            }
            if (matchedTargets.isEmpty()) {
                throw new BusinessException(ExtMemberResultCode.IDENTITY_NOT_FOUND);
            }

            int remainingCredentials = (StringUtils.hasText(member.getPhone()) ? 1 : 0) + remainingByChannel.size();
            if (remainingCredentials < 1) {
                throw new BusinessException(ExtMemberResultCode.CANNOT_UNBIND_LAST_CREDENTIAL);
            }

            if (MemberCryptoSupport.CHANNEL_APPLE.equals(channelType)) {
                collectAppleRevokeTasks(tenantId, matchedTargets, revokeTasks);
            }

            identityMapper.delete(
                    Wrappers.<ExtMemberIdentity>lambdaQuery()
                            .eq(ExtMemberIdentity::getTenantId, tenantId)
                            .eq(ExtMemberIdentity::getMemberId, memberId)
                            .eq(ExtMemberIdentity::getChannelType, channelType)
            );

            List<ExtMemberIdentity> remainingIdentities = new ArrayList<>();
            remainingByChannel.values().forEach(remainingIdentities::addAll);
            return buildBoundIdentityVOs(member, remainingIdentities);
        });

        // 事务提交后尽力吊销 Apple 令牌，上游异常仅记 WARN 不阻塞解绑
        if (!revokeTasks.isEmpty()) {
            runAfterCommitOrNow(() -> revokeTasks.forEach(
                    task -> socialLoginHelper.revokeAppleTokenBestEffort(task.logicalKey(), task.revokeToken())
            ));
        }
        return remainingVOs;
    }

    /**
     * 即时自助注销当前登录会员账号（满足 Apple Guideline 5.1.1(v)）：
     * 双轨二次认证 -> 全量在途业务守卫检查 -> 单事务匿名化软删主表并物理清空渠道身份 -> 提交后强退/删头像/尽力吊销 Apple。
     *
     * @param tenantId 当前会话租户ID
     * @param memberId 当前登录会员ID
     * @param request  注销确认载荷
     */
    public void deleteAccount(Long tenantId, Long memberId, MemberDeleteAccountRequest request) {
        if (request == null || !Boolean.TRUE.equals(request.getConfirmed())) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "请先确认注销风险提示");
        }

        // 1. 校验活跃会员并按双轨执行二次身份认证（已绑手机走 DELETE_ACCOUNT 短信码，纯三方核验近期登录时间窗口）
        ExtMemberUser preCheckMember = TenantContextHolder.runWithTenant(
                tenantId, () -> requireActiveMember(tenantId, memberId)
        );
        verifyDeleteAccountReauth(tenantId, preCheckMember, request);

        // 2. 顺序执行全部下游注销前置阻断守卫（含 ext-mall 真实在途订单与进行中售后）
        runAccountDeletionGuards(tenantId, memberId);

        // 3. 单事务内匿名化软删 ext_member_user（释放 phone 唯一键）并物理删除名下全部 ext_member_identity
        List<AppleRevokeTask> revokeTasks = new ArrayList<>();
        executeInTenantTx(tenantId, () -> {
            ExtMemberUser member = requireActiveMember(tenantId, memberId);
            String oldAvatarKey = member.getAvatarUrl();

            List<ExtMemberIdentity> identities = loadMemberIdentities(tenantId, memberId);
            collectAppleRevokeTasks(tenantId, identities, revokeTasks);

            userMapper.update(
                    new ExtMemberUser(),
                    Wrappers.<ExtMemberUser>lambdaUpdate()
                            .eq(ExtMemberUser::getTenantId, tenantId)
                            .eq(ExtMemberUser::getId, memberId)
                            .set(ExtMemberUser::getPhone, null)
                            .set(ExtMemberUser::getNickname, ANONYMIZED_NICKNAME)
                            .set(ExtMemberUser::getAvatarUrl, null)
                            .set(ExtMemberUser::getGender, GENDER_UNKNOWN)
                            .set(ExtMemberUser::getRemark, null)
                            .set(ExtMemberUser::getStatus, CommonStatusEnum.DISABLED.getCode())
            );
            userMapper.deleteById(memberId);

            identityMapper.delete(
                    Wrappers.<ExtMemberIdentity>lambdaQuery()
                            .eq(ExtMemberIdentity::getTenantId, tenantId)
                            .eq(ExtMemberIdentity::getMemberId, memberId)
            );

            try {
                StorageOperations storage = storageOperationsProvider != null
                        ? storageOperationsProvider.getIfAvailable()
                        : null;
                avatarStorageHelper.scheduleDeleteOldAvatarAfterCommit(storage, oldAvatarKey, null);
            } catch (RuntimeException ex) {
                log.warn("会员注销注册旧头像异步清理失败（已忽略，不影响注销）: tenantId={}, memberId={}, errorType={}",
                        tenantId, memberId, ex.getClass().getSimpleName());
            }
            return null;
        });

        // 4. 事务提交后全端强退并尽力吊销 Apple 令牌（外部故障仅记 WARN，绝不回滚注销）
        runAfterCommitOrNow(() -> {
            kickoutAllAppSessionsQuietly(tenantId, memberId);
            for (AppleRevokeTask task : revokeTasks) {
                socialLoginHelper.revokeAppleTokenBestEffort(task.logicalKey(), task.revokeToken());
            }
        });
    }

    private void verifyDeleteAccountReauth(
            Long tenantId,
            ExtMemberUser member,
            MemberDeleteAccountRequest request
    ) {
        if (StringUtils.hasText(member.getPhone())) {
            if (!properties.getSms().isEnabled()) {
                throw new BusinessException(ExtMemberResultCode.SMS_CHANNEL_DISABLED);
            }
            String smsCode = trimToNull(request.getSmsCode());
            if (smsCode == null) {
                throw new BusinessException(ExtMemberResultCode.SMS_CODE_INVALID);
            }
            MemberSmsOtpStore otpStore = otpStoreProvider != null ? otpStoreProvider.getIfAvailable() : null;
            if (otpStore == null) {
                throw new BusinessException(ExtMemberResultCode.SMS_SEND_FAILED);
            }
            MemberSmsVerifyStatus status = otpStore.verifyAndConsume(
                    tenantId, MemberSmsScene.DELETE_ACCOUNT, member.getPhone().trim(), smsCode
            );
            if (status != MemberSmsVerifyStatus.CONSUMED) {
                throw new BusinessException(ExtMemberResultCode.SMS_CODE_INVALID);
            }
            return;
        }

        // 纯三方未绑手机会员：核验当前设备令牌签发时刻距今是否位于允许的近期重认证窗口内（默认 15 分钟）
        long maxWindowSeconds = properties != null && properties.getAccountDeleteReauthWindow() != null
                ? properties.getAccountDeleteReauthWindow().toSeconds()
                : 900L;
        SaTerminalInfo terminalInfo = LoginHelper.getTerminalInfo(SolidConstants.APP_LOGIN_TYPE);
        Long loginAtEpochSec = extractEpochSecond(terminalInfo);
        long nowEpochSec = clock.instant().getEpochSecond();
        if (loginAtEpochSec == null || loginAtEpochSec <= 0L || (nowEpochSec - loginAtEpochSec) > maxWindowSeconds) {
            throw new BusinessException(ExtMemberResultCode.ACCOUNT_DELETE_REAUTH_REQUIRED);
        }
    }

    private void runAccountDeletionGuards(Long tenantId, Long memberId) {
        if (deletionGuardsProvider == null) {
            return;
        }
        List<MemberAccountDeletionGuard> guards = deletionGuardsProvider.orderedStream().toList();
        for (MemberAccountDeletionGuard guard : guards) {
            if (guard == null) {
                continue;
            }
            MemberDeletionBlockResult result = guard.checkCanDelete(tenantId, memberId);
            if (result != null && result.blocked()) {
                throw new BusinessException(ExtMemberResultCode.ACCOUNT_DELETE_BLOCKED, result.reason());
            }
        }
    }

    private List<ExtMemberIdentity> loadMemberIdentities(Long tenantId, Long memberId) {
        List<ExtMemberIdentity> rows = identityMapper.selectList(
                Wrappers.<ExtMemberIdentity>lambdaQuery()
                        .eq(ExtMemberIdentity::getTenantId, tenantId)
                        .eq(ExtMemberIdentity::getMemberId, memberId)
                        .orderByAsc(ExtMemberIdentity::getBoundTime)
        );
        return rows != null ? rows : List.of();
    }

    private static List<MemberBoundIdentityVO> buildBoundIdentityVOs(
            ExtMemberUser member,
            List<ExtMemberIdentity> identities
    ) {
        Map<String, BoundChannelAggregate> aggregated = new LinkedHashMap<>();
        if (!CollectionUtils.isEmpty(identities)) {
            for (ExtMemberIdentity row : identities) {
                if (row == null || !StringUtils.hasText(row.getChannelType())) {
                    continue;
                }
                String channel = row.getChannelType().trim().toUpperCase(Locale.ROOT);
                if (!FORMAL_IDENTITY_CHANNELS.contains(channel)) {
                    continue;
                }
                aggregated.compute(channel, (k, existing) -> {
                    if (existing == null) {
                        return new BoundChannelAggregate(channel, row.getBoundTime(), row.getLastLoginTime());
                    }
                    LocalDateTime earliestBound = earliestNonNull(existing.boundTime(), row.getBoundTime());
                    LocalDateTime latestLogin = latestNonNull(existing.lastLoginTime(), row.getLastLoginTime());
                    return new BoundChannelAggregate(channel, earliestBound, latestLogin);
                });
            }
        }
        int totalFormalCredentials = (StringUtils.hasText(member.getPhone()) ? 1 : 0) + aggregated.size();
        boolean unbindable = totalFormalCredentials >= 2;

        List<MemberBoundIdentityVO> result = new ArrayList<>(aggregated.size());
        for (BoundChannelAggregate item : aggregated.values()) {
            result.add(MemberBoundIdentityVO.builder()
                    .channelType(item.channelType())
                    .boundTime(item.boundTime())
                    .lastLoginTime(item.lastLoginTime())
                    .unbindable(unbindable)
                    .build());
        }
        return List.copyOf(result);
    }

    private void collectAppleRevokeTasks(
            Long fallbackTenantId,
            List<ExtMemberIdentity> identities,
            List<AppleRevokeTask> target
    ) {
        if (CollectionUtils.isEmpty(identities)) {
            return;
        }
        for (ExtMemberIdentity identity : identities) {
            if (identity == null
                    || !MemberCryptoSupport.CHANNEL_APPLE.equalsIgnoreCase(identity.getChannelType())
                    || !StringUtils.hasText(identity.getRevokeToken())
                    || !StringUtils.hasText(identity.getAppId())) {
                continue;
            }
            String logicalKey = resolveAppleLogicalKey(fallbackTenantId, identity.getAppId().trim());
            target.add(new AppleRevokeTask(logicalKey, identity.getRevokeToken().trim()));
        }
    }

    private String resolveAppleLogicalKey(Long fallbackTenantId, String appId) {
        // 平台共享 Apple 客户端归属租户为 0，须优先按 (APPLE, appId) 反查真实客户端归属租户拼出逻辑键
        ExtMemberClient client = TenantContextHolder.runWithoutTenant(() -> clientMapper.selectOne(
                Wrappers.<ExtMemberClient>lambdaQuery()
                        .eq(ExtMemberClient::getChannelType, MemberCryptoSupport.CHANNEL_APPLE)
                        .eq(ExtMemberClient::getAppId, appId)
                        .last("LIMIT 1")
        ));
        long ownerTenantId = client != null && client.getTenantId() != null
                ? client.getTenantId()
                : fallbackTenantId;
        return MemberCryptoSupport.buildSocialLogicalAppKey(ownerTenantId, MemberCryptoSupport.CHANNEL_APPLE, appId);
    }

    private static void kickoutAllAppSessionsQuietly(Long tenantId, Long memberId) {
        try {
            String compositeLoginId = LoginHelper.buildCompositeLoginId(
                    String.valueOf(tenantId),
                    String.valueOf(memberId)
            );
            LoginHelper.kickoutByLoginType(SolidConstants.APP_LOGIN_TYPE, compositeLoginId);
        } catch (RuntimeException ex) {
            log.warn("会员注销后全端强退异常（已忽略，不影响注销落库）: tenantId={}, memberId={}, errorType={}",
                    tenantId, memberId, ex.getClass().getSimpleName());
        }
    }

    private static void runAfterCommitOrNow(Runnable task) {
        if (TransactionSynchronizationManager.isActualTransactionActive()
                && TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    task.run();
                }
            });
            return;
        }
        task.run();
    }

    private static String normalizeFormalChannelOrThrow(String rawChannelType) {
        if (!StringUtils.hasText(rawChannelType)) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "不支持的渠道类型");
        }
        String normalized = rawChannelType.trim().toUpperCase(Locale.ROOT);
        if (!FORMAL_IDENTITY_CHANNELS.contains(normalized)) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "仅支持解绑 WECHAT_MP、WECHAT_APP 或 APPLE 渠道");
        }
        return normalized;
    }

    private static Long extractEpochSecond(SaTerminalInfo terminalInfo) {
        if (terminalInfo == null) {
            return null;
        }
        Object raw = terminalInfo.getExtra(TERMINAL_EXTRA_LOGIN_AT_EPOCH_SEC);
        if (raw instanceof Number number) {
            return number.longValue();
        }
        if (raw instanceof String text && StringUtils.hasText(text)) {
            try {
                return Long.parseLong(text.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static LocalDateTime earliestNonNull(LocalDateTime first, LocalDateTime second) {
        if (first == null) {
            return second;
        }
        if (second == null) {
            return first;
        }
        return first.isBefore(second) ? first : second;
    }

    private static LocalDateTime latestNonNull(LocalDateTime first, LocalDateTime second) {
        if (first == null) {
            return second;
        }
        if (second == null) {
            return first;
        }
        return first.isAfter(second) ? first : second;
    }

    private static String trimToNull(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private record BoundChannelAggregate(
            String channelType,
            LocalDateTime boundTime,
            LocalDateTime lastLoginTime
    ) {
    }

    private record AppleRevokeTask(String logicalKey, String revokeToken) {
    }

    private ExtMemberClient resolveClientForBindPhone(Long tenantId, Long memberId, String effectiveAppId) {
        if (StringUtils.hasText(effectiveAppId)) {
            MemberTenantRouteResolver.ResolvedRoute route =
                    routeResolver.resolve(effectiveAppId, String.valueOf(tenantId), true);
            return route.client();
        }
        // 1. 优先复用该会员最近登录过的 WECHAT_MP 身份对应启用态客户端
        ExtMemberIdentity latestIdentity = TenantContextHolder.runWithTenant(tenantId, () ->
                identityMapper.selectOne(
                        Wrappers.<ExtMemberIdentity>lambdaQuery()
                                .eq(ExtMemberIdentity::getTenantId, tenantId)
                                .eq(ExtMemberIdentity::getMemberId, memberId)
                                .eq(ExtMemberIdentity::getChannelType, MemberCryptoSupport.CHANNEL_WECHAT_MP)
                                .orderByDesc(ExtMemberIdentity::getLastLoginTime)
                                .orderByDesc(ExtMemberIdentity::getBoundTime)
                                .last("LIMIT 1")
                ));
        if (latestIdentity != null && StringUtils.hasText(latestIdentity.getAppId())) {
            ExtMemberClient matched = findActiveClientByAppId(latestIdentity.getAppId());
            if (matched != null) {
                return matched;
            }
        }
        // 2. 其次取当前租户默认或首个启用态 WECHAT_MP 客户端
        ExtMemberClient tenantClient = TenantContextHolder.runWithoutTenant(() -> clientMapper.selectOne(
                Wrappers.<ExtMemberClient>lambdaQuery()
                        .eq(ExtMemberClient::getTenantId, tenantId)
                        .eq(ExtMemberClient::getChannelType, MemberCryptoSupport.CHANNEL_WECHAT_MP)
                        .eq(ExtMemberClient::getStatus, CommonStatusEnum.NORMAL.getCode())
                        .orderByDesc(ExtMemberClient::getIsDefault)
                        .orderByAsc(ExtMemberClient::getId)
                        .last("LIMIT 1")
        ));
        if (tenantClient != null) {
            return tenantClient;
        }
        // 3. 最后回落平台共享启用态 WECHAT_MP 客户端
        ExtMemberClient sharedClient = TenantContextHolder.runWithoutTenant(() -> clientMapper.selectOne(
                Wrappers.<ExtMemberClient>lambdaQuery()
                        .eq(ExtMemberClient::getTenantId, SolidConstants.PLATFORM_TENANT_ID)
                        .eq(ExtMemberClient::getChannelType, MemberCryptoSupport.CHANNEL_WECHAT_MP)
                        .eq(ExtMemberClient::getPlatformShared, 1)
                        .eq(ExtMemberClient::getStatus, CommonStatusEnum.NORMAL.getCode())
                        .orderByDesc(ExtMemberClient::getIsDefault)
                        .orderByAsc(ExtMemberClient::getId)
                        .last("LIMIT 1")
        ));
        if (sharedClient == null) {
            throw new BusinessException(ExtMemberResultCode.CLIENT_NOT_FOUND);
        }
        return sharedClient;
    }

    private ExtMemberClient findActiveClientByAppId(String appId) {
        return TenantContextHolder.runWithoutTenant(() -> clientMapper.selectOne(
                Wrappers.<ExtMemberClient>lambdaQuery()
                        .eq(ExtMemberClient::getChannelType, MemberCryptoSupport.CHANNEL_WECHAT_MP)
                        .eq(ExtMemberClient::getAppId, appId.trim())
                        .eq(ExtMemberClient::getStatus, CommonStatusEnum.NORMAL.getCode())
                        .last("LIMIT 1")
        ));
    }

    private ExtMemberUser requireActiveMember(Long tenantId, Long memberId) {
        ExtMemberUser member = userMapper.selectOne(
                Wrappers.<ExtMemberUser>lambdaQuery()
                        .eq(ExtMemberUser::getTenantId, tenantId)
                        .eq(ExtMemberUser::getId, memberId)
        );
        if (member == null) {
            throw new BusinessException(ExtMemberResultCode.MEMBER_NOT_FOUND);
        }
        if (!CommonStatusEnum.NORMAL.getCode().equals(member.getStatus())) {
            throw new BusinessException(ExtMemberResultCode.MEMBER_DISABLED);
        }
        return member;
    }

    private static String validateAndNormalizeAvatarUrl(Long tenantId, Long memberId, String rawUrl) {
        String trimmed = rawUrl.trim();
        if (trimmed.contains("..") || trimmed.contains("\\") || trimmed.chars().anyMatch(Character::isWhitespace)) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "头像地址仅允许本系统对象键或 HTTPS 直链");
        }
        if (trimmed.regionMatches(true, 0, HTTPS_PREFIX, 0, HTTPS_PREFIX.length())) {
            return trimmed;
        }
        if (MemberAvatarStorageHelper.isOwnAvatarKey(tenantId, memberId, trimmed)) {
            return trimmed;
        }
        throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "头像地址仅允许本系统对象键或 HTTPS 直链");
    }

    private MemberProfileVO toProfileVO(ExtMemberUser member) {
        String resolvedAvatar = avatarUrlResolver != null
                ? avatarUrlResolver.resolve(member.getAvatarUrl())
                : member.getAvatarUrl();
        return MemberProfileVO.builder()
                .memberId(member.getId())
                .memberNo(member.getMemberNo())
                .nickname(member.getNickname())
                .avatarUrl(resolvedAvatar)
                .gender(member.getGender())
                .phoneMasked(MemberCryptoSupport.maskPhone(member.getPhone()))
                .phoneBound(StringUtils.hasText(member.getPhone()))
                .registerChannel(member.getRegisterChannel())
                .createTime(member.getCreateTime())
                .build();
    }

    private <T> T executeInTenantTx(Long tenantId, java.util.function.Supplier<T> action) {
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            if (transactionTemplate == null) {
                return action.get();
            }
            return transactionTemplate.execute(status -> action.get());
        });
    }
}
