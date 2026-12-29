package io.github.atengk.solid.ext.member.storage.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.boot.wechat.mp.enums.WechatMpEnvVersion;
import io.github.atengk.boot.wechat.mp.exception.WechatMpException;
import io.github.atengk.boot.wechat.mp.model.WechatMpQrCodeRequest;
import io.github.atengk.boot.wechat.mp.model.WechatMpQrCodeResult;
import io.github.atengk.boot.wechat.mp.template.WechatMpTemplate;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.ext.member.api.result.ExtMemberResultCode;
import io.github.atengk.solid.ext.member.storage.entity.ExtMemberClient;
import io.github.atengk.solid.ext.member.storage.entity.ExtMemberIdentity;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberClientMapper;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberIdentityMapper;
import io.github.atengk.solid.ext.member.storage.model.MemberClientPublicConfig;
import io.github.atengk.solid.ext.member.storage.request.MemberClientCreateRequest;
import io.github.atengk.solid.ext.member.storage.request.MemberClientPageQuery;
import io.github.atengk.solid.ext.member.storage.request.MemberClientQrCodeRequest;
import io.github.atengk.solid.ext.member.storage.request.MemberClientUpdateRequest;
import io.github.atengk.solid.ext.member.storage.request.MemberStatusUpdateRequest;
import io.github.atengk.solid.ext.member.storage.support.MemberClientConfigSupport;
import io.github.atengk.solid.ext.member.storage.support.MemberCryptoSupport;
import io.github.atengk.solid.ext.member.storage.support.MemberWechatEvictSupport;
import io.github.atengk.solid.ext.member.storage.support.MemberWechatExceptionTranslator;
import io.github.atengk.solid.ext.member.storage.vo.MemberClientProbeVO;
import io.github.atengk.solid.ext.member.storage.vo.MemberClientVO;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * 后台 C 端终端应用配置治理服务（仅返回不可逆掩码、锁定渠道与 AppID 不可变、支持互斥设默认、探活与实时小程序码流）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@RequiredArgsConstructor
public class MemberClientAdminService {

    private final ExtMemberClientMapper clientMapper;
    private final ExtMemberIdentityMapper identityMapper;
    private final MemberWechatEvictSupport evictSupport;
    private final ObjectProvider<WechatMpTemplate> wechatMpTemplateProvider;
    private final TransactionTemplate transactionTemplate;

    /**
     * 分页查询当前租户终端应用列表（仅返回 {@code secretMasked}）。
     *
     * @param query 分页与筛选参数
     * @return 分页结果
     */
    public PageResult<MemberClientVO> pageClients(MemberClientPageQuery query) {
        long tenantId = currentTenantId();
        LambdaQueryWrapper<ExtMemberClient> wrapper = Wrappers.<ExtMemberClient>lambdaQuery()
                .eq(ExtMemberClient::getTenantId, tenantId)
                .orderByDesc(ExtMemberClient::getIsDefault)
                .orderByDesc(ExtMemberClient::getUpdateTime);
        if (query != null) {
            if (StringUtils.hasText(query.getClientName())) {
                wrapper.like(ExtMemberClient::getClientName, query.getClientName().trim());
            }
            if (StringUtils.hasText(query.getAppId())) {
                wrapper.like(ExtMemberClient::getAppId, query.getAppId().trim());
            }
            if (StringUtils.hasText(query.getChannelType())) {
                wrapper.eq(ExtMemberClient::getChannelType, query.getChannelType().trim().toUpperCase(Locale.ROOT));
            }
            if (query.getStatus() != null) {
                wrapper.eq(ExtMemberClient::getStatus, query.getStatus());
            }
        }
        long pageNum = query != null ? query.safeCurrent() : 1L;
        long pageSize = query != null ? query.safeSize() : 10L;
        Page<ExtMemberClient> page = TenantContextHolder.runWithTenant(
                tenantId,
                () -> clientMapper.selectPage(new Page<>(pageNum, pageSize), wrapper)
        );
        List<MemberClientVO> records = CollectionUtils.isEmpty(page.getRecords())
                ? Collections.emptyList()
                : page.getRecords().stream().map(MemberClientAdminService::toVO).toList();
        return PageResult.of(records, page.getTotal(), pageNum, pageSize);
    }

