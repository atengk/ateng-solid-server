package io.github.atengk.solid.ext.auth.mfa.auth.store;

/**
 * 二阶段 MFA 认证挑战所处阶段枚举。
 *
 * @author Ateng
 * @since 2026-12-11
 */
public enum MfaChallengeStage {

    /**
     * 已绑定凭据常规二阶段核验态（允许 TOTP 动态码或一次性恢复码）
     */
    VERIFY,

    /**
     * 命中全局强制策略且尚未绑定凭据时的强制首绑态（仅允许扫码激活 TOTP 并合流发牌）
     */
    SETUP
}
