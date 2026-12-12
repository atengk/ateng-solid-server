package io.github.atengk.solid.ext.open.platform.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.annotation.FieldEncrypt;
import io.github.atengk.boot.mybatisplus.entity.BaseLogicEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import io.github.atengk.boot.mybatisplus.handler.StrictEncryptTypeHandler;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * 开放平台出站 Webhook 订阅端点持久层实体，映射 {@code ext_open_webhook} 表并受行级多租户隔离保护。
 * <p>
 * 允许独立存在或弱关联同一租户下的 {@code appId}；主副签名密钥统一使用 {@link StrictEncryptTypeHandler} 严格加密落库。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true, exclude = {"webhookSecret", "secondarySecret"})
@TableName(value = "ext_open_webhook", autoResultMap = true)
public class ExtOpenWebhook extends BaseLogicEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 可选弱关联开放应用主键（软删 App 时自动置 {@code NULL} 解绑）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long appId;

    /**
     * 订阅名称
     */
    private String webhookName;

    /**
     * 出站回调目标 URL
     */
    private String targetUrl;

    /**
     * 主签名密钥（{@code whsec_} 前缀，随机 IV AES 密文，StrictEncrypt）
     */
    @FieldEncrypt(failOnDecryptError = true)
    @TableField(typeHandler = StrictEncryptTypeHandler.class)
    private String webhookSecret;

    /**
     * 轮换宽限期副密钥（随机 IV AES 密文，StrictEncrypt）
     */
    @FieldEncrypt(failOnDecryptError = true)
    @TableField(typeHandler = StrictEncryptTypeHandler.class, updateStrategy = FieldStrategy.ALWAYS)
    private String secondarySecret;

    /**
     * 副密钥宽限过期时间
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime secondarySecretExpireTime;

    /**
     * 订阅事件类型 JSON 数组
     */
    private String subscribedEventsJson;

    /**
     * 可选自定义非保留出站请求头 JSON 对象
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String customHeadersJson;

    /**
     * 单次读取超时毫秒数
     */
    private Integer timeoutMs;

    /**
     * 最大自动退避重试次数（0 ~ 5）
     */
    private Integer maxRetries;

    /**
     * 订阅运行状态（ACTIVE / DISABLED / CIRCUIT_OPEN）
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
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime circuitOpenedTime;

    /**
     * 最近一次物理投递时间
     */
    private LocalDateTime lastDeliveryTime;

    /**
     * 备注说明
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String remark;
}
