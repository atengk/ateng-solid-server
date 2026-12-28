package io.github.atengk.solid.ext.member.storage.support;

import io.github.atengk.boot.social.factory.SocialAppFactory;
import io.github.atengk.boot.wechat.mp.template.WechatMpTemplate;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.util.Locale;

/**
 * 终端应用配置变更后的事务提交后热驱逐协调器：
 * 对 {@code WECHAT_MP} 清空 {@code stable_token} 并广播集群失效；
 * 对 {@code WECHAT_APP} / {@code APPLE} 对称注销 {@link SocialAppFactory} 中的专属 HTTP 客户端缓存。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Slf4j
public class MemberWechatEvictSupport {

    private final ObjectProvider<WechatMpTemplate> wechatMpTemplateProvider;
    private final ObjectProvider<SocialAppFactory> socialAppFactoryProvider;

    /**
     * 仅注入微信小程序模板的向下兼容构造器。
     *
     * @param wechatMpTemplateProvider 微信模板提供器
     */
    public MemberWechatEvictSupport(ObjectProvider<WechatMpTemplate> wechatMpTemplateProvider) {
        this(wechatMpTemplateProvider, null);
    }

    /**
     * 同时注入微信模板与共享社交工厂的完整构造器。
     *
     * @param wechatMpTemplateProvider 微信模板提供器
     * @param socialAppFactoryProvider 社交应用工厂提供器（可空）
     */
    public MemberWechatEvictSupport(
            ObjectProvider<WechatMpTemplate> wechatMpTemplateProvider,
            ObjectProvider<SocialAppFactory> socialAppFactoryProvider
    ) {
        this.wechatMpTemplateProvider = wechatMpTemplateProvider;
        this.socialAppFactoryProvider = socialAppFactoryProvider;
    }

    /**
     * 在当前 Spring 事务提交后（无活跃事务则立即）触发微信小程序 {@link WechatMpTemplate#evictConfig(String, boolean)} 清空令牌并广播。
     *
     * @param tenantId 归属租户主键
     * @param appId    微信小程序 AppID
     */
    public void evictAfterCommit(Long tenantId, String appId) {
        evictAfterCommit(tenantId, MemberCryptoSupport.CHANNEL_WECHAT_MP, appId);
    }

    /**
     * 按渠道类型在当前 Spring 事务提交后（无活跃事务则立即）驱逐对应缓存或 HTTP 客户端。
     *
     * @param tenantId    归属租户主键
     * @param channelType 渠道类型
     * @param appId       外部客户端 AppID
     */
    public void evictAfterCommit(Long tenantId, String channelType, String appId) {
        if (tenantId == null || !StringUtils.hasText(channelType) || !StringUtils.hasText(appId)) {
            return;
        }
        String normalizedChannel = channelType.trim().toUpperCase(Locale.ROOT);
        if (MemberCryptoSupport.CHANNEL_WECHAT_MP.equals(normalizedChannel)) {
            String logicalKey = MemberCryptoSupport.buildLogicalAppKey(tenantId, appId);
            runAfterCommit(() -> evictNow(logicalKey));
            return;
        }
        if (MemberCryptoSupport.SOCIAL_CLIENT_CHANNELS.contains(normalizedChannel)) {
            String socialLogicalKey = MemberCryptoSupport.buildSocialLogicalAppKey(tenantId, normalizedChannel, appId);
            runAfterCommit(() -> evictSocialClientNow(socialLogicalKey));
        }
    }

    private static void runAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
            return;
        }
        action.run();
    }

    /**
     * 立即执行社交终端专属 HTTP 客户端注销驱逐。
     *
     * @param socialLogicalKey 社交逻辑应用键
     */
    public void evictSocialClientNow(String socialLogicalKey) {
        SocialAppFactory factory = socialAppFactoryProvider != null ? socialAppFactoryProvider.getIfAvailable() : null;
        if (factory == null || !StringUtils.hasText(socialLogicalKey)) {
            return;
        }
        try {
            factory.unregisterAppRestClient(socialLogicalKey);
        } catch (RuntimeException ex) {
            log.warn("驱逐社交终端 HTTP 客户端缓存失败: appKey={}, error={}", socialLogicalKey, ex.getMessage());
        }
    }

    /**
     * 立即执行逻辑应用配置与 {@code stable_token} 热驱逐。
     *
     * @param logicalKey 逻辑应用键
     */
    public void evictNow(String logicalKey) {
        WechatMpTemplate template = wechatMpTemplateProvider != null ? wechatMpTemplateProvider.getIfAvailable() : null;
        if (template == null || !StringUtils.hasText(logicalKey)) {
            return;
        }
        try {
            template.evictConfig(logicalKey, true);
        } catch (RuntimeException ex) {
            log.warn("驱逐微信小程序动态配置缓存失败: appKey={}, error={}", logicalKey, ex.getMessage());
        }
    }
}
