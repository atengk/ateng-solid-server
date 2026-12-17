package io.github.atengk.solid.ext.i18n.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Collections;
import java.util.Map;

/**
 * 按目标语种与分类统计缺失译文数量视图对象（驱动多语言管理页签缺失计数徽标）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class I18nMissingSummaryVO {

    /**
     * 目标语种标签
     */
    private String targetLocale;

    /**
     * 基准对照语种标签
     */
    private String baseLocale;

    /**
     * 缺失译文总数
     */
    private long totalMissing;

    /**
     * 按 5 类分类（UI / ERROR / MENU / DICT / ENUM）汇总的缺失数量映射
     */
    @Builder.Default
    private Map<String, Long> byCategory = Collections.emptyMap();
}
