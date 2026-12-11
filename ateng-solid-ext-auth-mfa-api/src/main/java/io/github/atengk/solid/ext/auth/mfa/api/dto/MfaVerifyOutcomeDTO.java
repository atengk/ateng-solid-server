package io.github.atengk.solid.ext.auth.mfa.api.dto;

import io.github.atengk.solid.ext.auth.mfa.api.enums.MfaVerifyFailureCode;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 二阶段 MFA（TOTP 或一次性恢复码）结构化核验结果传输对象。
 *
 * @author Ateng
 * @since 2026-12-11
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MfaVerifyOutcomeDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 凭据校验是否通过
     */
    private boolean verified;

    /**
     * 结构化失败原因编码（校验通过时固定为 {@link MfaVerifyFailureCode#NONE}）
     */
    @Builder.Default
    private MfaVerifyFailureCode failureCode = MfaVerifyFailureCode.NONE;

    /**
     * 本次核验后剩余可用一次性恢复码数量
     */
    private int remainingRecoveryCodes;

    /**
     * 构造验码通过结果。
     *
     * @param remainingRecoveryCodes 当前剩余可用恢复码数量
     * @return 验码通过传输对象
     */
    public static MfaVerifyOutcomeDTO success(int remainingRecoveryCodes) {
        return MfaVerifyOutcomeDTO.builder()
                .verified(true)
                .failureCode(MfaVerifyFailureCode.NONE)
                .remainingRecoveryCodes(Math.max(remainingRecoveryCodes, 0))
                .build();
    }

    /**
     * 构造结构化验码失败结果。
     *
     * @param failureCode 失败原因编码
     * @return 验码失败传输对象
     */
    public static MfaVerifyOutcomeDTO failure(MfaVerifyFailureCode failureCode) {
        return MfaVerifyOutcomeDTO.builder()
                .verified(false)
                .failureCode(failureCode != null ? failureCode : MfaVerifyFailureCode.TOTP_INVALID)
                .remainingRecoveryCodes(0)
                .build();
    }
}
