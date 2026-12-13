package io.github.atengk.solid.ext.message.support;

import io.github.atengk.solid.ext.message.entity.ExtMessageChannel;
import io.github.atengk.solid.ext.message.model.MessageChannelPublicConfig;
import io.github.atengk.solid.ext.message.model.MessageChannelSecretConfig;

/**
 * 邮件底座可选扩展隔离桥接契约（避免核心业务类直接依赖 {@code optional=true} 的 {@code ateng-boot-mail} 类）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
public interface MailChannelClient {

    /**
     * 使用最新有效邮件渠道配置发送单封邮件（支持纯文本与 HTML 正文）。
     *
     * @param logicalAccountName 逻辑账号名称（{@code extmsg:t{tenantId}:{channelCode}}）
     * @param publicConfig       公开配置
     * @param secretConfig       解密敏感凭据
     * @param toEmail            收件邮箱地址
     * @param subject            邮件主题（自动过滤 CRLF）
     * @param content            邮件正文
     * @param html               是否按 HTML 渲染发送
     * @return 投递结果摘要
     */
    SmsChannelClient.ChannelDeliveryOutcome sendMail(
            String logicalAccountName,
            MessageChannelPublicConfig publicConfig,
            MessageChannelSecretConfig secretConfig,
            String toEmail,
            String subject,
            String content,
            boolean html
    );

    /**
     * 执行 SMTP 连通性探活（{@code testReceiver} 为空时）或直接发送测试邮件（非空时，不污染动态 LRU 缓存）。
     *
     * @param logicalAccountName 逻辑账号名称（{@code extmsg:t{tenantId}:{channelCode}}）
     * @param channelEntity      可选持久层渠道实体
     * @param publicConfig       公开配置
     * @param secretConfig       解密敏感凭据
     * @param testReceiver       可选测试收件邮箱
     * @param testSubject        可选测试邮件主题
     * @param testContent        可选测试邮件正文
     * @return 测试探测回执
     */
    SmsChannelClient.ChannelDeliveryOutcome testConnectionOrSend(
            String logicalAccountName,
            ExtMessageChannel channelEntity,
            MessageChannelPublicConfig publicConfig,
            MessageChannelSecretConfig secretConfig,
            String testReceiver,
            String testSubject,
            String testContent
    );

    /**
     * 触发指定逻辑账号名的集群缓存热驱逐。
     *
     * @param logicalAccountName 逻辑账号名称
     */
    void evictAccount(String logicalAccountName);
}
