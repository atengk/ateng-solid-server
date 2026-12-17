package io.github.atengk.solid.common.spi.pay;

/**
 * 统一商业支付渠道类型（与交易场景正交，不实现 {@code IBaseEnum} 以避免暴露至内核枚举接口）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum PayChannelType {

    /**
     * 微信支付直连通道
     */
    WECHAT_PAY,

    /**
     * 支付宝直连通道
     */
    ALIPAY,

    /**
     * 离线模拟支付通道（仅限非生产环境或显式放行测试）
     */
    MOCK
}
