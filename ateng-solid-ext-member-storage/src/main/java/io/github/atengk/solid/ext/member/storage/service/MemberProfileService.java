package io.github.atengk.solid.ext.member.storage.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.boot.wechat.mp.template.WechatMpTemplate;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.result.CommonBizResultCode;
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
import io.github.atengk.solid.ext.member.storage.request.MemberBindPhoneRequest;
import io.github.atengk.solid.ext.member.storage.request.MemberBindWxPhoneRequest;
import io.github.atengk.solid.ext.member.storage.request.MemberProfileUpdateRequest;
import io.github.atengk.solid.ext.member.storage.support.MemberAvatarStorageHelper;
import io.github.atengk.solid.ext.member.storage.support.MemberAvatarUrlResolver;
import io.github.atengk.solid.ext.member.storage.support.MemberCryptoSupport;
import io.github.atengk.solid.ext.member.storage.support.MemberTenantRouteResolver;
import io.github.atengk.solid.ext.member.storage.vo.MemberAvatarUploadVO;
import io.github.atengk.solid.ext.member.storage.vo.MemberProfileVO;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.util.Objects;

/**
 * C 端会员个人中心核心服务（零 {@code jakarta.servlet} 依赖）：
 * 承载个人资料读写、独立守卫头像上传与事务补偿、微信水印手机号绑定与短信验证码自助绑号（拒绝冲突合并）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@RequiredArgsConstructor
public class MemberProfileService {

    private static final String HTTPS_PREFIX = "https://";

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
