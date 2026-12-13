package io.github.atengk.solid.common.spi.message;

/**
 * 消息中心支持的消息通道类型（严格收敛为五类官方触达出口，不含通用 Webhook）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
public enum MessageChannelType {

    /**
     * 企业微信群机器人
     */
    WECOM,

    /**
     * 钉钉群机器人
     */
    DINGTALK,

    /**
     * 飞书群机器人
     */
    FEISHU,

    /**
     * 短信通知通道
     */
    SMS,

    /**
     * 电子邮件通道
     */
    EMAIL
}
