package io.github.atengk.solid.ext.auth.otp.store;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.auth.otp.enums.OtpChannel;
import io.github.atengk.solid.ext.auth.otp.exception.OtpCooldownException;
import io.github.atengk.solid.ext.auth.otp.properties.SolidExtAuthOtpProperties;

/**
 * 三维隔离（{@code tenantId + channel + target}）一次性验证码存储 SPI，屏蔽分布式 Redis Lua 与单机内存降级差异。
 *
 * @author Ateng
 * @since 2026-12-07
 */
public interface OtpCodeStore {

    /**
     * 前置检查目标是否处于发码冷却期或命中目标/客户端 IP 分级配额上限（不修改任何计数或冷却标记）。
     *
     * @param tenantId         显式定界租户主键
     * @param channel          发送通道
     * @param normalizedTarget 归一化后的目标手机号或邮箱
     * @param clientIp         客户端来源 IP（可空）
     * @param properties       扩展配置属性
     * @throws OtpCooldownException 命中冷却期时抛出 {@code 112005}
     * @throws BusinessException    命中配额上限时抛出 {@code 112006}，底层异常时抛出 {@code 112009}
     */
    void checkSendAllowed(
            Long tenantId,
            OtpChannel channel,
            String normalizedTarget,
            String clientIp,
            SolidExtAuthOtpProperties properties
    );

    /**
     * 原子递增有效频控计数、写入冷却标记并覆盖写入新验证码（含试错次数与 TTL）。
     *
     * @param tenantId         显式定界租户主键
     * @param channel          发送通道
     * @param normalizedTarget 归一化后的目标手机号或邮箱
     * @param clientIp         客户端来源 IP（可空）
     * @param code             本次生成的随机数字验证码
     * @param properties       扩展配置属性
     */
    void issueCode(
            Long tenantId,
            OtpChannel channel,
            String normalizedTarget,
            String clientIp,
            String code,
            SolidExtAuthOtpProperties properties
    );

    /**
     * 防枚举静默分支：原子递增有效频控计数并写入同口径冷却标记，但绝不生成或覆盖验证码主体。
     *
     * @param tenantId         显式定界租户主键
     * @param channel          发送通道
     * @param normalizedTarget 归一化后的目标手机号或邮箱
     * @param clientIp         客户端来源 IP（可空）
     * @param properties       扩展配置属性
     */
    void recordSilentSend(
            Long tenantId,
            OtpChannel channel,
            String normalizedTarget,
            String clientIp,
            SolidExtAuthOtpProperties properties
    );

    /**
     * 外发渠道失败时精准回滚本次写入的验证码与冷却标记（仅当当前存储值仍等于 {@code expectedCode} 时删除），
     * 严禁退还已消耗的小时/天防刷配额计数。
     *
     * @param tenantId         显式定界租户主键
     * @param channel          发送通道
     * @param normalizedTarget 归一化后的目标手机号或邮箱
     * @param expectedCode     本次刚写入的验证码值
     */
    void rollbackIssuedCode(Long tenantId, OtpChannel channel, String normalizedTarget, String expectedCode);

    /**
     * 原子校验并核销一次性验证码：匹配成功立即删除防并发重放，错误则扣减可试次数并在归零时冻结本码。
     *
     * @param tenantId         显式定界租户主键
     * @param channel          发送通道
     * @param normalizedTarget 归一化后的目标手机号或邮箱
     * @param submittedCode    用户提交的验证码文本
     * @return 核销与试错判定状态
     */
    OtpVerifyStatus verifyAndConsume(Long tenantId, OtpChannel channel, String normalizedTarget, String submittedCode);
}
