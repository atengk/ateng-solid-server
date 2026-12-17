package io.github.atengk.solid.ext.pay.support;

import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.boot.pay.core.merchant.NamedMerchantRegistry;
import io.github.atengk.solid.common.spi.pay.PayChannelType;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 支付商户配置与 {@code notifyToken} 路由缓存协调器（支持 Redis Pub/Sub 集群热驱逐与本机回环过滤）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Slf4j
public class ExtPayMerchantCacheCoordinator {

    /**
     * Redis Pub/Sub 集群热驱逐频道名称
     */
    public static final String MERCHANT_EVICT_TOPIC = "solid:ext:pay:merchant:evict";

    private final ObjectProvider<NamedMerchantRegistry> merchantRegistryProvider;
    private final ObjectProvider<StringRedisTemplate> redisTemplateProvider;
    private final String instanceId = UUID.randomUUID().toString();
    private final ConcurrentHashMap<String, String> notifyTokenRouteCache = new ConcurrentHashMap<>();

    public ExtPayMerchantCacheCoordinator(
            ObjectProvider<NamedMerchantRegistry> merchantRegistryProvider,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider
    ) {
        this.merchantRegistryProvider = merchantRegistryProvider;
        this.redisTemplateProvider = redisTemplateProvider;
    }

    /**
     * 登记本地 {@code notifyToken -> logicalKey} 路由缓存（仅供后续回调快速定位与驱逐测试使用）。
     *
     * @param notifyToken 24 位回调防伪令牌
     * @param logicalKey  逻辑商户键
     */
    public void putNotifyTokenRoute(String notifyToken, String logicalKey) {
        if (StringUtils.hasText(notifyToken) && StringUtils.hasText(logicalKey)) {
            notifyTokenRouteCache.put(notifyToken.trim(), logicalKey.trim());
        }
    }

    /**
     * 查询本地缓存的 {@code notifyToken -> logicalKey} 映射。
     *
     * @param notifyToken 24 位回调防伪令牌
     * @return 逻辑商户键；未命中返回 {@code null}
     */
    public String getNotifyTokenRoute(String notifyToken) {
        if (!StringUtils.hasText(notifyToken)) {
            return null;
        }
        return notifyTokenRouteCache.get(notifyToken.trim());
    }

    /**
     * 在事务提交后（无活跃事务则立即）执行本地缓存驱逐并广播 Redis Pub/Sub 驱逐消息。
     *
     * @param tenantId       所属租户主键
     * @param merchantCode   商户编码
     * @param channelType    支付渠道类型
     * @param oldNotifyToken 旧的回调防伪令牌（可空）
     */
    public void evictAfterCommit(Long tenantId, String merchantCode, String channelType, String oldNotifyToken) {
        if (tenantId == null || !StringUtils.hasText(merchantCode)) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    evictLocalAndBroadcast(tenantId, merchantCode, channelType, oldNotifyToken);
                }
            });
            return;
        }
        evictLocalAndBroadcast(tenantId, merchantCode, channelType, oldNotifyToken);
    }

    /**
     * 立即驱逐本节点底座注册表与本地令牌缓存，并向集群广播 Pub/Sub 失效通知。
     *
     * @param tenantId       所属租户主键
     * @param merchantCode   商户编码
     * @param channelType    支付渠道类型
     * @param oldNotifyToken 旧的回调防伪令牌（可空）
     */
    public void evictLocalAndBroadcast(Long tenantId, String merchantCode, String channelType, String oldNotifyToken) {
        evictLocalOnly(tenantId, merchantCode, channelType, oldNotifyToken);
        StringRedisTemplate redisTemplate = redisTemplateProvider != null
                ? redisTemplateProvider.getIfAvailable()
                : null;
        if (redisTemplate == null) {
            return;
        }
        try {
            MerchantEvictMessage message = new MerchantEvictMessage(
                    instanceId, tenantId, merchantCode, channelType, oldNotifyToken);
            redisTemplate.convertAndSend(MERCHANT_EVICT_TOPIC, JsonUtil.toJsonString(message));
        } catch (Exception ex) {
            log.warn("广播支付商户热驱逐消息失败: tenantId={}, merchantCode={}, error={}",
                    tenantId, merchantCode, ex.getMessage());
        }
    }

    /**
     * 处理来自 Redis Pub/Sub 的跨节点驱逐消息（跳过本实例自身回环消息）。
     *
     * @param rawJson Pub/Sub JSON 消息体
     */
    public void handleEvictMessage(String rawJson) {
        if (!StringUtils.hasText(rawJson)) {
            return;
        }
        try {
            MerchantEvictMessage msg = JsonUtil.parseObject(rawJson, MerchantEvictMessage.class);
            if (msg == null || instanceId.equals(msg.instanceId())) {
                return;
            }
            evictLocalOnly(msg.tenantId(), msg.merchantCode(), msg.channelType(), msg.oldNotifyToken());
        } catch (Exception ex) {
            log.warn("解析支付商户热驱逐消息失败: payload={}, error={}", rawJson, ex.getMessage());
        }
    }

    String getInstanceId() {
        return instanceId;
    }

    private void evictLocalOnly(Long tenantId, String merchantCode, String channelType, String oldNotifyToken) {
        if (StringUtils.hasText(oldNotifyToken)) {
            notifyTokenRouteCache.remove(oldNotifyToken.trim());
        }
        if (tenantId == null || !StringUtils.hasText(merchantCode)) {
            return;
        }
        String logicalKey = PayLogicalKeySupport.buildLogicalKey(tenantId, merchantCode);
        notifyTokenRouteCache.entrySet().removeIf(entry -> logicalKey.equals(entry.getValue()));

        NamedMerchantRegistry registry = merchantRegistryProvider != null
                ? merchantRegistryProvider.getIfAvailable()
                : null;
        if (registry == null) {
            return;
        }
        if (PayChannelType.WECHAT_PAY.name().equals(channelType)) {
            registry.evictWechatMerchant(logicalKey);
        } else if (PayChannelType.ALIPAY.name().equals(channelType)) {
            registry.evictAlipayApp(logicalKey);
        }
    }

    /**
     * 跨节点支付商户热驱逐消息载荷。
     *
     * @param instanceId     发送节点实例唯一标识（用于过滤自身回环）
     * @param tenantId       所属租户主键
     * @param merchantCode   租户内商户编码
     * @param channelType    支付渠道类型
     * @param oldNotifyToken 旧的回调防伪令牌（可空）
     */
    public record MerchantEvictMessage(
            String instanceId,
            Long tenantId,
            String merchantCode,
            String channelType,
            String oldNotifyToken
    ) {
    }
}
