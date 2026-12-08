package io.github.atengk.solid.ext.auth.social.api.command;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 社交直登成功后刷新展示快照与最近登录时间命令。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TouchSocialLoginCommand implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 绑定记录所属租户主键（非空）
     */
    private Long tenantId;

    /**
     * 绑定记录主键（非空）
     */
    private Long bindingId;

    /**
     * 最新外部登录名展示快照
     */
    private String externalUsername;

    /**
     * 最新外部昵称展示快照
     */
    private String externalNickname;

    /**
     * 最新外部头像安全链接快照
     */
    private String externalAvatar;

    /**
     * 本次社交登录时间戳（为空时取当前时间）
     */
    private LocalDateTime lastLoginTime;
}
