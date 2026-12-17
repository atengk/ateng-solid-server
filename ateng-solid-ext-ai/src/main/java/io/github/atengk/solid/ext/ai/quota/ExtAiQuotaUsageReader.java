package io.github.atengk.solid.ext.ai.quota;

/**
 * {@code ext-ai} 配额使用量读取扩展接口，在复用 {@code ateng-boot-ai} 底层请求/Token 桶的基础上
 * 补齐用户月度请求次数与月度 Token 消耗量读取能力。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public interface ExtAiQuotaUsageReader {

    /**
     * 读取指定租户下目标用户在当前自然月已累计的请求次数。
     *
     * @param tenantId 租户主键字符串
     * @param userId   用户主键字符串
     * @return 当月请求次数
     */
    long getUserMonthlyRequests(String tenantId, String userId);

    /**
     * 读取指定租户下目标用户在当前自然月已累计消耗的 Token 总数。
     *
     * @param tenantId 租户主键字符串
     * @param userId   用户主键字符串
     * @return 当月 Token 总数
     */
    long getUserMonthlyTokens(String tenantId, String userId);
}
