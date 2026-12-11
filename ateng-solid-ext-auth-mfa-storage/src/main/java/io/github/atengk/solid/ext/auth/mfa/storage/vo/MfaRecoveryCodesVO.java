package io.github.atengk.solid.ext.auth.mfa.storage.vo;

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
 * 绑定确认或重新生成后一次性下发的明文恢复码视图对象。
 *
 * @author Ateng
 * @since 2026-12-11
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@ToString(exclude = "recoveryCodes")
public class MfaRecoveryCodesVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 一次性明文应急恢复码列表（无数据时为空集合）
     */
    @Builder.Default
    private List<String> recoveryCodes = Collections.emptyList();
}
