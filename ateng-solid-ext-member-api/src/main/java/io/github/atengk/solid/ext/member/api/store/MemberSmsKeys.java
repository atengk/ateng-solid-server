package io.github.atengk.solid.ext.member.api.store;

import io.github.atengk.solid.ext.member.api.enums.MemberSmsScene;

/**
 * C 端会员短信验证码与防刷频控逻辑键规范工具类（纯 JDK 实现，零 Redis 依赖）。
 * <p>
 * 保证 {@code ext-member-auth} 与 {@code ext-member-storage}（Cloud 态共享 Redis 只读核销）使用完全一致的键空间。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-24
 */
public final class MemberSmsKeys {

    private static final String PREFIX = "member:sms:";

    private MemberSmsKeys() {
    }

    /**
     * 构造验证码主体存储键：{@code member:sms:{scene}:{tenantId}:{phone}}。
     *
     * @param scene           业务场景
     * @param tenantId        显式定界非负租户ID
     * @param normalizedPhone 归一化手机号
     * @return 逻辑键名
     */
    public static String codeKey(MemberSmsScene scene, Long tenantId, String normalizedPhone) {
        return PREFIX + requireScene(scene).keySegment()
                + ":" + requireTenantId(tenantId)
                + ":" + requireText(normalizedPhone, "normalizedPhone");
    }

    /**
     * 构造同号同场景发送冷却键：{@code member:sms:cooldown:{scene}:{tenantId}:{phone}}。
     *
     * @param scene           业务场景
     * @param tenantId        显式定界非负租户ID
     * @param normalizedPhone 归一化手机号
     * @return 冷却键名
     */
    public static String cooldownKey(MemberSmsScene scene, Long tenantId, String normalizedPhone) {
        return PREFIX + "cooldown:" + requireScene(scene).keySegment()
                + ":" + requireTenantId(tenantId)
                + ":" + requireText(normalizedPhone, "normalizedPhone");
    }

    /**
     * 构造手机号小时级频控计数键：{@code member:sms:rate:phone:hour:{tenantId}:{phone}:{hourBucket}}。
     *
     * @param tenantId        显式定界非负租户ID
     * @param normalizedPhone 归一化手机号
     * @param hourBucket      小时时间桶标识（如 {@code 2026122421}）
     * @return 频控键名
     */
    public static String phoneHourlyRateKey(Long tenantId, String normalizedPhone, String hourBucket) {
        return PREFIX + "rate:phone:hour:" + requireTenantId(tenantId)
                + ":" + requireText(normalizedPhone, "normalizedPhone")
                + ":" + requireText(hourBucket, "hourBucket");
    }

    /**
     * 构造手机号日级频控计数键：{@code member:sms:rate:phone:day:{tenantId}:{phone}:{dayBucket}}。
     *
     * @param tenantId        显式定界非负租户ID
     * @param normalizedPhone 归一化手机号
     * @param dayBucket       日时间桶标识（如 {@code 20261224}）
     * @return 频控键名
     */
    public static String phoneDailyRateKey(Long tenantId, String normalizedPhone, String dayBucket) {
        return PREFIX + "rate:phone:day:" + requireTenantId(tenantId)
                + ":" + requireText(normalizedPhone, "normalizedPhone")
                + ":" + requireText(dayBucket, "dayBucket");
    }

    /**
     * 构造来源 IP 小时级频控计数键：{@code member:sms:rate:ip:hour:{tenantId}:{ip}:{hourBucket}}。
     *
     * @param tenantId   显式定界非负租户ID
     * @param clientIp   归一化客户端 IP
     * @param hourBucket 小时时间桶标识
     * @return 频控键名
     */
    public static String ipHourlyRateKey(Long tenantId, String clientIp, String hourBucket) {
        return PREFIX + "rate:ip:hour:" + requireTenantId(tenantId)
                + ":" + requireText(clientIp, "clientIp")
                + ":" + requireText(hourBucket, "hourBucket");
    }

    /**
     * 构造来源 IP 日级频控计数键：{@code member:sms:rate:ip:day:{tenantId}:{ip}:{dayBucket}}。
     *
     * @param tenantId  显式定界非负租户ID
     * @param clientIp  归一化客户端 IP
     * @param dayBucket 日时间桶标识
     * @return 频控键名
     */
    public static String ipDailyRateKey(Long tenantId, String clientIp, String dayBucket) {
        return PREFIX + "rate:ip:day:" + requireTenantId(tenantId)
                + ":" + requireText(clientIp, "clientIp")
                + ":" + requireText(dayBucket, "dayBucket");
    }

    private static MemberSmsScene requireScene(MemberSmsScene scene) {
        if (scene == null) {
            throw new IllegalArgumentException("MemberSmsScene 不能为空");
        }
        return scene;
    }

    private static Long requireTenantId(Long tenantId) {
        if (tenantId == null || tenantId < 0) {
            throw new IllegalArgumentException("tenantId 必须为非负整数");
        }
        return tenantId;
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " 不能为空");
        }
        return value.trim();
    }
}
