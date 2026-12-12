package io.github.atengk.solid.ext.open.platform.enums;

import io.github.atengk.boot.core.code.IResultCode;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 对外开放平台与出站 Webhook 扩展业务错误码枚举（专属分段：116000 ~ 116999）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Getter
@AllArgsConstructor
public enum ExtOpenPlatformResultCode implements IResultCode {

    /**
     * 开放平台扩展未启用
     */
    OPEN_PLATFORM_EXTENSION_DISABLED(116001, "开放平台扩展未启用"),

    /**
     * 缺少必填签名请求头（X-App-Key / X-Timestamp / X-Nonce / X-Signature）
     */
    OPEN_AUTH_HEADERS_MISSING(116002, "缺少开放平台鉴权必填请求头"),

    /**
     * 请求对应的开放应用不存在或已删除
     */
    OPEN_APP_NOT_FOUND(116003, "开放应用不存在或已删除"),

    /**
     * 开放应用处于停用状态
     */
    OPEN_APP_DISABLED(116004, "开放应用已停用"),

    /**
     * 开放应用已超过有效期
     */
    OPEN_APP_EXPIRED(116005, "开放应用授权已过期"),

    /**
     * 请求来源 IP 未命中应用 IP 白名单
     */
    OPEN_IP_FORBIDDEN(116006, "请求来源 IP 不在应用允许白名单内"),

    /**
     * X-Timestamp 格式非法或超出允许时间漂移窗口
     */
    OPEN_TIMESTAMP_EXPIRED(116007, "请求时间戳格式非法或已超出允许时间窗"),

    /**
     * X-Nonce 重复使用或分布式防重放存储不可用
     */
    OPEN_NONCE_REPLAYED(116008, "请求 Nonce 重复使用或防重放服务不可用"),

    /**
     * HMAC-SHA256 签名不匹配（主密钥与有效副密钥均未命中）
     */
    OPEN_SIGNATURE_INVALID(116009, "开放平台请求签名验证失败"),

    /**
     * 应用所属工作租户不存在、已删除或已停用/过期
     */
    OPEN_TENANT_UNAVAILABLE(116010, "应用所属租户不可用或已过期"),

    /**
     * 目标接口未声明 @OpenPlatformScope 或应用未获得对应 Scope 授权
     */
    OPEN_SCOPE_FORBIDDEN(116011, "未获得访问该开放接口所需的 Scope 授权"),

    /**
     * 超出应用每分钟请求配额或网关入口限流阈值
     */
    OPEN_RATE_LIMIT_EXCEEDED(116012, "开放应用调用频率超出限流配额"),

    /**
     * 入站 /open/** 请求体超过 max-body-size 上限
     */
    OPEN_BODY_TOO_LARGE(116013, "请求体大小超出开放平台允许上限"),

    /**
     * Scope 非法、IP/CIDR 格式非法、自定义头含保留内部头或宽限期参数不合法
     */
    OPEN_CONFIG_PARAM_INVALID(116014, "开放平台配置参数不合法"),

    /**
     * 目标 URL 非法或命中 WebhookTemplate SSRF / 非 HTTPS / 保留地址硬拦截
     */
    OPEN_WEBHOOK_URL_BLOCKED(116015, "Webhook 回调目标地址不合法或存在安全风险"),

    /**
     * 目标 Webhook 订阅端点不存在或不属于当前租户
     */
    OPEN_WEBHOOK_NOT_FOUND(116016, "Webhook 订阅端点不存在或无权访问"),

    /**
     * 端点当前处于 CIRCUIT_OPEN 熔断态，须先确认连通后手动重置熔断再重放
     */
    OPEN_WEBHOOK_CIRCUIT_OPEN(116017, "Webhook 订阅端点当前处于熔断状态，请测试连通并重置熔断"),

    /**
     * 投递日志已成功、正在重试中或属于 is_test=1 测试记录，禁止重放
     */
    OPEN_WEBHOOK_LOG_NOT_REPLAYABLE(116018, "该 Webhook 投递记录状态不允许重放"),

    /**
     * 弱关联的 appId 不存在或不属于当前租户
     */
    OPEN_WEBHOOK_APP_BIND_INVALID(116019, "关联开放应用不存在或不属于当前租户"),

    /**
     * 后台测试推送执行失败时供结构化诊断参考（不中断日志落地）
     */
    OPEN_WEBHOOK_TEST_DELIVERY_FAILED(116020, "Webhook 测试推送未能成功送达远端");

    /**
     * 业务错误码
     */
    private final Integer code;

    /**
     * 默认错误提示文案
     */
    private final String msg;
}
