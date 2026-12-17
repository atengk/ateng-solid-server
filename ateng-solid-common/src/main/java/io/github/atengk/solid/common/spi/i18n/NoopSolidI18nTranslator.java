package io.github.atengk.solid.common.spi.i18n;

import java.util.Collection;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;

/**
 * {@link SolidI18nTranslator} 的默认空操作降级实现，确保 {@code ext-i18n} 未装配、停用或被物理裁剪时零开销原样回退原文。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class NoopSolidI18nTranslator implements SolidI18nTranslator {

    @Override
    public boolean isEnabled() {
        return false;
    }

    @Override
    public String translate(String key, String defaultMessage) {
        return defaultMessage;
    }

    @Override
    public String translate(String key, String defaultMessage, Locale locale) {
        return defaultMessage;
    }

    @Override
    public Map<String, String> translateBatch(Collection<String> keys) {
        return Collections.emptyMap();
    }

    @Override
    public Map<String, String> translateBatch(Collection<String> keys, Locale locale) {
        return Collections.emptyMap();
    }
}
