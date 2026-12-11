package io.github.atengk.solid.ext.auth.mfa.storage.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 管理台已启用 MFA 用户台账单条记录视图对象。
 *
 * @author Ateng
 * @since 2026-12-11
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MfaAdminRecordVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 用户主键
     */
    private Long userId;

    /**
     * 登录账号
     */
    private String username;

    /**
     * 用户昵称
     */
    private String nickname;

    /**
     * 归属部门名称
     */
    private String deptName;

    /**
     * 激活绑定时间
     */
    private LocalDateTime boundTime;

    /**
     * 最近一次二阶段 MFA 验证时间
     */
    private LocalDateTime lastVerifiedTime;

    /**
     * 最近一次重新生成恢复码时间
     */
    private LocalDateTime recoveryRegeneratedTime;

    /**
     * 当前剩余可用一次性恢复码数量
     */
    private int remainingRecoveryCodes;
}
