package io.github.atengk.solid.ext.message.properties;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code ext-message} 多通道消息模板与触达中心强类型配置属性（配置前缀：{@code ateng.solid.ext.message}）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@Data
@Validated
@ConfigurationProperties(prefix = "ateng.solid.ext.message")
public class SolidExtMessageProperties {

    /**
     * 扩展总开关（默认关闭，对应环境变量 {@code SOLID_EXT_MESSAGE_ENABLED}）
     */
    private boolean enabled = false;

    /**
     * 是否允许无自有渠道租户回落平台（{@code tenant_id = 0}）显式标记为 {@code platform_shared = 1} 的 {@code SMS}/{@code EMAIL} 渠道
     */
    private boolean allowPlatformFallback = false;

    /**
     * 单次发送目标总人数/地址数硬上限（范围 {@code 1 ~ 500}，默认 {@code 100}）
     */
    @Min(value = 1, message = "单批最大目标数不能小于 1")
    @Max(value = 500, message = "单批最大目标数不能大于 500")
    private int maxReceiversPerBatch = 100;

    /**
     * 单条根失败记录最大人工重发次数上限（默认 {@code 3}）
     */
    @Min(value = 1, message = "最大人工重发次数不能小于 1")
    @Max(value = 10, message = "最大人工重发次数不能大于 10")
    private int maxResendAttempts = 3;

    /**
     * 加密重发上下文 {@code resend_payload_json} 最大字节数（默认 {@code 65536} 即 64KB）
     */
    @Min(value = 1024, message = "重发载荷最大字节数不能小于 1024")
    @Max(value = 262144, message = "重发载荷最大字节数不能大于 262144")
    private int maxResendPayloadBytes = 65536;

    /**
     * 日志列表展示正文截断摘要最大字符数（默认 {@code 4096}）
     */
    @Min(value = 256, message = "日志摘要最大字符数不能小于 256")
    @Max(value = 16384, message = "日志摘要最大字符数不能大于 16384")
    private int renderedSnippetMaxChars = 4096;

    /**
     * 租户/短信渠道默认每日发信配额上限（{@code 0} 表示不额外封顶，以渠道自身配置或底座全局配置为准）
     */
    @Min(value = 0, message = "默认短信每日配额不能为负数")
    private long defaultSmsDailyQuota = 0L;

    /**
     * 是否开启群机器人 Webhook 官方域名白名单校验（默认 {@code true}）
     */
    private boolean webhookHostWhitelistEnabled = true;

    /**
     * 额外放行的企业私有化企微/钉钉/飞书 Webhook 域名白名单
     */
    private List<String> allowedWebhookHosts = new ArrayList<>();

    /**
     * 仅非生产环境允许本地测试 Mock Webhook（允许 {@code http://} 与回环/内网地址）；{@code prod} Profile 下设为 {@code true} 启动期直接阻断
     */
    private boolean allowPrivateWebhookInNonProd = false;

    /**
     * 发送台账历史物理留存天数（范围 {@code 1 ~ 3650}，默认 {@code 30}）
     */
    @Min(value = 1, message = "发送台账留存天数不能小于 1")
    @Max(value = 3650, message = "发送台账留存天数不能大于 3650")
    private int logRetentionDays = 30;

    /**
     * 低峰物理清理 Cron 表达式（默认每日凌晨 {@code 03:45}）
     */
    @NotBlank(message = "台账清理 Cron 表达式不能为空")
    private String logCleanupCron = "0 45 3 * * ?";
}
