package io.github.atengk.solid.ext.open.platform.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 开放平台应用脱敏列表与详情视图（严禁包含 {@code appSecret} 或 {@code secondarySecret} 明文）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OpenAppVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 应用主键
     */
    private Long id;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 应用名称
     */
    private String appName;

    /**
     * 应用公钥标识
     */
    private String appKey;

    /**
     * 永久脱敏密钥摘要（如 {@code sk_****abcd}）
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
     * 入站验签算法
     */
    private String signAlgorithm;

    /**
     * 已授权 API Scope 列表
     */
    private List<String> scopes;

    /**
     * 允许来源 IP/CIDR 白名单
     */
    private String ipWhitelist;

    /**
     * 单应用每分钟限流配额（空表示走全局默认）
     */
    private Integer rateLimitPerMinute;

    /**
     * 启停状态（0 正常，1 停用）
     */
    private Integer status;

    /**
     * 授权有效期截止时间
     */
    private LocalDateTime expireTime;

    /**
     * 最近一次有效调用时间
     */
    private LocalDateTime lastCallTime;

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
