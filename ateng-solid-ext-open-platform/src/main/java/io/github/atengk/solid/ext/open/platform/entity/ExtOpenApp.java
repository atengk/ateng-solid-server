package io.github.atengk.solid.ext.open.platform.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.annotation.FieldEncrypt;
import io.github.atengk.boot.mybatisplus.entity.BaseFullEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import io.github.atengk.boot.mybatisplus.handler.StrictEncryptTypeHandler;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * 开放平台入站应用凭据持久层实体，映射 {@code ext_open_app} 表并受行级多租户隔离与乐观锁保护。
 * <p>
 * 主签名密钥 {@code appSecret} 与轮换宽限期副密钥 {@code secondarySecret}
 * 均使用 {@link StrictEncryptTypeHandler} 强制严格 AES 加密落库，解密异常立即 Fail-Fast。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true, exclude = {"appSecret", "secondarySecret"})
@TableName(value = "ext_open_app", autoResultMap = true)
public class ExtOpenApp extends BaseFullEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键（0 为平台默认租户）
     */
    private Long tenantId;

    /**
     * 应用名称
     */
    private String appName;

    /**
     * 应用公钥标识（{@code ak_} 前缀，全平台唯一）
     */
    private String appKey;

    /**
     * 主签名密钥（{@code sk_} 前缀，随机 IV AES 密文，StrictEncrypt）
     */
    @FieldEncrypt(failOnDecryptError = true)
    @TableField(typeHandler = StrictEncryptTypeHandler.class)
    private String appSecret;

    /**
     * 轮换宽限期副密钥（随机 IV AES 密文，StrictEncrypt；允许吊销置空）
     */
    @FieldEncrypt(failOnDecryptError = true)
    @TableField(typeHandler = StrictEncryptTypeHandler.class, updateStrategy = FieldStrategy.ALWAYS)
    private String secondarySecret;

    /**
     * 副密钥宽限过期时间（NULL 或已过期表示无效）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime secondarySecretExpireTime;

    /**
     * 入站验签算法（首期固定 {@code HMAC_SHA256}）
     */
    private String signAlgorithm;

    /**
     * 已授权 Scope 编码 JSON 数组
     */
    private String scopesJson;

    /**
     * 允许调用源 IP/CIDR 白名单（逗号或换行分隔，空表示不限）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String ipWhitelist;

    /**
     * 单应用每分钟请求配额上限（NULL 回落全局默认）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer rateLimitPerMinute;

    /**
     * 启停状态（0 正常，1 停用，对齐 {@code CommonStatusEnum}）
     */
    private Integer status;

    /**
     * 应用有效期截止时间（NULL 表示永不过期）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime expireTime;

    /**
     * 最近一次有效调用时间
     */
    private LocalDateTime lastCallTime;

    /**
     * 备注说明
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String remark;
}
