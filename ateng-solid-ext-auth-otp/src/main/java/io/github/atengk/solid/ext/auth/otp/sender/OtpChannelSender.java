package io.github.atengk.solid.ext.auth.otp.sender;

import io.github.atengk.solid.ext.auth.otp.enums.OtpChannel;

/**
 * 验证码外发通道统一抽象，解耦核心编排与短信/邮件具体投递底座实现。
 *
 * @author Ateng
 * @since 2026-12-07
 */
public interface OtpChannelSender {

    /**
     * 返回当前发送器负责的验证码通道类型。
     *
     * @return 通道枚举
     */
    OtpChannel getChannel();

    /**
     * 同步向目标地址投递本次一次性数字验证码（失败或异常须立即抛出，严禁吞错以便上层回滚验证码）。
     *
     * @param normalizedTarget 归一化后的目标手机号或邮箱
     * @param code             本次生成的随机数字验证码
     * @param expireSeconds    验证码有效期（秒）
     */
    void send(String normalizedTarget, String code, int expireSeconds);
}
