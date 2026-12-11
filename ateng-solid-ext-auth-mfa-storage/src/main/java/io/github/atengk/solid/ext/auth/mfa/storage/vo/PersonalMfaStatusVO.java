package io.github.atengk.solid.ext.auth.mfa.storage.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 个人中心当前账号 MFA 绑定与合规策略状态视图对象。
 *
 * @author Ateng
 * @since 2026-12-11
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PersonalMfaStatusVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 当前账号是否已启用 MFA
     */
    private boolean enabled;

    /**
     * 当前账号是否命中系统全局强制开启策略
     */
    private boolean enforceRequired;

    /**
     * 当前是否允许在个人中心自助解绑（仅当已绑定且未命中强制策略时为 {@code true}）
     */
    private boolean canSelfUnbind;

    /**
     * 激活绑定时间
     */
    private LocalDateTime boundTime;

    /**
     * 最近一次二阶段 MFA 验证通过时间
     */
    private LocalDateTime lastVerifiedTime;

    /**
     * 最近一次重新生成恢复码时间
     */
    private LocalDateTime recoveryRegeneratedTime;

    /**
     * 剩余可用一次性恢复码数量
     */
    private int remainingRecoveryCodes;
}
