package io.github.atengk.solid.common.spi.pay;

/**
 * 统一支付交易场景类型（与支付渠道正交，{@code PC_PAGE} 内部映射底座 {@code PAGE}，不实现 {@code IBaseEnum}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum PayTradeScene {

    /**
     * 扫码支付场景
     */
    NATIVE,

    /**
     * 小程序或公众号内调起支付场景
     */
    JSAPI,

    /**
     * 手机网页支付场景
     */
    H5,

    /**
     * 原生移动 App 支付场景
     */
    APP,

    /**
     * 电脑网站网页支付场景（内部映射底座 {@code PayTradeType.PAGE}）
     */
    PC_PAGE
}
