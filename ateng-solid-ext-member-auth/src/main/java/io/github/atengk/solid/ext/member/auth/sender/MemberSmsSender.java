package io.github.atengk.solid.ext.member.auth.sender;

import io.github.atengk.solid.ext.member.api.properties.SolidExtMemberProperties;

/**
 * C 端会员短信验证码通道发送器抽象，隔离可选依赖 {@code ateng-boot-sms}。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@FunctionalInterface
public interface MemberSmsSender {

    /**
     * 发送一次性数字验证码短信。
     *
     * @param phone    归一化手机号
     * @param code     生成的随机数字验证码
     * @param smsProps 短信配置属性
     */
    void send(String phone, String code, SolidExtMemberProperties.Sms smsProps);
}
