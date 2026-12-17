package io.github.atengk.solid.ext.i18n.runtime.cache;

import io.github.atengk.boot.i18n.cache.I18nL2CacheStore;
import io.github.atengk.boot.i18n.core.DynamicMessageSource;
import io.github.atengk.boot.i18n.properties.I18nProperties;
import io.github.atengk.boot.i18n.spi.NoOpI18nMessageLoader;
import io.github.atengk.solid.ext.i18n.runtime.scope.TenantAwareI18nScopeResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link ReadOnlyRedisI18nL2CacheStore} 只读语义与防 {@code __ATENG_I18N_EMPTY__} 空哨兵投毒单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class ReadOnlyRedisI18nL2CacheStoreTest {

    @Test
    @DisplayName("只读 L2 适配器应仅委托读操作并将全部写入与驱逐方法执行为 no-op")
    void shouldDelegateReadsAndIgnoreAllMutations() {
        I18nL2CacheStore delegate = mock(I18nL2CacheStore.class);
        I18nL2CacheStore.L2LookupResult hit = I18nL2CacheStore.L2LookupResult.hit(Map.of("ui.login.title", "Sign In"));
        when(delegate.get("0", "en-US")).thenReturn(hit);
        when(delegate.get("10", "en-US")).thenReturn(null);

        ReadOnlyRedisI18nL2CacheStore readOnly = new ReadOnlyRedisI18nL2CacheStore(delegate);

        assertThat(readOnly.get("0", "en-US")).isEqualTo(hit);
        assertThat(readOnly.get("10", "en-US").hit()).isFalse();

        readOnly.put("0", "en-US", Map.of("k", "v"));
        readOnly.evict("0", "en-US");
        readOnly.evictScope("0");
        readOnly.evictLocale("en-US");
        readOnly.evictAll();

        verify(delegate, never()).put(anyString(), anyString(), anyMap());
        verify(delegate, never()).evict(anyString(), anyString());
        verify(delegate, never()).evictScope(anyString());
        verify(delegate, never()).evictLocale(anyString());
        verify(delegate, never()).evictAll();
    }

    @Test
    @DisplayName("组合 DynamicMessageSource 与 NoOpLoader 在 L2 未命中时严禁向共享 Redis 回写空哨兵")
    void shouldPreventEmptySentinelPoisoningOnL2Miss() {
        I18nL2CacheStore delegate = mock(I18nL2CacheStore.class);
        when(delegate.get("0", "en-US")).thenReturn(I18nL2CacheStore.L2LookupResult.miss());

        ReadOnlyRedisI18nL2CacheStore readOnly = new ReadOnlyRedisI18nL2CacheStore(delegate);
        I18nProperties props = new I18nProperties();
        props.setDefaultScope("0");
        props.setDefaultLocale(Locale.SIMPLIFIED_CHINESE);

        DynamicMessageSource messageSource = new DynamicMessageSource(
                new NoOpI18nMessageLoader(),
                new TenantAwareI18nScopeResolver(),
                props,
                readOnly
        );

        String resolved = messageSource.getMessage("ui.login.title", null, "Sign In", Locale.US);

        assertThat(resolved).isEqualTo("Sign In");
        verify(delegate).get("0", "en-US");
        verify(delegate, never()).put(anyString(), anyString(), anyMap());
    }
}
