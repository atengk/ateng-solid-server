package io.github.atengk.solid.ext.open.platform.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 出站 Webhook 订阅端点脱敏列表与详情视图（严禁包含 {@code webhookSecret} 或 {@code secondarySecret} 明文）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OpenWebhookVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 订阅端点主键
     */
    private Long id;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 可选弱关联开放应用主键
     */
    private Long appId;

    /**
     * 关联开放应用名称（未关联或已解绑时为空）
     */
    private String appName;

    /**
     * 订阅名称
     */
    private String webhookName;

    /**
     * 出站回调目标 URL
     */
    private String targetUrl;

    /**
     * 脱敏回调地址摘要
     */
    private String targetUrlMasked;

    /**
     * 永久脱敏签名密钥摘要（如 {@code whsec_****abcd}）
     */
    private String secretMasked;

    /**
     * 当前是否仍持有未过期的宽限副密钥
     */
    private Boolean hasSecondarySecret;

    /**
     * 副密钥宽限过期时间
     */
    private LocalDateTime secondarySecretExpireTime;

    /**
     * 已订阅事件类型编码列表
     */
    private List<String> subscribedEvents;

    /**
     * 自定义出站请求头映射
     */
    private Map<String, String> customHeaders;

    /**
     * 单次读取超时毫秒数
     */
    private Integer timeoutMs;

    /**
     * 最大自动退避重试次数
     */
    private Integer maxRetries;

    /**
     * 运行状态（ACTIVE / DISABLED / CIRCUIT_OPEN）
     */
    private String status;

    /**
     * 连续正式投递失败次数
     */
    private Integer consecutiveFailures;

    /**
     * 熔断期间静默跳过的投递事件计数
     */
    private Long skippedCount;

    /**
     * 最近一次熔断跳过时间
     */
    private LocalDateTime lastSkippedTime;

    /**
     * 最近一次触发熔断时间
     */
    private LocalDateTime circuitOpenedTime;

    /**
     * 最近一次物理投递时间
     */
    private LocalDateTime lastDeliveryTime;

    /**
     * 备注说明
     */
    private String remark;

    /**
     * 创建人
     */
    private String createBy;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

    /**
     * 更新时间
     */
    private LocalDateTime updateTime;
}