    /**
     * 查询指定终端应用详情（不含密文与明文密钥）。
     *
     * @param id 应用主键
     * @return 应用视图
     */
    public MemberClientVO getClientDetail(Long id) {
        return toVO(requireClient(currentTenantId(), id));
    }

    /**
     * 新增终端应用配置。
     *
     * @param request 新增参数
     * @return 创建后脱敏视图
     */
    public MemberClientVO createClient(MemberClientCreateRequest request) {
        long tenantId = currentTenantId();
        String channelType = MemberClientConfigSupport.normalizeAndValidateChannel(request.getChannelType());
        String appId = request.getAppId().trim();
        int platformShared = normalizeBinaryFlag(request.getPlatformShared());
        assertPlatformSharedAllowed(tenantId, platformShared);
        int isDefault = normalizeBinaryFlag(request.getIsDefault());
        int status = request.getStatus() != null ? request.getStatus() : CommonStatusEnum.NORMAL.getCode();
        MemberClientConfigSupport.ResolvedClientConfig resolvedConfig =
                MemberClientConfigSupport.resolveForCreate(channelType, request);

        assertGlobalAppIdUnique(channelType, appId, null);

        ExtMemberClient saved = executeInTenantTx(tenantId, () -> {
            if (isDefault == 1) {
                clearDefaultInTenant(tenantId, channelType, null);
            }
            ExtMemberClient entity = new ExtMemberClient();
            entity.setTenantId(tenantId);
            entity.setChannelType(channelType);
            entity.setClientName(request.getClientName().trim());
            entity.setAppId(appId);
            entity.setPublicConfigJson(resolvedConfig.publicConfigJson());
            entity.setSecretConfigJson(resolvedConfig.secretConfigJson());
            entity.setSecretMasked(resolvedConfig.secretMasked());
            entity.setPlatformShared(platformShared);
            entity.setIsDefault(isDefault);
            entity.setStatus(status);
            entity.setRemark(trimToNull(request.getRemark()));
            clientMapper.insert(entity);
            evictSupport.evictAfterCommit(tenantId, channelType, appId);
            return entity;
        });
        return toVO(saved);
    }

    /**
     * 编辑终端应用配置（锁定 {@code channelType} 与 {@code appId} 不可变；{@code appSecret} 留空不覆盖旧密文）。
     *
     * @param id      应用主键
     * @param request 编辑参数
     * @return 更新后脱敏视图
     */
    public MemberClientVO updateClient(Long id, MemberClientUpdateRequest request) {
        long tenantId = currentTenantId();
        ExtMemberClient existing = requireClient(tenantId, id);
        if (StringUtils.hasText(request.getChannelType())
                && !existing.getChannelType().equalsIgnoreCase(request.getChannelType().trim())) {
            throw new BusinessException(ExtMemberResultCode.CLIENT_CONFIG_INVALID, "渠道类型创建后不允许修改");
        }
        if (StringUtils.hasText(request.getAppId())
                && !existing.getAppId().equals(request.getAppId().trim())) {
            throw new BusinessException(ExtMemberResultCode.CLIENT_CONFIG_INVALID, "AppID 创建后不允许修改");
        }
        int platformShared = request.getPlatformShared() != null
                ? normalizeBinaryFlag(request.getPlatformShared())
                : existing.getPlatformShared();
        assertPlatformSharedAllowed(tenantId, platformShared);
        int isDefault = request.getIsDefault() != null
                ? normalizeBinaryFlag(request.getIsDefault())
                : existing.getIsDefault();
        MemberClientConfigSupport.ResolvedClientConfig resolvedConfig =
                MemberClientConfigSupport.resolveForUpdate(existing, request);

        executeInTenantTx(tenantId, () -> {
            if (isDefault == 1) {
                clearDefaultInTenant(tenantId, existing.getChannelType(), existing.getId());
            }
            existing.setClientName(request.getClientName().trim());
            existing.setPublicConfigJson(resolvedConfig.publicConfigJson());
            existing.setSecretConfigJson(resolvedConfig.secretConfigJson());
            existing.setSecretMasked(resolvedConfig.secretMasked());
            existing.setPlatformShared(platformShared);
            existing.setIsDefault(isDefault);
            existing.setRemark(trimToNull(request.getRemark()));
            clientMapper.updateById(existing);
            evictSupport.evictAfterCommit(tenantId, existing.getChannelType(), existing.getAppId());
            return null;
        });
        return getClientDetail(id);
    }

