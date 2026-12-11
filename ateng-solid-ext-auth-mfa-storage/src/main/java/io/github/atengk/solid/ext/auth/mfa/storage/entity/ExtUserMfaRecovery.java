package io.github.atengk.solid.ext.auth.mfa.storage.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseIdEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * 管理端用户 MFA 一次性紧急恢复码持久层实体，映射无软删 {@code ext_user_mfa_recovery} 表。
 *
 * @author Ateng
 * @since 2026-12-11
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true, exclude = "codeHash")
@TableName("ext_user_mfa_recovery")
public class ExtUserMfaRecovery extends BaseIdEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 关联后台用户主键
     */
    private Long userId;

    /**
     * 一次性恢复码 PBKDF2-HMAC-SHA256 加盐慢哈希
     */
    private String codeHash;

    /**
     * 核销状态（0=未使用，1=已核销）
     */
    private Integer used;

    /**
     * 核销时间（未核销时为 {@code null}）
     */
    private LocalDateTime usedTime;

    /**
     * 生成时间
     */
    private LocalDateTime createTime;
}
