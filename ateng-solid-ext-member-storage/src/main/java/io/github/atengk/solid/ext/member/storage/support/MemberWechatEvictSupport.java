package io.github.atengk.solid.ext.member.storage.support;

import io.github.atengk.boot.wechat.mp.template.WechatMpTemplate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

/**
 * 终端应用配置变更后的事务提交后热驱逐协调器，自动清空 {@code stable_token} 并广播全集群节点失效。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Slf4j
@RequiredArgsConstructor
public class MemberWechatEvictSupport {

    private final ObjectProvider<WechatMpTemplate> wechatMpTemplateProvider;

    /**
     * 在当前 Spring 事务提交后（无活跃事务则立即）触发 {@link WechatMpTemplate#evictConfig(String, boolean)} 清空令牌并广播。
     *
     * @param tenantId 归属租户主键
     * @param appId    微信小程序 AppID
     */
    public void evictAfterCommit(Long tenantId, String appId) {
        if (tenantId == null || !StringUtils.hasText(appId)) {
            return;
        }
        String logicalKey = MemberCryptoSupport.buildLogicalAppKey(tenantId, appId);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    evictNow(logicalKey);
                }
            });
            return;
        }
        evictNow(logicalKey);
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
