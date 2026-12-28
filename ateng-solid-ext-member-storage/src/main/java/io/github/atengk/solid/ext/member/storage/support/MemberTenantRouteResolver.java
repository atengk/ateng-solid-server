package io.github.atengk.solid.ext.member.storage.support;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.member.api.result.ExtMemberResultCode;
import io.github.atengk.solid.ext.member.storage.entity.ExtMemberClient;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberClientMapper;
import io.github.atengk.solid.system.api.dto.TenantAuthDTO;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * C 端多租户与四渠道终端应用（{@code X-Client-App-Id} / {@code X-Client-Channel} / {@code X-Mp-App-Id} / {@code X-Tenant-Id}）
 * 路由裁决真值表实现，同时承担凭据解析（严守独立品牌态禁回落平台共享）、租户套餐门禁复核与零依赖 {@code ext-mall} 弱探测。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@RequiredArgsConstructor
public class MemberTenantRouteResolver {

    /**
     * 当前扩展标识
     */
    public static final String EXTENSION_MEMBER = "member";

    /**
     * 下游商城扩展标识（仅弱探测，零编译依赖）
     */
    public static final String EXTENSION_MALL = "mall";

    private final ExtMemberClientMapper clientMapper;
    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;
    private final ObjectProvider<RemoteTenantService> remoteTenantServiceProvider;
    private final ObjectProvider<RemoteExtensionService> remoteExtensionServiceProvider;
    private final ObjectProvider<SolidExtensionDescriptor> extensionDescriptorsProvider;

    /**
     * 按历史微信小程序头执行路由真值表裁决（100% 向下兼容 {@code X-Mp-App-Id}）。
     *
     * @param mpAppId           请求携带的小程序 AppID（可空）
     * @param requestedTenantId 请求携带的目标租户ID文本（可空）
     * @param requireClient     是否强制要求命中启用态终端应用（如 {@code wx-mp/login} 场景）
     * @return 裁决上下文结果
     */
    public ResolvedRoute resolve(String mpAppId, String requestedTenantId, boolean requireClient) {
        return resolve(null, null, mpAppId, requestedTenantId, requireClient);
    }

