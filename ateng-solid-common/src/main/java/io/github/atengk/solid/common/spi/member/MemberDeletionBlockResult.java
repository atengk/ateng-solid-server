package io.github.atengk.solid.common.spi.member;

import java.io.Serial;
import java.io.Serializable;

/**
 * 会员注销前置阻断校验结果不可变值对象。
 * <p>
 * {@code blocked = true} 时携带面向终端用户展示的中文阻断原因（空或空白自动回退默认文案）；
 * {@code blocked = false} 时 {@code reason} 固定归一化为 {@code null}。
 * </p>
 *
 * @param blocked 是否阻断注销
 * @param reason  阻断原因可读文案（放行时固定为 {@code null}）
 * @author Ateng
 * @since 2026-12-28
 */
public record MemberDeletionBlockResult(boolean blocked, String reason) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 阻断但调用方未指定文案时的兜底提示
     */
    public static final String DEFAULT_BLOCK_REASON = "存在未完结的在途业务，暂不可注销账号";

    private static final MemberDeletionBlockResult ALLOWED_INSTANCE = new MemberDeletionBlockResult(false, null);

    public MemberDeletionBlockResult {
        if (blocked) {
            reason = (reason == null || reason.isBlank()) ? DEFAULT_BLOCK_REASON : reason.trim();
        } else {
            reason = null;
        }
    }

    /**
     * 返回允许注销的结果单例。
     *
     * @return {@code blocked = false} 的放行结果
     */
    public static MemberDeletionBlockResult allowed() {
        return ALLOWED_INSTANCE;
    }

    /**
     * 返回阻断注销的结果对象。
     *
     * @param reason 可读阻断原因（空或空白回退默认文案）
     * @return {@code blocked = true} 的阻断结果
     */
    public static MemberDeletionBlockResult blocked(String reason) {
        return new MemberDeletionBlockResult(true, reason);
    }
}
