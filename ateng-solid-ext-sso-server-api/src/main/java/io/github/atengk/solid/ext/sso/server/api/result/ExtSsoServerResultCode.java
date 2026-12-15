package io.github.atengk.solid.ext.sso.server.api.result;

import io.github.atengk.boot.core.code.IResultCode;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 企业统一身份源（{@code ext-sso-server}）专属业务错误码枚举（号段：{@code 122001 ~ 122020}）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Getter
@AllArgsConstructor
public enum ExtSsoServerResultCode implements IResultCode {

    /**
     * 客户端应用不存在或已删除
     */
    CLIENT_NOT_FOUND(122001, "客户端应用不存在或已删除"),

    /**
     * 客户端 client_id 全局已存在
     */
    CLIENT_ID_DUPLICATE(122002, "客户端 client_id 全局已存在"),

    /**
     * 客户端参数非法
     */
    CLIENT_CONFIG_INVALID(122003, "客户端参数配置不合法"),

    /**
     * 回调或登出地址非法
     */
    CLIENT_REDIRECT_URI_INVALID(122004, "回调或登出重定向地址不合法"),

    /**
     * 允许来源 Origin 非法
     */
    CLIENT_ORIGIN_INVALID(122005, "allowed_origins 必须为规范化 Origin（禁止通配符、路径与查询串）"),

    /**
     * 非平台租户禁止开启跨租户登录
     */
    CLIENT_CROSS_TENANT_FORBIDDEN(122006, "仅平台默认租户（0）客户端允许开启跨租户登录"),

    /**
     * 客户端应用已停用
     */
    CLIENT_DISABLED(122007, "客户端应用已停用"),

    /**
     * 公开客户端不支持密钥操作
     */
    SECRET_ROTATE_NOT_SUPPORTED(122008, "公开客户端（PUBLIC）不支持生成或轮换客户端密钥"),

    /**
     * 副密钥宽限小时数非法
     */
    SECRET_GRACE_HOURS_INVALID(122009, "副密钥宽限小时数仅允许 0、1、6、24、72"),

    /**
     * 签名密钥记录不存在
     */
    JWK_KEY_NOT_FOUND(122010, "签名密钥记录不存在"),

    /**
     * 仅平台默认租户管理员允许管理签名密钥
     */
    JWK_KEY_PLATFORM_ONLY(122011, "仅平台默认租户管理员可执行签名密钥轮换或提前退役"),

    /**
     * 签名密钥当前状态不允许提前退役
     */
    JWK_KEY_STATE_INVALID(122012, "仅处于宽限验签态（RETIRED_VERIFY_ONLY）的密钥允许提前退役"),

    /**
     * JWK 签名密钥不可用或签名失败
     */
    JWK_SIGN_FAILED(122013, "JWK 签名密钥不可用或 RS256 签名失败"),

    /**
     * 授权同意记录不存在
     */
    CONSENT_NOT_FOUND(122014, "授权同意记录不存在"),

    /**
     * 授权请求标识无效、已消费或已过期
     */
    AUTH_REQUEST_INVALID(122015, "授权请求 auth_req_id 不存在、已消费或已过期"),

    /**
     * 当前账号归属租户无权登录目标客户端
     */
    AUTH_CLIENT_TENANT_DENIED(122016, "当前账号归属租户无权登录该客户端应用"),

    /**
     * 当前登录主体与授权请求绑定主体不一致
     */
    AUTH_SUBJECT_MISMATCH(122017, "当前登录账号与授权请求绑定主体不一致"),

    /**
     * 批准的 Scope 范围非法
     */
    AUTH_SCOPE_INVALID(122018, "批准的 Scope 非法、超出请求范围或错误剔除 openid"),

    /**
     * 命中重新认证约束
     */
    AUTH_REAUTH_REQUIRED(122019, "满足 prompt=login 或 max_age 要求，请重新认证"),

    /**
     * 生产环境安全前置检查未通过
     */
    PROD_SECURITY_CONFIG_INVALID(122020, "生产环境统一身份源安全前置检查未通过");

    /**
     * 业务错误码数值
     */
    private final Integer code;

    /**
     * 默认错误提示文案
     */
    private final String msg;
}
