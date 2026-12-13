package io.github.atengk.solid.ext.message.enums;

import io.github.atengk.boot.core.code.IResultCode;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * {@code ext-message} 消息中心扩展模块业务错误码枚举（专属分段：{@code 118001 ~ 118022}）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@Getter
@AllArgsConstructor
public enum ExtMessageResultCode implements IResultCode {

    /**
     * 消息中心扩展未启用
     */
    MESSAGE_EXTENSION_DISABLED(118001, "消息中心扩展未启用"),

    /**
     * 消息渠道不存在或无权访问
     */
    MESSAGE_CHANNEL_NOT_FOUND(118002, "消息渠道不存在或无权访问"),

    /**
     * 目标消息渠道已停用
     */
    MESSAGE_CHANNEL_DISABLED(118003, "目标消息渠道已停用"),

    /**
     * 同租户下 channelCode 重复
     */
    MESSAGE_CHANNEL_CODE_EXISTS(118004, "同租户下渠道编码已存在"),

    /**
     * 渠道仍被有效消息模板绑定，禁止直接删除
     */
    MESSAGE_CHANNEL_IN_USE(118005, "渠道仍被有效消息模板绑定，无法删除"),

    /**
     * 渠道类型非法、必填参数缺失或编码/类型不可变字段被篡改
     */
    MESSAGE_CHANNEL_CONFIG_INVALID(118006, "消息渠道配置不合法"),

    /**
     * 群机器人 Webhook 地址未命中白名单、非 HTTPS 或触发 SSRF 内网地址阻断
     */
    MESSAGE_WEBHOOK_URL_BLOCKED(118007, "群机器人 Webhook 地址不安全或未命中白名单"),

    /**
     * 非平台租户或群机器人渠道企图开启 platform_shared
     */
    MESSAGE_CHANNEL_SHARE_FORBIDDEN(118008, "当前租户或通道类型禁止开启平台共享"),

    /**
     * 消息模板不存在或无权访问
     */
    MESSAGE_TEMPLATE_NOT_FOUND(118009, "消息模板不存在或无权访问"),

    /**
     * 目标消息模板已停用
     */
    MESSAGE_TEMPLATE_DISABLED(118010, "目标消息模板已停用"),

    /**
     * 同租户下 templateCode 重复
     */
    MESSAGE_TEMPLATE_CODE_EXISTS(118011, "同租户下模板编码已存在"),

    /**
     * 通道与体裁组合非法或渠道类型不匹配
     */
    MESSAGE_TEMPLATE_CONTENT_TYPE_INVALID(118012, "通道类型与正文体裁或绑定渠道不匹配"),

    /**
     * 模板含非法占位符（如 '.' 或 '$!{}' 或非规范变量名）或引用未在 Schema 声明的变量
     */
    MESSAGE_TEMPLATE_VARIABLE_INVALID(118013, "模板占位符语法非法或引用了未声明变量"),

    /**
     * 正式发送缺少模板必填变量或邮件头含非法换行注入字符
     */
    MESSAGE_TEMPLATE_VARIABLE_MISSING(118014, "缺少模板变量或内容包含非法控制字符"),

    /**
     * 模板未授权 allow_mention_all 或测试发送时请求全员提及
     */
    MESSAGE_MENTION_ALL_FORBIDDEN(118015, "当前模板或测试模式禁止全员提及"),

    /**
     * 目标列表为空、格式非法或单批目标数超出上限
     */
    MESSAGE_RECEIVER_INVALID(118016, "收件人目标不合法或超出单批上限"),

    /**
     * 租户无可用自有渠道且未开启平台兜底或无平台共享渠道
     */
    MESSAGE_PLATFORM_FALLBACK_UNAVAILABLE(118017, "无可用自有渠道且平台共享兜底不可用"),

    /**
     * 禁止将业务租户自建短信模板路由至平台共享短信渠道
     */
    MESSAGE_SMS_TEMPLATE_CHANNEL_MISMATCH(118018, "租户自建短信模板禁止路由至平台共享短信渠道"),

    /**
     * 租户或短信渠道今日发送配额已耗尽触发熔断
     */
    MESSAGE_DAILY_QUOTA_EXCEEDED(118019, "今日消息发送配额已耗尽"),

    /**
     * 发送台账记录不存在或不属于当前租户
     */
    MESSAGE_LOG_NOT_FOUND(118020, "发送台账记录不存在"),

    /**
     * 台账非正式失败、不可重发、已由重发成功闭环或达到 3 次上限
     */
    MESSAGE_LOG_RESEND_NOT_ALLOWED(118021, "当前发送记录不允许重发"),

    /**
     * 渠道连通性探针测试或第三方发信网关调用失败
     */
    MESSAGE_DELIVERY_FAILED(118022, "消息投递或连通性测试失败");

    /**
     * 6 位唯一业务状态码
     */
    private final Integer code;

    /**
     * 默认业务错误提示
     */
    private final String msg;
}
