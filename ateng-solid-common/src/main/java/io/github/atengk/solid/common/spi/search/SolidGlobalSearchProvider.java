package io.github.atengk.solid.common.spi.search;

import java.util.List;

/**
 * 跨扩展全局聚合检索多提供者 SPI，由各业务扩展按自身开关条件注册为 Spring Bean，供聚合检索入口并发无耦合消费。
 * <p>
 * 实现类必须严守三项隔离不变量：
 * 1. 强锁定 {@link SolidGlobalSearchQuery#ownerTenantId()}（绝不受超管跨租户观察态污染）；
 * 2. 在 {@link #isEnabledFor(SolidGlobalSearchContext)} 与 {@link #search(SolidGlobalSearchQuery)} 内复核租户套餐与调用人实时权限；
 * 3. 单类结果严格不超过 {@link SolidGlobalSearchQuery#limit()} 且不得访问 HTTP 请求/Servlet 会话上下文。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-30
 */
public interface SolidGlobalSearchProvider {

    /**
     * 声明本提供者归属的检索类别标识（推荐使用 {@link SolidGlobalSearchCategories} 中的标准常量）。
     *
     * @return 非空检索类别标识
     */
    String getCategory();

    /**
     * 声明聚合展示顺序（数值越小越靠前，默认 {@code 0}）。
     *
     * @return 排序权重
     */
    default int getOrder() {
        return 0;
    }

    /**
     * 判定本提供者是否对当前上下文可见且允许执行检索（默认返回 {@code true}）。
     *
     * @param context 调用上下文（含归属租户、实时权限与已启用扩展集合）
     * @return 允许参与本次检索返回 {@code true}
     */
    default boolean isEnabledFor(SolidGlobalSearchContext context) {
        return true;
    }

    /**
     * 按归属租户、调用人实时权限与关键词执行单类检索。
     *
     * @param query 不可变查询入参（已规范化关键词与条数上限）
     * @return 命中条目列表（无命中时返回空列表，不应返回 {@code null}）
     */
    List<SolidGlobalSearchHit> search(SolidGlobalSearchQuery query);
}