    /**
     * 按多端通用请求头与历史小程序头归一化规则执行路由真值表裁决。
     * <p>
     * 若携带 {@code clientAppId}，渠道优先取归一化 {@code clientChannel}（缺省按 {@code MOBILE_APP}）；
     * 否则若携带 {@code mpAppId}，固定按 {@code WECHAT_MP} 解析。
     * </p>
     *
     * @param clientAppId       通用客户端标识头 {@code X-Client-App-Id}（可空）
     * @param clientChannel     通用客户端渠道头 {@code X-Client-Channel}（可空）
     * @param mpAppId           历史小程序标识头 {@code X-Mp-App-Id} 或参数（可空）
     * @param requestedTenantId 请求携带的目标租户ID文本（可空）
     * @param requireClient     是否强制要求命中启用态终端应用
     * @return 裁决上下文结果
     */
    public ResolvedRoute resolve(
            String clientAppId,
            String clientChannel,
            String mpAppId,
            String requestedTenantId,
            boolean requireClient
    ) {
        boolean multiTenantEnabled = isMultiTenantEnabled();
        String normalizedClientAppId = trimToNull(clientAppId);
        String normalizedMpAppId = trimToNull(mpAppId);
        String effectiveChannel;
        String effectiveAppId;
        if (normalizedClientAppId != null) {
            effectiveChannel = StringUtils.hasText(clientChannel)
                    ? MemberClientConfigSupport.normalizeAndValidateChannel(clientChannel)
                    : MemberCryptoSupport.CHANNEL_MOBILE_APP;
            effectiveAppId = normalizedClientAppId;
        } else if (normalizedMpAppId != null) {
            effectiveChannel = MemberCryptoSupport.CHANNEL_WECHAT_MP;
            effectiveAppId = normalizedMpAppId;
        } else {
            effectiveChannel = null;
            effectiveAppId = null;
        }
        Long parsedRequestedTenantId = parseOptionalTenantId(requestedTenantId);

        if (requireClient && effectiveAppId == null) {
            throw new BusinessException(ExtMemberResultCode.CLIENT_NOT_FOUND);
        }

        // 1. 单租户模式：强制锁定平台租户 0，非 0 请求一律抛出 101005
        if (!multiTenantEnabled) {
            if (parsedRequestedTenantId != null && !Objects.equals(parsedRequestedTenantId, SolidConstants.PLATFORM_TENANT_ID)) {
                throw new BusinessException(SolidConstants.TENANT_UNAVAILABLE_CODE, SolidConstants.TENANT_UNAVAILABLE_MSG);
            }
            ExtMemberClient client = effectiveAppId != null ? requireActiveClient(effectiveChannel, effectiveAppId) : null;
            if (client != null && !Objects.equals(client.getTenantId(), SolidConstants.PLATFORM_TENANT_ID)) {
                throw new BusinessException(ExtMemberResultCode.CLIENT_TENANT_MISMATCH);
            }
            String clientMode = resolveClientMode(client);
            return new ResolvedRoute(
                    false,
                    SolidConstants.PLATFORM_TENANT_ID,
                    resolveTenantName(SolidConstants.PLATFORM_TENANT_ID),
                    client,
                    clientMode
            );
        }

        // 2. 多租户模式且携带终端标识：Fail-Closed 查库，绝不静默回落 0
        if (effectiveAppId != null) {
            ExtMemberClient client = requireActiveClient(effectiveChannel, effectiveAppId);
            boolean platformAggregated = Objects.equals(client.getTenantId(), SolidConstants.PLATFORM_TENANT_ID)
                    && Integer.valueOf(1).equals(client.getPlatformShared());
            long effectiveTenantId;
            if (platformAggregated) {
                effectiveTenantId = parsedRequestedTenantId != null
                        ? parsedRequestedTenantId
                        : SolidConstants.PLATFORM_TENANT_ID;
            } else {
                if (parsedRequestedTenantId != null && !Objects.equals(parsedRequestedTenantId, client.getTenantId())) {
                    throw new BusinessException(ExtMemberResultCode.CLIENT_TENANT_MISMATCH);
                }
                effectiveTenantId = client.getTenantId();
            }
            assertTenantAvailableAndGranted(effectiveTenantId);
            return new ResolvedRoute(
                    true,
                    effectiveTenantId,
                    resolveTenantName(effectiveTenantId),
                    client,
                    platformAggregated ? MemberCryptoSupport.CLIENT_MODE_PLATFORM_AGGREGATED : MemberCryptoSupport.CLIENT_MODE_STANDALONE
            );
        }

        // 3. 多租户模式且未携带客户端标识（如 H5 场景）
        long effectiveTenantId = parsedRequestedTenantId != null
                ? parsedRequestedTenantId
                : SolidConstants.PLATFORM_TENANT_ID;
        assertTenantAvailableAndGranted(effectiveTenantId);
        return new ResolvedRoute(true, effectiveTenantId, resolveTenantName(effectiveTenantId), null, null);
    }