    /**
     * 逻辑删除终端应用（存在任意 {@code ext_member_identity} 绑定时抛 {@code 127010} 拒绝删除）。
     *
     * @param id 应用主键
     */
    public void deleteClient(Long id) {
        long tenantId = currentTenantId();
        ExtMemberClient existing = requireClient(tenantId, id);
        Long boundCount = TenantContextHolder.runWithoutTenant(() -> identityMapper.selectCount(
                Wrappers.<ExtMemberIdentity>lambdaQuery()
                        .eq(ExtMemberIdentity::getChannelType, existing.getChannelType())
                        .eq(ExtMemberIdentity::getAppId, existing.getAppId())
        ));
        if (boundCount != null && boundCount > 0) {
            throw new BusinessException(ExtMemberResultCode.CLIENT_HAS_IDENTITIES);
        }
        executeInTenantTx(tenantId, () -> {
            clientMapper.deleteById(existing.getId());
            evictSupport.evictAfterCommit(tenantId, existing.getChannelType(), existing.getAppId());
            return null;
        });
    }

    /**
     * 切换终端应用启停状态并在提交后广播集群热驱逐。
     *
     * @param id      应用主键
     * @param request 状态参数
     * @return 更新后视图
     */
    public MemberClientVO updateClientStatus(Long id, MemberStatusUpdateRequest request) {
        long tenantId = currentTenantId();
        ExtMemberClient existing = requireClient(tenantId, id);
        LocalDateTime now = LocalDateTime.now();
        String operator = resolveCurrentAdminOperator();
        executeInTenantTx(tenantId, () -> {
            // 仅按条件更新状态与审计列，严禁传入空实体触发 FieldStrategy.ALWAYS 将 remark 误清空为 NULL
            var wrapper = Wrappers.<ExtMemberClient>lambdaUpdate()
                    .eq(ExtMemberClient::getTenantId, tenantId)
                    .eq(ExtMemberClient::getId, existing.getId())
                    .set(ExtMemberClient::getStatus, request.getStatus())
                    .set(ExtMemberClient::getUpdateTime, now);
            if (operator != null) {
                wrapper.set(ExtMemberClient::getUpdateBy, operator);
            }
            clientMapper.update(null, wrapper);
            evictSupport.evictAfterCommit(tenantId, existing.getChannelType(), existing.getAppId());
            return null;
        });
        return getClientDetail(id);
    }

    /**
     * 将指定应用设为当前租户同渠道默认应用（事务内互斥清空同渠道其余默认标记）。
     *
     * @param id 应用主键
     * @return 更新后视图
     */
    public MemberClientVO setDefaultClient(Long id) {
        long tenantId = currentTenantId();
        ExtMemberClient existing = requireClient(tenantId, id);
        LocalDateTime now = LocalDateTime.now();
        String operator = resolveCurrentAdminOperator();
        executeInTenantTx(tenantId, () -> {
            clearDefaultInTenant(tenantId, existing.getChannelType(), existing.getId());
            // 仅按条件更新默认标记与审计列，严禁传入空实体覆盖 remark
            var wrapper = Wrappers.<ExtMemberClient>lambdaUpdate()
                    .eq(ExtMemberClient::getTenantId, tenantId)
                    .eq(ExtMemberClient::getId, existing.getId())
                    .set(ExtMemberClient::getIsDefault, 1)
                    .set(ExtMemberClient::getUpdateTime, now);
            if (operator != null) {
                wrapper.set(ExtMemberClient::getUpdateBy, operator);
            }
            clientMapper.update(null, wrapper);
            evictSupport.evictAfterCommit(tenantId, existing.getChannelType(), existing.getAppId());
            return null;
        });
        return getClientDetail(id);
    }

