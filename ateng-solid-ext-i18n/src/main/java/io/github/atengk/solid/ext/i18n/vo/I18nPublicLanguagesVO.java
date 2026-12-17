package io.github.atengk.solid.ext.i18n.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Collections;
import java.util.List;

/**
 * 公开运行态启用语种列表与当前协商结果视图对象。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class I18nPublicLanguagesVO {

    /**
     * 平台当前启用默认语种
     */
    private String defaultLocale;

    /**
     * 本次请求按回退链协商命中的语种
     */
    private String resolvedLocale;

    /**
     * 启用态语种列表
     */
    @Builder.Default
    private List<I18nLanguageVO> languages = Collections.emptyList();
}
