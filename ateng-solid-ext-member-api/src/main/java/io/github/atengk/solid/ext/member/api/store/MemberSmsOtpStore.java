package io.github.atengk.solid.ext.member.api.store;

import io.github.atengk.solid.ext.member.api.enums.MemberSmsScene;
import io.github.atengk.solid.ext.member.api.enums.MemberSmsVerifyStatus;
import io.github.atengk.solid.ext.member.api.properties.SolidExtMemberProperties;

/**
 * C 端会员短信验证码原子存储与核销抽象（纯 Java SPI，零 Redis 框架依赖）。
 * <p>
 * {@code ext-member-auth} 提供完整发码与核销实现（Redis Lua / 有界内存）；
 * {@code ext-member-storage} 在单体态复用同一 Bean，在 Cloud 态可基于 {@link MemberSmsKeys} 键规范提供只读核销实现以消除反向 RPC。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-24
 */
public interface MemberSmsOtpStore {

    /**
     * 前置检查目标手机号与来源 IP 是否允许发送验证码（不修改任何频控计数或冷却标记）。
     *
     * @param tenantId        显式定界租户ID
     * @param scene           业务场景
     * @param normalizedPhone 归一化手机号
     * @param clientIp        客户端来源 IP（可空）
     * @param properties      扩展配置属性
     */
    void checkSendAllowed(
            Long tenantId,
            MemberSmsScene scene,
            String normalizedPhone,
            String clientIp,
            SolidExtMemberProperties properties
    );

    /**
     * 原子递增频控计数、写入冷却标记并覆盖存储新验证码与试错次数。
     *
     * @param tenantId        显式定界租户ID
     * @param scene           业务场景
     * @param normalizedPhone 归一化手机号
     * @param clientIp        客户端来源 IP（可空）
     * @param code            本次生成的随机数字验证码
     * @param properties      扩展配置属性
     */
    void issueCode(
            Long tenantId,
            MemberSmsScene scene,
            String normalizedPhone,
            String clientIp,
            String code,
            SolidExtMemberProperties properties
    );

    /**
     * 上游短信外发失败时仅在当前存储值仍等于 {@code expectedCode} 时回滚验证码与冷却标记，
     * 严禁退还已消耗的小时/日防刷配额计数。
     *
     * @param tenantId        显式定界租户ID
     * @param scene           业务场景
     * @param normalizedPhone 归一化手机号
     * @param expectedCode    本次刚写入的验证码
     */
    void rollbackIssuedCode(
            Long tenantId,
            MemberSmsScene scene,
            String normalizedPhone,
            String expectedCode
    );

    /**
     * 原子校验并核销一次性短信验证码：匹配成功立即删除防并发重放，错误则扣减可试次数并在归零时作废本码。
     *
     * @param tenantId        显式定界租户ID
     * @param scene           业务场景
     * @param normalizedPhone 归一化手机号
     * @param submittedCode   用户提交的验证码
     * @return 核销状态枚举
     */
    MemberSmsVerifyStatus verifyAndConsume(
            Long tenantId,
            MemberSmsScene scene,
            String normalizedPhone,
            String submittedCode
    );
}
