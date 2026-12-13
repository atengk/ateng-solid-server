package io.github.atengk.solid.ext.message.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 消息渠道非敏感公开配置模型（持久化于 {@code public_config_json} 并允许管理端详情完整回显）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public class MessageChannelPublicConfig implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    // ==================== 群机器人（WECOM / DINGTALK / FEISHU）公开配置 ====================

    /**
     * 每分钟最大发送请求数（限流阈值，默认交由底座控制）
     */
    private Integer permitsPerMinute;

    /**
     * 每秒突发许可数
     */
    private Integer burstPermitsPerSecond;

    /**
     * HTTP 连接超时时间（毫秒）
     */
    private Integer connectTimeoutMs;

    /**
     * HTTP 读取超时时间（毫秒）
     */
    private Integer readTimeoutMs;

    // ==================== 短信渠道（SMS）公开配置 ====================

    /**
     * 云短信厂商标识（映射 {@code SmsSupplier}，严禁传入 {@code MOCK}）
     */
    private String supplier;

    /**
     * 细分自定义驱动编码（可选，缺省回退 {@code supplier}）
     */
    private String providerCode;

    /**
     * 访问凭据公钥标识（如 AccessKeyId / SecretId / AppKey）
     */
    private String accessKeyId;

    /**
     * 默认短信签名名称
     */
    private String signName;

    /**
     * 云厂商签名编码（部分厂商按编码鉴权）
     */
    private String signId;

    /**
     * 短信扩展子码
     */
    private String extCode;

    /**
     * 云短信应用标识（如腾讯云 SdkAppId / 华为云通道号）
     */
    private String appId;

    /**
     * 服务地域标识（如 cn-hangzhou）
     */
    private String region;

    /**
     * 自定义短信网关接入端点
     */
    private String endpoint;

    /**
     * 渠道保底默认厂商模板标识
     */
    private String defaultTemplateId;

    /**
     * 运营商状态报告回调地址
     */
    private String statusCallback;

    /**
     * 渠道每日发送配额上限（0 表示继承全局默认上限）
     */
    private Long dailyQuota;

    // ==================== 电子邮件渠道（EMAIL）公开配置 ====================

    /**
     * SMTP 服务器主机名
     */
    private String host;

    /**
     * SMTP 服务端口（1 ~ 65535）
     */
    private Integer port;

    /**
     * SMTP 认证用户名
     */
    private String username;

    /**
     * SMTP 认证模式（AUTO / PASSWORD / XOAUTH2 / NONE）
     */
    private String authMode;

    /**
     * 邮件传输协议（默认 smtp）
     */
    private String protocol;

    /**
     * 是否开启 SSL 加密传输
     */
    private Boolean ssl;

    /**
     * 是否开启 STARTTLS 升级加密
     */
    private Boolean starttls;

    /**
     * SSL 信任主机名配置
     */
    private String sslTrust;

    /**
     * 默认发件人邮箱地址
     */
    private String defaultFrom;

    /**
     * 默认发件人显示昵称
     */
    private String defaultFromName;

    /**
     * 审计归档密送邮箱（支持逗号分隔）
     */
    private String archiveBcc;
}
