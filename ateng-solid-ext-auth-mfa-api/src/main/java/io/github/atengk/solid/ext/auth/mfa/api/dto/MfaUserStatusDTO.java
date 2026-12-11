package io.github.atengk.solid.ext.auth.mfa.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 用户 MFA 绑定状态轻量化摘要数据传输对象（不含任何加密或明文密钥材料）。
 *
 * @author Ateng
 * @since 2026-12-11
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MfaUserStatusDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 是否已启用有效 MFA 凭据
     */
    private boolean enabled;

    /**
     * 激活绑定时间（未绑定时为 {@code null}）
     */
    private LocalDateTime boundTime;

    /**
     * 当前剩余可用一次性恢复码数量
     */
    private int remainingRecoveryCodes;

    /**
     * 构造明确未绑定状态的安全默认摘要。
     *
     * @return 未启用 MFA 状态摘要
     */
    public static MfaUserStatusDTO disabled() {
        return MfaUserStatusDTO.builder()
                .enabled(false)
                .remainingRecoveryCodes(0)
                .build();
    }
}