    /**
     * 解析 {@code WECHAT_APP} / {@code APPLE} 等第三方登录/绑定凭据客户端（未命中返回 {@code null}）。
     * <p>
     * 独立品牌态（{@code STANDALONE}）严禁显式引用或隐式回落平台租户 {@code 0} 的共享凭据；
     * 非独立态在当前租户无私有凭据时方允许回落平台租户 {@code 0} 的 {@code platform_shared = 1} 启用默认记录。
     * </p>
     *
     * @param route         当前请求路由裁决上下文
     * @param channelType   目标凭据渠道类型
     * @param explicitAppId 请求体显式指定的渠道 AppID（可空）
     * @return 命中的启用态客户端；未配置时返回 {@code null}
     */
    public ExtMemberClient findActiveCredentialClient(
            ResolvedRoute route,
            String channelType,
            String explicitAppId
    ) {
        if (route == null || !StringUtils.hasText(channelType)) {
            return null;
        }
        String normalizedChannel = channelType.trim().toUpperCase(Locale.ROOT);
        boolean standalone = MemberCryptoSupport.CLIENT_MODE_STANDALONE.equals(route.clientMode());
        long effectiveTenantId = route.effectiveTenantId();

        String targetAppId = trimToNull(explicitAppId);
        if (targetAppId == null
                && route.client() != null
                && normalizedChannel.equals(route.client().getChannelType())) {
            targetAppId = trimToNull(route.client().getAppId());
        }

        // 1. 显式指定渠道 appId 时 Fail-Closed 精确校验归属边界
        if (targetAppId != null) {
            ExtMemberClient client = requireActiveClient(normalizedChannel, targetAppId);
            boolean ownedByTenant = Objects.equals(client.getTenantId(), effectiveTenantId);
            boolean platformSharedClient = Objects.equals(client.getTenantId(), SolidConstants.PLATFORM_TENANT_ID)
                    && Integer.valueOf(1).equals(client.getPlatformShared());
            if (!ownedByTenant && (standalone || !platformSharedClient)) {
                throw new BusinessException(ExtMemberResultCode.CLIENT_TENANT_MISMATCH);
            }
            return client;
        }

        // 2. 未显式指定时先查目标租户启用默认项（再退最新启用项）
        ExtMemberClient tenantClient = TenantContextHolder.runWithoutTenant(() -> clientMapper.selectOne(
                Wrappers.<ExtMemberClient>lambdaQuery()
                        .eq(ExtMemberClient::getTenantId, effectiveTenantId)
                        .eq(ExtMemberClient::getChannelType, normalizedChannel)
                        .eq(ExtMemberClient::getStatus, CommonStatusEnum.NORMAL.getCode())
                        .orderByDesc(ExtMemberClient::getIsDefault)
                        .orderByDesc(ExtMemberClient::getUpdateTime)
                        .orderByDesc(ExtMemberClient::getId)
                        .last("LIMIT 1")
        ));
        if (tenantClient != null || standalone || effectiveTenantId == SolidConstants.PLATFORM_TENANT_ID) {
            return tenantClient;
        }

        // 3. 仅非 STANDALONE 聚合态允许回落平台租户 0 的共享凭据
        return TenantContextHolder.runWithoutTenant(() -> clientMapper.selectOne(
                Wrappers.<ExtMemberClient>lambdaQuery()
                        .eq(ExtMemberClient::getTenantId, SolidConstants.PLATFORM_TENANT_ID)
                        .eq(ExtMemberClient::getChannelType, normalizedChannel)
                        .eq(ExtMemberClient::getPlatformShared, 1)
                        .eq(ExtMemberClient::getStatus, CommonStatusEnum.NORMAL.getCode())
                        .orderByDesc(ExtMemberClient::getIsDefault)
                        .orderByDesc(ExtMemberClient::getUpdateTime)
                        .orderByDesc(ExtMemberClient::getId)
                        .last("LIMIT 1")
        ));
    }

    /**
     * 强制要求解析到启用态的 {@code WECHAT_APP} / {@code APPLE} 凭据客户端，未命中直接抛 {@code 127005}。
     *
     * @param route         当前请求路由裁决上下文
     * @param channelType   目标凭据渠道类型
     * @param explicitAppId 请求体显式指定的渠道 AppID（可空）
     * @return 启用态凭据客户端
     */
    public ExtMemberClient requireActiveCredentialClient(
            ResolvedRoute route,
            String channelType,
            String explicitAppId
    ) {
        ExtMemberClient client = findActiveCredentialClient(route, channelType, explicitAppId);
        if (client == null) {
            throw new BusinessException(ExtMemberResultCode.CLIENT_NOT_FOUND);
        }
        return client;
    }

    /**
     * 探测目标租户是否启用且获授 {@code mall} 扩展（零编译依赖 {@code ext-mall}）。
     *
     * @param effectiveTenantId 最终有效租户ID
     * @return 可用返回 {@code true}
     */
    public boolean resolveMallEnabled(Long effectiveTenantId) {
        boolean mallDescriptorPresent = extensionDescriptorsProvider != null
                && extensionDescriptorsProvider.stream()
                .anyMatch(d -> d != null && EXTENSION_MALL.equals(d.getExtensionId()));
        if (!mallDescriptorPresent) {
            return false;
        }
        if (!isMultiTenantEnabled() || Objects.equals(effectiveTenantId, SolidConstants.PLATFORM_TENANT_ID)) {
            return true;
        }
        RemoteExtensionService extensionService = remoteExtensionServiceProvider != null
                ? remoteExtensionServiceProvider.getIfAvailable()
                : null;
        if (extensionService == null) {
            return false;
        }
        List<String> granted = extensionService.resolveTenantGrantedExtensions(effectiveTenantId, List.of(EXTENSION_MALL));
        return !CollectionUtils.isEmpty(granted) && granted.contains(EXTENSION_MALL);
    }

    /**
     * 当前是否开启多租户模式。
     *
     * @return 开启返回 {@code true}
     */
    public boolean isMultiTenantEnabled() {
        SolidTenantProperties tenantProps = tenantPropertiesProvider != null ? tenantPropertiesProvider.getIfAvailable() : null;
        return tenantProps != null && tenantProps.isEnabled();
    }

