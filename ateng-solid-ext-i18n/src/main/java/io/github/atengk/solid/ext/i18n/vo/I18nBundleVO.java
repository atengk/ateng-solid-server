package io.github.atengk.solid.ext.i18n.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Collections;
import java.util.Map;

/**
 * 公开前端 {@code UI} 语言包响应视图对象（仅含 {@code UI} 分类启用词条）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class I18nBundleVO {

    /**
     * 本次协商命中的语种标签
     */
    private String locale;

    /**
     * 平台当前启用默认语种
     */
    private String defaultLocale;

    /**
     * 实际生效的工作租户主键（匿名或失效租户回退为 {@code 0}）
     */
    private Long tenantId;

    /**
     * 当前响应内容对应的强 {@code ETag}（纳入租户、语种与内容摘要）
     */
    private String etag;

    /**
     * 扁平化公开 {@code UI} 词条映射
     */
    @Builder.Default
    private Map<String, String> messages = Collections.emptyMap();
}