    /**
     * 调用微信 {@code stable_token} 强制刷新执行连通性探活，返回脱敏耗时结果（绝不回传令牌）。
     *
     * @param id 应用主键
     * @return 探活结果
     */
    public MemberClientProbeVO probeClient(Long id) {
        long tenantId = currentTenantId();
        ExtMemberClient existing = requireClient(tenantId, id);
        assertWechatMpOnly(existing, "连通性探活仅支持 WECHAT_MP 微信小程序渠道");
        String logicalKey = MemberCryptoSupport.buildLogicalAppKey(existing.getTenantId(), existing.getAppId());
        WechatMpTemplate template = requireWechatTemplate();
        long startNanos = System.nanoTime();
        try {
            template.forceRefreshAccessToken(logicalKey);
            long latencyMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
            return MemberClientProbeVO.builder()
                    .success(true)
                    .latencyMs(latencyMs)
                    .message("连通性探活成功")
                    .build();
        } catch (BusinessException ex) {
            long latencyMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
            return MemberClientProbeVO.builder()
                    .success(false)
                    .latencyMs(latencyMs)
                    .message(MemberWechatExceptionTranslator.summarizeProbeError(ex))
                    .build();
        } catch (RuntimeException ex) {
            long latencyMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
            return MemberClientProbeVO.builder()
                    .success(false)
                    .latencyMs(latencyMs)
                    .message(ExtMemberResultCode.WECHAT_API_FAILED.getMsg())
                    .build();
        }
    }

    /**
     * 实时生成不落盘微信小程序码 PNG 字节数组。
     *
     * @param id      应用主键
     * @param request 小程序码参数
     * @return PNG 字节数组
     */
    public byte[] generateQrCode(Long id, MemberClientQrCodeRequest request) {
        long tenantId = currentTenantId();
        ExtMemberClient existing = requireClient(tenantId, id);
        assertWechatMpOnly(existing, "生成小程序码仅支持 WECHAT_MP 微信小程序渠道");
        String logicalKey = MemberCryptoSupport.buildLogicalAppKey(existing.getTenantId(), existing.getAppId());
        WechatMpTemplate template = requireWechatTemplate();

        WechatMpQrCodeRequest wxReq = WechatMpQrCodeRequest.of(request.getScene().trim());
        if (StringUtils.hasText(request.getPage())) {
            wxReq.setPage(request.getPage().trim());
        }
        if (StringUtils.hasText(request.getEnvVersion())) {
            wxReq.setEnvVersion(parseEnvVersion(request.getEnvVersion()));
        }
        if (request.getWidth() != null) {
            wxReq.setWidth(request.getWidth());
        }
        try {
            WechatMpQrCodeResult result = template.getUnlimitedQrCode(logicalKey, wxReq);
            if (result == null || result.getContent() == null || result.getContent().length == 0) {
                throw new BusinessException(ExtMemberResultCode.WECHAT_QRCODE_FAILED);
            }
            return result.getContent();
        } catch (WechatMpException ex) {
            throw MemberWechatExceptionTranslator.translate(ex);
        }
    }

    private void clearDefaultInTenant(long tenantId, String channelType, Long excludeId) {
        String operator = resolveCurrentAdminOperator();
        var wrapper = Wrappers.<ExtMemberClient>lambdaUpdate()
                .eq(ExtMemberClient::getTenantId, tenantId)
                .eq(ExtMemberClient::getChannelType, channelType)
                .eq(ExtMemberClient::getIsDefault, 1)
                .set(ExtMemberClient::getIsDefault, 0)
                .set(ExtMemberClient::getUpdateTime, LocalDateTime.now());
        if (excludeId != null) {
            wrapper.ne(ExtMemberClient::getId, excludeId);
        }
        if (operator != null) {
            wrapper.set(ExtMemberClient::getUpdateBy, operator);
        }
        // 传 null 实体避免 FieldStrategy.ALWAYS 将同渠道其余应用的 remark 误清空
        clientMapper.update(null, wrapper);
    }

    private void assertGlobalAppIdUnique(String channelType, String appId, Long excludeId) {
        Long count = TenantContextHolder.runWithoutTenant(() -> {
            var wrapper = Wrappers.<ExtMemberClient>lambdaQuery()
                    .eq(ExtMemberClient::getChannelType, channelType)
                    .eq(ExtMemberClient::getAppId, appId);
            if (excludeId != null) {
                wrapper.ne(ExtMemberClient::getId, excludeId);
            }
            return clientMapper.selectCount(wrapper);
        });
        if (count != null && count > 0) {
            throw new BusinessException(ExtMemberResultCode.CLIENT_APP_ID_DUPLICATE);
        }
    }

