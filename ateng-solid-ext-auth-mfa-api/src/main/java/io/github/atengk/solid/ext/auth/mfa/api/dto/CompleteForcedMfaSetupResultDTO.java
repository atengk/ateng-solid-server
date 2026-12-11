package io.github.atengk.solid.ext.auth.mfa.api.dto;

import io.github.atengk.solid.ext.auth.mfa.api.enums.MfaVerifyFailureCode;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collections;
import java.util.List;

/**
 * 强制首绑激活确认结果传输对象。
 *
 * @author Ateng
 * @since 2026-12-11
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@ToString(exclude = "recoveryCodes")
public class CompleteForcedMfaSetupResultDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 强制首绑确认与落库激活是否完成
     */
    private boolean completed;

    /**
     * 失败原因编码（完成时固定为 {@link MfaVerifyFailureCode#NONE}）
     */
    @Builder.Default
    private MfaVerifyFailureCode failureCode = MfaVerifyFailureCode.NONE;

    /**
     * 仅在首次激活瞬间一次性下发的明文一次性恢复码集合（失败时为空集合）
     */
    @Builder.Default
    private List<String> recoveryCodes = Collections.emptyList();

    /**
     * 构造强制首绑成功结果。
     *
     * @param recoveryCodes 一次性明文恢复码集合
     * @return 首绑成功传输对象
     */
    public static CompleteForcedMfaSetupResultDTO success(List<String> recoveryCodes) {
        List<String> safeCodes = (recoveryCodes == null || recoveryCodes.isEmpty())
                ? Collections.emptyList()
                : List.copyOf(recoveryCodes);
        return CompleteForcedMfaSetupResultDTO.builder()
                .completed(true)
                .failureCode(MfaVerifyFailureCode.NONE)
                .recoveryCodes(safeCodes)
                .build();
    }

    /**
     * 构造结构化失败结果。
     *
     * @param failureCode 失败原因编码
     * @return 首绑失败传输对象
     */
    public static CompleteForcedMfaSetupResultDTO failure(MfaVerifyFailureCode failureCode) {
        return CompleteForcedMfaSetupResultDTO.builder()
                .completed(false)
                .failureCode(failureCode != null ? failureCode : MfaVerifyFailureCode.TOTP_INVALID)
                .recoveryCodes(Collections.emptyList())
                .build();
    }
}
