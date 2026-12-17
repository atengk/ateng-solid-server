package io.github.atengk.solid.ext.pay.enums;

import io.github.atengk.boot.core.code.IResultCode;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * {@code ext-pay} 统一商业支付中心独占业务错误码枚举（号段：{@code 126000 ~ 126999}，实际使用 {@code 126001 ~ 126022}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Getter
@AllArgsConstructor
public enum ExtPayResultCode implements IResultCode {

    /**
     * 支付商户配置不存在或未配置默认商户
     */
    PAY_MERCHANT_NOT_FOUND(126001, "支付商户配置不存在或未配置默认商户"),

    /**
     * 商户编码在当前租户下已存在
     */
    PAY_MERCHANT_CODE_EXISTS(126002, "商户编码在当前租户下已存在"),

    /**
     * 当前支付商户已停用，禁止发起新交易
     */
    PAY_MERCHANT_DISABLED(126003, "当前支付商户已停用，禁止发起新交易"),

    /**
     * 该商户已产生交易或退款记录，禁止删除（仅支持停用）
     */
    PAY_MERCHANT_HAS_ORDERS(126004, "该商户已产生交易或退款记录，禁止删除（仅支持停用）"),

    /**
     * 支付密钥或证书格式不合法
     */
    PAY_CREDENTIAL_FORMAT_INVALID(126005, "支付密钥或证书格式不合法"),

    /**
     * 当前验签或证书模式缺少必填敏感凭据
     */
    PAY_CREDENTIAL_MISSING(126006, "当前验签或证书模式缺少必填敏感凭据"),

    /**
     * 交易或退款金额必须大于 0 且不超过 2 位小数
     */
    PAY_AMOUNT_INVALID(126007, "交易或退款金额必须大于 0 且不超过 2 位小数"),

    /**
     * 业务订单已支付成功，请勿重复支付
     */
    PAY_BIZ_ORDER_ALREADY_PAID(126008, "业务订单已支付成功，请勿重复支付"),

    /**
     * 支付订单不存在
     */
    PAY_ORDER_NOT_FOUND(126009, "支付订单不存在"),

    /**
     * 当前订单状态不允许执行该操作
     */
    PAY_ORDER_STATE_NOT_ALLOWED(126010, "当前订单状态不允许执行该操作"),

    /**
     * 订单正在处理中，请稍后重试
     */
    PAY_CONCURRENT_LOCK_BUSY(126011, "订单正在处理中，请稍后重试"),

    /**
     * 累计申请退款金额超出订单可退实付金额
     */
    PAY_REFUND_AMOUNT_EXCEEDED(126012, "累计申请退款金额超出订单可退实付金额"),

    /**
     * 退款单不存在
     */
    PAY_REFUND_NOT_FOUND(126013, "退款单不存在"),

    /**
     * 调用支付渠道网关失败
     */
    PAY_CHANNEL_CALL_FAILED(126014, "调用支付渠道网关失败"),

    /**
     * 回调令牌无效或所属商户租户不可用
     */
    PAY_NOTIFY_TOKEN_INVALID(126015, "回调令牌无效或所属商户租户不可用"),

    /**
     * 异步回调签名或时间戳校验失败
     */
    PAY_NOTIFY_VERIFY_FAILED(126016, "异步回调签名或时间戳校验失败"),

    /**
     * 仅允许重放已通过验签但处理失败的通知记录
     */
    PAY_NOTIFY_REPLAY_NOT_ALLOWED(126017, "仅允许重放已通过验签但处理失败的通知记录"),

    /**
     * 生产环境禁止启用或触发 MOCK 模拟支付通道
     */
    PAY_MOCK_FORBIDDEN_IN_PROD(126018, "生产环境禁止启用或触发 MOCK 模拟支付通道"),

    /**
     * 真实支付渠道沙箱试单单笔金额上限为 1.00 元
     */
    PAY_SANDBOX_REAL_AMOUNT_EXCEEDED(126019, "真实支付渠道沙箱试单单笔金额上限为 1.00 元"),

    /**
     * 对账批次或差异记录不存在
     */
    PAY_RECONCILE_BATCH_NOT_FOUND(126020, "对账批次或差异记录不存在"),

    /**
     * 对账单文件超限、格式不支持或解析失败
     */
    PAY_RECONCILE_FILE_INVALID(126021, "对账单文件超限、格式不支持或解析失败"),

    /**
     * 该对账差异已核销处理，请勿重复操作
     */
    PAY_RECONCILE_DIFF_ALREADY_HANDLED(126022, "该对账差异已核销处理，请勿重复操作");

    /**
     * 业务错误码数值
     */
    private final Integer code;

    /**
     * 默认中文提示文案
     */
    private final String msg;
}
