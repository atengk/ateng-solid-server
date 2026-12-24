package io.github.atengk.solid.ext.member.api.result;

import io.github.atengk.boot.core.code.IResultCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * C 端会员底座（{@code ext-member}）独占业务错误码定义（号段 {@code 127000 ~ 127999}）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Getter
@RequiredArgsConstructor
public enum ExtMemberResultCode implements IResultCode {

    /**
     * 会员档案不存在
     */
    MEMBER_NOT_FOUND(127001, "会员档案不存在"),

    /**
     * 会员账号已被停用
     */
    MEMBER_DISABLED(127002, "会员账号已被停用，请联系客服处理"),

    /**
     * 目标手机号已被同租户其他会员绑定
     */
    PHONE_ALREADY_BOUND(127003, "该手机号已被当前门店其他会员绑定"),

    /**
     * 手机号格式不合法
     */
    PHONE_INVALID(127004, "手机号格式不合法"),

    /**
     * 终端应用配置不存在
     */
    CLIENT_NOT_FOUND(127005, "终端应用配置不存在"),

    /**
     * 终端应用已停用
     */
    CLIENT_DISABLED(127006, "终端应用已停用"),

    /**
     * 该渠道下的 AppID 已存在
     */
    CLIENT_APP_ID_DUPLICATE(127007, "该渠道下的 AppID 已存在"),

    /**
     * 独立小程序与目标门店租户不匹配
     */
    CLIENT_TENANT_MISMATCH(127008, "当前小程序与目标门店租户不匹配"),

    /**
     * 非平台租户禁止开启跨租户共享
     */
    CLIENT_PLATFORM_SHARED_FORBIDDEN(127009, "仅平台租户允许开启跨租户共享"),

    /**
     * 终端应用存在已绑定会员身份禁止删除
     */
    CLIENT_HAS_IDENTITIES(127010, "该终端应用已绑定会员身份，禁止删除，请改为停用"),

    /**
     * 新建终端应用缺少密钥配置
     */
    CLIENT_SECRET_REQUIRED(127011, "新建终端应用必须填写密钥配置"),

    /**
     * 终端应用配置不合法
     */
    CLIENT_CONFIG_INVALID(127012, "终端应用配置不合法"),

    /**
     * 微信小程序登录凭证校验失败
     */
    WECHAT_LOGIN_FAILED(127013, "微信小程序登录凭证校验失败"),

    /**
     * 微信手机号获取失败或校验未通过
     */
    WECHAT_PHONE_FAILED(127014, "微信手机号获取失败或校验未通过"),

    /**
     * 微信开放接口调用失败
     */
    WECHAT_API_FAILED(127015, "微信开放接口调用失败，请稍后重试"),

    /**
     * 微信小程序码生成失败
     */
    WECHAT_QRCODE_FAILED(127016, "微信小程序码生成失败"),

    /**
     * 短信验证通道未启用
     */
    SMS_CHANNEL_DISABLED(127017, "短信验证通道未启用"),

    /**
     * 短信验证码错误或已过期
     */
    SMS_CODE_INVALID(127018, "短信验证码错误或已过期"),

    /**
     * 短信验证码发送过于频繁
     */
    SMS_RATE_LIMITED(127019, "验证码发送过于频繁，请稍后重试"),

    /**
     * 短信验证码发送失败
     */
    SMS_SEND_FAILED(127020, "短信验证码发送失败，请稍后重试"),

    /**
     * 模拟登录未启用或当前环境禁止使用
     */
    MOCK_LOGIN_DISABLED(127021, "模拟登录未启用或当前环境禁止使用"),

    /**
     * 公开门店列表查询未启用
     */
    PUBLIC_TENANT_LIST_DISABLED(127022, "公开门店列表查询未启用"),

    /**
     * 当前门店未开通会员服务
     */
    EXTENSION_NOT_GRANTED(127023, "当前门店未开通会员服务");

    private final Integer code;
    private final String msg;
}
