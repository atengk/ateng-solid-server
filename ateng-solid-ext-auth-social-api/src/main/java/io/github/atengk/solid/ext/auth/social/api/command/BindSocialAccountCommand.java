package io.github.atengk.solid.ext.auth.social.api.command;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 原子绑定本地系统用户与归一化第三方社交身份命令。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BindSocialAccountCommand implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 目标归属租户主键（非空）
     */
    private Long tenantId;

    /**
     * 目标后台用户主键（非空）
     */
    private Long userId;

    /**
     * 社交渠道配置键（小写，非空）
     */
    private String providerKey;

    /**
     * 社交平台协议类型（非空）
     */
    private String providerType;

    /**
     * 归一化外部作用域（无作用域平台固定为空串）
     */
    private String externalScope;

    /**
     * 归一化不可变外部用户主标识（非空）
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
     * 外部头像安全链接快照（非 http/https 协议将被抛弃）
     */
    private String externalAvatar;

    /**
     * 绑定与初始登录时间戳（可选，为空时默认取当前时间）
     */
    private LocalDateTime loginTime;
}