    private ExtMemberClient requireActiveClient(String channelType, String appId) {
        ExtMemberClient client = TenantContextHolder.runWithoutTenant(() -> clientMapper.selectOne(
                Wrappers.<ExtMemberClient>lambdaQuery()
                        .eq(ExtMemberClient::getChannelType, channelType)
                        .eq(ExtMemberClient::getAppId, appId)
                        .last("LIMIT 1")
        ));
        if (client == null) {
            throw new BusinessException(ExtMemberResultCode.CLIENT_NOT_FOUND);
        }
        if (!CommonStatusEnum.NORMAL.getCode().equals(client.getStatus())) {
            throw new BusinessException(ExtMemberResultCode.CLIENT_DISABLED);
        }
        return client;
    }

    private static String trimToNull(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private void assertTenantAvailableAndGranted(Long effectiveTenantId) {
        RemoteTenantService tenantService = remoteTenantServiceProvider != null
                ? remoteTenantServiceProvider.getIfAvailable()
                : null;
        if (tenantService != null && !tenantService.isTenantAvailable(effectiveTenantId)) {
            throw new BusinessException(SolidConstants.TENANT_UNAVAILABLE_CODE, SolidConstants.TENANT_UNAVAILABLE_MSG);
        }
        if (!Objects.equals(effectiveTenantId, SolidConstants.PLATFORM_TENANT_ID)) {
            RemoteExtensionService extensionService = remoteExtensionServiceProvider != null
                    ? remoteExtensionServiceProvider.getIfAvailable()
                    : null;
            if (extensionService == null) {
                throw new BusinessException(ExtMemberResultCode.EXTENSION_NOT_GRANTED);
            }
            List<String> granted = extensionService.resolveTenantGrantedExtensions(
                    effectiveTenantId, List.of(EXTENSION_MEMBER));
            if (CollectionUtils.isEmpty(granted) || !granted.contains(EXTENSION_MEMBER)) {
                throw new BusinessException(ExtMemberResultCode.EXTENSION_NOT_GRANTED);
            }
        }
    }

    private String resolveTenantName(Long tenantId) {
        RemoteTenantService tenantService = remoteTenantServiceProvider != null
                ? remoteTenantServiceProvider.getIfAvailable()
                : null;
        if (tenantService == null) {
            return "";
        }
        TenantAuthDTO dto = tenantService.getTenantById(tenantId);
        return dto != null && StringUtils.hasText(dto.getTenantName()) ? dto.getTenantName() : "";
    }

    private static Long parseOptionalTenantId(String requestedTenantId) {
        if (!StringUtils.hasText(requestedTenantId)) {
            return null;
        }
        try {
            long parsed = Long.parseLong(requestedTenantId.trim());
            if (parsed < 0) {
                throw new BusinessException(SolidConstants.TENANT_UNAVAILABLE_CODE, SolidConstants.TENANT_UNAVAILABLE_MSG);
            }
            return parsed;
        } catch (NumberFormatException ex) {
            throw new BusinessException(SolidConstants.TENANT_UNAVAILABLE_CODE, SolidConstants.TENANT_UNAVAILABLE_MSG);
        }
    }

    private static String resolveClientMode(ExtMemberClient client) {
        if (client == null) {
            return null;
        }
        boolean platformAggregated = Objects.equals(client.getTenantId(), SolidConstants.PLATFORM_TENANT_ID)
                && Integer.valueOf(1).equals(client.getPlatformShared());
        return platformAggregated
                ? MemberCryptoSupport.CLIENT_MODE_PLATFORM_AGGREGATED
                : MemberCryptoSupport.CLIENT_MODE_STANDALONE;
    }

    /**
     * 路由真值表裁决结果。
     *
     * @param tenantEnabled     当前是否开启多租户
     * @param effectiveTenantId 最终有效租户ID
     * @param tenantName        有效租户显示名称
     * @param client            命中的终端应用实体（无 appId 时为空）
     * @param clientMode        客户端运行模式（{@code STANDALONE} / {@code PLATFORM_AGGREGATED} / 空）
     */
    public record ResolvedRoute(
            boolean tenantEnabled,
            Long effectiveTenantId,
            String tenantName,
            ExtMemberClient client,
            String clientMode
    ) {
    }
}
