package io.github.atengk.solid.ext.sso.server.storage.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseTimeEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * 用户授权同意记录持久层实体（映射 {@code ext_sso_user_consent}，无软删物理表，强绑定 {@code ownerTenantId}）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_sso_user_consent")
public class ExtSsoUserConsent extends BaseTimeEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 用户真实归属租户主键
     */
    private Long tenantId;

    /**
     * 授权用户主键
     */
    private Long userId;

    /**
     * 客户端业务标识
     */
    private String clientId;

    /**
     * 已同意 Scope JSON 数组（增量授权并集合并）
     */
    private String grantedScopesJson;

    /**
     * 最近一次确认同意时间
     */
    private LocalDateTime grantedTime;
}
