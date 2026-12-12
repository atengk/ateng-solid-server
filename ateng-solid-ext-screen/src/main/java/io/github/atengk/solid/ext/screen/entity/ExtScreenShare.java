package io.github.atengk.solid.ext.screen.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseLogicEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * 大屏免登录受控投屏分享实体（仅持久化令牌单向哈希与口令加盐哈希）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Getter
@Setter
@ToString(callSuper = true, exclude = {"tokenHash", "passcodeHash"})
@TableName("ext_screen_share")
public class ExtScreenShare extends BaseLogicEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 关联大屏主键
     */
    private Long screenId;

    /**
     * 投屏分享名称
     */
    private String shareName;

    /**
     * 投屏令牌 SHA-256 单向哈希（64 位十六进制）
     */
    private String tokenHash;

    /**
     * 脱敏展示前缀（如 scr_ab12****）
     */
    private String tokenPrefix;

    /**
     * 是否需要查看口令（0 否，1 是）
     */
    private Integer passcodeRequired;

    /**
     * 加盐查看口令单向哈希
     */
    private String passcodeHash;

    /**
     * 有效期截止时间（为空表示永不过期）
     */
    private LocalDateTime expireTime;

    /**
     * 是否已手动撤销（0 正常，1 已撤销）
     */
    private Integer revoked;

    /**
     * 最近一次成功解锁访问时间
     */
    private LocalDateTime lastAccessTime;
}
