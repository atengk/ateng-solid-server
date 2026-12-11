package io.github.atengk.solid.ext.auth.mfa.api.service;

import io.github.atengk.solid.ext.auth.mfa.api.command.CompleteForcedMfaSetupCommand;
import io.github.atengk.solid.ext.auth.mfa.api.command.VerifyRecoveryCodeCommand;
import io.github.atengk.solid.ext.auth.mfa.api.command.VerifyTotpCommand;
import io.github.atengk.solid.ext.auth.mfa.api.dto.CompleteForcedMfaSetupResultDTO;
import io.github.atengk.solid.ext.auth.mfa.api.dto.MfaUserStatusDTO;
import io.github.atengk.solid.ext.auth.mfa.api.dto.MfaVerifyOutcomeDTO;

/**
 * MFA 多因素认证凭据跨切片远程服务契约。
 * <p>
 * 严守零密钥跨服铁律：已落库的 {@code totp_secret} 密文与恢复码哈希终身不离开持久化切片进程，
 * 所有动态验证码核验、防重放水位推进与一次性恢复码原子核销均在持久化切片就地执行。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-11
 */
public interface RemoteMfaCredentialService {

    /**
     * 查询指定租户下用户当前 MFA 绑定状态摘要（供登录期挑战评估与策略裁决）。
     *
     * @param tenantId 显式定界的租户主键，不可为 {@code null}
     * @param userId   用户主键，不可为 {@code null}
     * @return MFA 状态摘要（永不返回 {@code null}，未绑定时 {@code enabled=false}）
     */
    MfaUserStatusDTO getStatus(Long tenantId, Long userId);

    /**
     * 在持久化切片进程内就地校验 TOTP 动态口令、推进防重放高水位并刷新最近验证时间。
     * <p>
     * 验码失败时不直接抛出业务异常，而是返回结构化结果交由认证域统一原子推进挑战自毁与 {@code 101004} 防爆破锁。
     * </p>
     *
     * @param command TOTP 校验指令
     * @return 结构化校验结果
     */
    MfaVerifyOutcomeDTO verifyTotp(VerifyTotpCommand command);

    /**
     * 在持久化切片进程内原子核销一条一次性恢复码（条件更新防并发双花）并刷新最近验证时间。
     *
     * @param command 恢复码校验指令
     * @return 结构化校验结果（含剩余可用恢复码数量）
     */
    MfaVerifyOutcomeDTO verifyAndConsumeRecoveryCode(VerifyRecoveryCodeCommand command);

    /**
     * 强制首绑确认：在持久化切片进程内完成临时 TOTP 密钥验码、抢占防重放水位、
     * 加密落库 {@code ext_user_mfa} 并原子签发首批一次性恢复码。
     *
     * @param command 强制首绑确认指令（携带暂存未激活的 Base32 密钥与确认码）
     * @return 首绑结果（通过时携带一次性明文恢复码；验码失败时返回结构化失败原因）
     */
    CompleteForcedMfaSetupResultDTO completeForcedSetup(CompleteForcedMfaSetupCommand command);
}
