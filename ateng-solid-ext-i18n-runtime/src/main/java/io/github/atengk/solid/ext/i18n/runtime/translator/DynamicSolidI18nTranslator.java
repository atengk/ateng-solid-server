package io.github.atengk.solid.ext.i18n.runtime.translator;

import io.github.atengk.boot.i18n.template.I18nTemplate;
import io.github.atengk.solid.common.spi.i18n.SolidI18nTranslator;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * 基于 {@link I18nTemplate} 的共享内核动态翻译口 {@link SolidI18nTranslator} 运行时实现。
 *
 * <p>批量翻译单次拉取当前作用域合并快照并在内存中过滤命中键，避免循环查缓存或数据库产生 N+1 开销。</p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class DynamicSolidI18nTranslator implements SolidI18nTranslator {

    private final I18nTemplate i18nTemplate;

    /**
     * 构建动态翻译口实现。
     *
     * @param i18nTemplate 底座国际化模板门面，不能为空
     */
    public DynamicSolidI18nTranslator(I18nTemplate i18nTemplate) {
        this.i18nTemplate = Objects.requireNonNull(i18nTemplate, "i18nTemplate 不能为空");
    }

    @Override
    public boolean isEnabled() {
        return true;
    }

    @Override
    public String translate(String key, String defaultMessage) {
        return translate(key, defaultMessage, null);
    }

    @Override
    public String translate(String key, String defaultMessage, Locale locale) {
        if (!StringUtils.hasText(key)) {
            return defaultMessage;
        }
        String resolved = i18nTemplate.getMessage(key.trim(), null, defaultMessage, locale);
        return StringUtils.hasText(resolved) ? resolved : defaultMessage;
    }

    @Override
    public Map<String, String> translateBatch(Collection<String> keys) {
        return translateBatch(keys, null);
    }

    @Override
    public Map<String, String> translateBatch(Collection<String> keys, Locale locale) {
        if (CollectionUtils.isEmpty(keys)) {
            return Collections.emptyMap();
        }
        Map<String, String> effective = locale == null
                ? i18nTemplate.getEffectiveMessages()
                : i18nTemplate.getEffectiveMessages(locale);
        if (CollectionUtils.isEmpty(effective)) {
            return Collections.emptyMap();
        }
        Map<String, String> matched = new LinkedHashMap<>();
        for (String rawKey : keys) {
            if (!StringUtils.hasText(rawKey)) {
                continue;
            }
            String key = rawKey.trim();
            String value = effective.get(key);
            if (StringUtils.hasText(value)) {
                matched.put(key, value);
            }
        }
        return matched.isEmpty() ? Collections.emptyMap() : Collections.unmodifiableMap(matched);
    }
}
