package io.github.atengk.solid.ext.message.support;

import io.github.atengk.boot.notification.template.NotificationOperations;
import io.github.atengk.solid.common.spi.message.MessageChannelType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

/**
 * 动态消息渠道变更事务提交后（{@code afterCommit}）全集群热驱逐发布器。
 * <p>
 * 严格使用逻辑命名空间 {@code extmsg:t{tenantId}:{channelCode}} 联动底座 {@code SmsChannelEvictEvent}、
 * {@code MailAccountEvictEvent} 与 {@link NotificationOperations#evictChannelCache(String)}，实现本地与
 * Redis Pub/Sub 集群缓存同步失效而不影响 {@code ext-auth-otp} 静态配置渠道。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-13
 */
public class MessageChannelEvictPublisher {

    private static final Logger log = LoggerFactory.getLogger(MessageChannelEvictPublisher.class);

    private final ObjectProvider<NotificationOperations> notificationOperationsProvider;
    private final ObjectProvider<SmsChannelClient> smsChannelClientProvider;
    private final ObjectProvider<MailChannelClient> mailChannelClientProvider;

    /**
     * 构造渠道变更集群热驱逐发布器。
     *
     * @param notificationOperationsProvider 协同通知门面提供器
     * @param smsChannelClientProvider       短信底座桥接客户端提供器
     * @param mailChannelClientProvider      邮件底座桥接客户端提供器
     */
    public MessageChannelEvictPublisher(
            ObjectProvider<NotificationOperations> notificationOperationsProvider,
            ObjectProvider<SmsChannelClient> smsChannelClientProvider,
            ObjectProvider<MailChannelClient> mailChannelClientProvider
    ) {
        this.notificationOperationsProvider = notificationOperationsProvider;
        this.smsChannelClientProvider = smsChannelClientProvider;
        this.mailChannelClientProvider = mailChannelClientProvider;
    }

    /**
     * 在当前事务提交后（若无活跃事务同步则立即）触发指定租户与编码对应渠道的集群缓存驱逐。
     *
     * @param tenantId    渠道所属租户主键
     * @param channelCode 渠道编码
     * @param channelType 通道类型
     */
    public void publishEvictAfterCommit(Long tenantId, String channelCode, MessageChannelType channelType) {
        if (!StringUtils.hasText(channelCode) || channelType == null) {
            return;
        }
        String logicalChannelName = MessageContextSupport.buildLogicalChannelName(tenantId, channelCode);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    doEvict(logicalChannelName, channelType);
                }
            });
        } else {
            doEvict(logicalChannelName, channelType);
        }
    }

    private void doEvict(String logicalChannelName, MessageChannelType channelType) {
        try {
            if (MessageContextSupport.isRobotChannel(channelType)) {
                NotificationOperations operations = notificationOperationsProvider.getIfAvailable();
                if (operations != null) {
                    operations.evictChannelCache(logicalChannelName);
                }
            } else if (channelType == MessageChannelType.SMS) {
                SmsChannelClient smsClient = smsChannelClientProvider.getIfAvailable();
                if (smsClient != null) {
                    smsClient.evictChannel(logicalChannelName);
                }
            } else if (channelType == MessageChannelType.EMAIL) {
                MailChannelClient mailClient = mailChannelClientProvider.getIfAvailable();
                if (mailClient != null) {
                    mailClient.evictAccount(logicalChannelName);
                }
            }
        } catch (Throwable ex) {
            log.warn("触发消息渠道集群缓存热驱逐失败（已忽略，不影响主业务事务）: channel={}", logicalChannelName, ex);
        }
    }
}
