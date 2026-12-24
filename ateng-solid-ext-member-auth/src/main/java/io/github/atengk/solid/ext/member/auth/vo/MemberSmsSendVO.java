package io.github.atengk.solid.ext.member.auth.vo;

/**
 * C 端短信验证码发送结果视图。
 *
 * @param cooldownSeconds 同号同场景重发冷却秒数
 * @param expireSeconds   验证码有效秒数
 * @author Ateng
 * @since 2026-12-24
 */
public record MemberSmsSendVO(int cooldownSeconds, int expireSeconds) {
}
