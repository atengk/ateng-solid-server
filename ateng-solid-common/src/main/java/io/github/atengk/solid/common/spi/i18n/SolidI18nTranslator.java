package io.github.atengk.solid.common.spi.i18n;

import java.util.Collection;
import java.util.Locale;
import java.util.Map;

/**
 * 共享公共域动态国际化翻译口 SPI，供内核读侧边缘与业务模块在不依赖 {@code ateng-boot-i18n}、Servlet、ORM 或 Dubbo 的前提下按需消费动态译文。
 *
 * <p>当 {@code ext-i18n} 未装配、已停用或被物理裁剪时，默认由 {@link NoopSolidI18nTranslator} 兜底提供无副作用原样回退实现。</p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
public interface SolidI18nTranslator {

    /**
     * 判断当前运行时动态翻译能力是否已启用且可对外提供译文查询。
     *
     * @return {@code true} 表示已启用真实翻译实现；默认返回 {@code false}，调用方应直接跳过批量收集与拷贝开销
     */
    default boolean isEnabled() {
        return false;
    }

    /**
     * 按当前请求或上下文默认语种翻译单个词条键。
     *
     * @param key            词条键，为 {@code null} 或空白时直接回退 {@code defaultMessage}
     * @param defaultMessage 未命中译文、翻译禁用或入参无效时的回退文案，允许为 {@code null}
     * @return 命中且非空白时返回译文，否则原样返回 {@code defaultMessage}
     */
    String translate(String key, String defaultMessage);

    /**
     * 按指定语种翻译单个词条键。
     *
     * @param key            词条键，为 {@code null} 或空白时直接回退 {@code defaultMessage}
     * @param defaultMessage 未命中译文、翻译禁用或入参无效时的回退文案，允许为 {@code null}
     * @param locale         目标语种；为 {@code null} 时按当前上下文默认语种解析
     * @return 命中且非空白时返回译文，否则原样返回 {@code defaultMessage}
     */
    String translate(String key, String defaultMessage, Locale locale);

    /**
     * 按当前请求或上下文默认语种批量翻译词条键集合（单次批量读取以规避 N+1 查询）。
     *
     * @param keys 词条键集合，允许为 {@code null} 或空集合
     * @return 仅包含命中且非空白译文的键值映射；无匹配、入参为空或翻译禁用时统一返回空 Map，严禁返回 {@code null}
     */
    Map<String, String> translateBatch(Collection<String> keys);

    /**
     * 按指定语种批量翻译词条键集合（单次批量读取以规避 N+1 查询）。
     *
     * @param keys   词条键集合，允许为 {@code null} 或空集合
     * @param locale 目标语种；为 {@code null} 时按当前上下文默认语种解析
     * @return 仅包含命中且非空白译文的键值映射；无匹配、入参为空或翻译禁用时统一返回空 Map，严禁返回 {@code null}
     */
    Map<String, String> translateBatch(Collection<String> keys, Locale locale);
}
