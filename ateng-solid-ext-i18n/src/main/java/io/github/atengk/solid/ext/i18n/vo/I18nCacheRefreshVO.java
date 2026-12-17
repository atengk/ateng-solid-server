package io.github.atengk.solid.ext.i18n.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 手动刷新多语言缓存并广播集群失效结果视图对象。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class I18nCacheRefreshVO {

    /**
     * 指定刷新的语种标签（全量刷新时为 {@code null}）
     */
    private String localeCode;

    /**
     * 实际刷新的启用语种数量
     */
    private int refreshedLanguages;

    /**
     * 参与预热刷新的非平台活跃租户数量
     */
    private int refreshedTenants;

    /**
     * 实际刷新的 {@code (scope, locale)} 桶数量
     */
    private int refreshedBuckets;

    /**
     * 当前宿主是否启用可写共享 L2 缓存
     */
    private boolean l2Writable;

    /**
     * 刷新完成时间
     */
    private LocalDateTime refreshedAt;
}
