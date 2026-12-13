package io.github.atengk.solid.common.spi.message;

import java.io.Serial;
import java.io.Serializable;

/**
 * 单个目标投递结果摘要（仅包含脱敏目标与执行状态，严禁透传明文联系地址或渠道密钥）。
 *
 * @param logId          对应发送明细台账主键（跳过或未落库时可为 {@code null}）
 * @param receiverMasked 脱敏后的目标标识
 * @param success        当前目标是否发送成功
 * @param errorCode      失败错误码（成功时为 {@code null}）
 * @param errorMessage   脱敏后的失败摘要信息（成功时为 {@code null}）
 * @author Ateng
 * @since 2026-12-13
 */
public record MessageSendItemResult(
        Long logId,
        String receiverMasked,
        boolean success,
        String errorCode,
        String errorMessage
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
}