    private ExtMemberClient requireClient(long tenantId, Long id) {
        if (id == null) {
            throw new BusinessException(ExtMemberResultCode.CLIENT_NOT_FOUND);
        }
        ExtMemberClient client = TenantContextHolder.runWithTenant(tenantId, () -> clientMapper.selectOne(
                Wrappers.<ExtMemberClient>lambdaQuery()
                        .eq(ExtMemberClient::getTenantId, tenantId)
                        .eq(ExtMemberClient::getId, id)
        ));
        if (client == null) {
            throw new BusinessException(ExtMemberResultCode.CLIENT_NOT_FOUND);
        }
        return client;
    }

    private WechatMpTemplate requireWechatTemplate() {
        WechatMpTemplate template = wechatMpTemplateProvider != null ? wechatMpTemplateProvider.getIfAvailable() : null;
        if (template == null) {
            throw new BusinessException(ExtMemberResultCode.WECHAT_API_FAILED, "微信小程序客户端未装配");
        }
        return template;
    }

    private <T> T executeInTenantTx(long tenantId, java.util.function.Supplier<T> action) {
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            if (transactionTemplate == null) {
                return action.get();
            }
            return transactionTemplate.execute(status -> action.get());
        });
    }

    private static void assertPlatformSharedAllowed(long tenantId, int platformShared) {
        if (platformShared == 1 && !Objects.equals(tenantId, SolidConstants.PLATFORM_TENANT_ID)) {
            throw new BusinessException(ExtMemberResultCode.CLIENT_PLATFORM_SHARED_FORBIDDEN);
        }
    }

    private static void assertWechatMpOnly(ExtMemberClient client, String message) {
        if (!MemberCryptoSupport.CHANNEL_WECHAT_MP.equals(client.getChannelType())) {
            throw new BusinessException(ExtMemberResultCode.CLIENT_CONFIG_INVALID, message);
        }
    }

    private static WechatMpEnvVersion parseEnvVersion(String envVersion) {
        String lower = envVersion.trim().toLowerCase(Locale.ROOT);
        return switch (lower) {
            case "release" -> WechatMpEnvVersion.RELEASE;
            case "trial" -> WechatMpEnvVersion.TRIAL;
            case "develop" -> WechatMpEnvVersion.DEVELOP;
            default -> throw new BusinessException(ExtMemberResultCode.CLIENT_CONFIG_INVALID, "envVersion 仅支持 release/trial/develop");
        };
    }

    private static int normalizeBinaryFlag(Integer value) {
        return Integer.valueOf(1).equals(value) ? 1 : 0;
    }

    private static String trimToNull(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static long currentTenantId() {
        Long tenantId = TenantContextHolder.getTenantIdAsLong();
        return tenantId != null ? tenantId : SolidConstants.PLATFORM_TENANT_ID;
    }

    private static String resolveCurrentAdminOperator() {
        try {
            return trimToNull(LoginHelper.getUserId(SolidConstants.ADMIN_LOGIN_TYPE));
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static MemberClientVO toVO(ExtMemberClient entity) {
        MemberClientPublicConfig publicConfig = MemberClientConfigSupport.parsePublicConfig(entity.getPublicConfigJson());
        return MemberClientVO.builder()
                .id(entity.getId())
                .tenantId(entity.getTenantId())
                .channelType(entity.getChannelType())
                .clientName(entity.getClientName())
                .appId(entity.getAppId())
                .publicConfigJson(entity.getPublicConfigJson())
                .appleTeamId(trimToNull(publicConfig.getAppleTeamId()))
                .appleKeyId(trimToNull(publicConfig.getAppleKeyId()))
                .secretMasked(entity.getSecretMasked())
                .platformShared(entity.getPlatformShared())
                .isDefault(entity.getIsDefault())
                .status(entity.getStatus())
                .remark(entity.getRemark())
                .createTime(entity.getCreateTime())
                .updateTime(entity.getUpdateTime())
                .build();
    }
}
