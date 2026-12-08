package io.github.atengk.solid.ext.auth.social.storage.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseLogicEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * 管理端用户第三方社交账号绑定持久层实体，映射 {@code ext_user_social} 表并严格受工作租户隔离约束。
 * <p>
 * 遵循数据最小化原则，仅保存归一化不可变外部身份与轻量展示快照，严禁入库第三方 OAuth 令牌、原始属性及联系隐私字段。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_user_social")
public class ExtUserSocial extends BaseLogicEntity implements TenantAware<Long> {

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
     * 社交渠道配置键（小写）
     */
    private String providerKey;

    /**
     * 社交平台协议类型
     */
    private String providerType;

    /**
     * 归一化外部作用域（无作用域平台固定为空串）
     */
    private String externalScope;

    /**
     * 归一化不可变外部用户主标识
     */
    private String externalUserId;

    /**
     * 原始跨应用联合标识（可选）
     */
    private String externalUnionId;

    /**
     * 原始应用级开放标识（可选）
     */
    private String externalOpenId;

    /**
     * 外部登录名展示快照
     */
    private String externalUsername;

    /**
     * 外部昵称展示快照
     */
    private String externalNickname;

    /**
     * 外部头像安全链接快照（仅限 http/https）
     */
    private String externalAvatar;

    /**
     * 首次绑定时间
     */
    private LocalDateTime boundTime;

    /**
     * 最近一次社交登录时间
     */
    private LocalDateTime lastLoginTime;
}
