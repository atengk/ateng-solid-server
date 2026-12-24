package io.github.atengk.solid.ext.member.api.enums;

/**
 * C 端会员短信验证码原子核销与试错状态枚举（纯内部契约枚举，不实现 {@code IBaseEnum}）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
public enum MemberSmsVerifyStatus {

    /**
     * 校验匹配成功且已在存储层原子删除消费
     */
    CONSUMED,

    /**
     * 验证码不匹配且当前单码仍有剩余可试次数
     */
    INVALID,

    /**
     * 验证码不存在或已过期失效
     */
    EXPIRED_OR_MISSING,

    /**
     * 当前验证码因连续试错次数归零已被作废，需重新发送新码
     */
    FROZEN
}
