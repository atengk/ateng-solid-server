package io.github.atengk.solid.ext.auth.mfa.storage.entity;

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
 * 管理端用户 TOTP 多因素认证凭据持久层实体，映射 {@code ext_user_mfa} 表并严格受行级多租户隔离保护。
 * <p>
 * 表内存在 {@code deleted = 0} 的有效行即唯一代表用户已启用 MFA（不设冗余状态列）；
 * {@code totpSecret} 使用 {@link StrictEncryptTypeHandler} 强制严格加解密且永不离开持久切片进程。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-11
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true, exclude = "totpSecret")
@TableName(value = "ext_user_mfa", autoResultMap = true)
public class ExtUserMfa extends BaseLogicEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键（0 为平台默认租户）
     */
    private Long tenantId;

    /**
     * 关联后台用户主键
     */
    private Long userId;

    /**
     * Base32 TOTP 密钥（随机 IV AES 密文存储，读取失败立即 Fail-Fast）
     */
    @FieldEncrypt(failOnDecryptError = true)
    @TableField(typeHandler = StrictEncryptTypeHandler.class)
    private String totpSecret;

    /**
     * 固化 TOTP HMAC 摘要算法（例如 {@code SHA1}、{@code SHA256}、{@code SHA512}）
     */
    private String totpAlgorithm;

    /**
     * 固化动态口令位数（6 ~ 8 位）
     */
    private Integer totpDigits;

    /**
     * 固化时间步长周期（秒）
     */
    private Integer totpPeriod;

    /**
     * 激活绑定时间
     */
    private LocalDateTime boundTime;

    /**
     * 最近一次二阶段 MFA 验证通过时间
     */
    private LocalDateTime lastVerifiedTime;

    /**
     * 最近一次重新生成一次性恢复码时间
     */
    private LocalDateTime recoveryRegeneratedTime;
}
