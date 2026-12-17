package io.github.atengk.solid.ext.i18n.loader;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.github.atengk.boot.i18n.broadcaster.I18nInvalidationBroadcaster;
import io.github.atengk.boot.i18n.cache.I18nL2CacheStore;
import io.github.atengk.boot.i18n.core.DynamicMessageSource;
import io.github.atengk.solid.ext.i18n.entity.ExtI18nLanguage;
import io.github.atengk.solid.ext.i18n.entity.ExtI18nMessage;
import io.github.atengk.solid.ext.i18n.mapper.ExtI18nLanguageMapper;
import io.github.atengk.solid.ext.i18n.mapper.ExtI18nMessageMapper;
import io.github.atengk.solid.ext.i18n.runtime.cache.ReadOnlyRedisI18nL2CacheStore;
import io.github.atengk.solid.ext.i18n.runtime.properties.SolidExtI18nProperties;
import io.github.atengk.solid.ext.i18n.service.I18nCacheRefreshService;
import io.github.atengk.solid.ext.i18n.support.I18nCacheSyncSupport;
import io.github.atengk.solid.ext.i18n.vo.I18nCacheRefreshVO;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link DbI18nMessageLoader}、{@link I18nCacheSyncSupport}、{@link ExtI18nWarmupRunner} 与
 * {@link I18nCacheRefreshService} 单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class ExtI18nWarmupAndCacheSyncTest {

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, ExtI18nLanguage.class);
        TableInfoHelper.initTableInfo(assistant, ExtI18nMessage.class);
    }

    @Test
    @DisplayName("DbI18nMessageLoader 在非法作用域、停用语种或无词条时返回空 Map")
    void shouldLoadOnlyEnabledLanguageAndMessages() {
        ExtI18nLanguageMapper langMapper = mock(ExtI18nLanguageMapper.class);
        ExtI18nMessageMapper msgMapper = mock(ExtI18nMessageMapper.class);
        DbI18nMessageLoader loader = new DbI18nMessageLoader(langMapper, msgMapper);

        assertThat(loader.loadMessages("bad", Locale.US)).isEmpty();
        assertThat(loader.loadMessages("-1", Locale.US)).isEmpty();

        ExtI18nLanguage disabled = new ExtI18nLanguage();
        disabled.setLocaleCode("en-US");
        disabled.setStatus(1);
        when(langMapper.selectOne(any())).thenReturn(disabled);
        assertThat(loader.loadMessages("0", Locale.US)).isEmpty();

        ExtI18nLanguage enabled = new ExtI18nLanguage();
        enabled.setLocaleCode("en-US");
        enabled.setStatus(0);
        when(langMapper.selectOne(any())).thenReturn(enabled);

        ExtI18nMessage msg = new ExtI18nMessage();
        msg.setMessageKey("ui.login.title");
        msg.setMessageValue("Sign In");
        when(msgMapper.selectList(any())).thenReturn(List.of(msg));

        assertThat(loader.loadMessages("0", Locale.US)).containsEntry("ui.login.title", "Sign In");
    }

    @Test
    @DisplayName("可写 L2 下预热与手动刷新应填充平台及活跃租户桶并广播 (null, null) 不调用 evictAll")
    void shouldWarmupBucketsAndBroadcastWithoutEvictingL2() {
        ExtI18nLanguageMapper langMapper = mock(ExtI18nLanguageMapper.class);
        ExtI18nMessageMapper msgMapper = mock(ExtI18nMessageMapper.class);
        DbI18nMessageLoader loader = mock(DbI18nMessageLoader.class);
        I18nL2CacheStore writableL2 = mock(I18nL2CacheStore.class);
        DynamicMessageSource messageSource = mock(DynamicMessageSource.class);
        I18nInvalidationBroadcaster broadcaster = mock(I18nInvalidationBroadcaster.class);

        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("l2", writableL2);
        beanFactory.addBean("ms", messageSource);
        beanFactory.addBean("broadcaster", broadcaster);

        I18nCacheSyncSupport cacheSync = new I18nCacheSyncSupport(
                loader,
                beanFactory.getBeanProvider(I18nL2CacheStore.class),
                beanFactory.getBeanProvider(DynamicMessageSource.class),
                beanFactory.getBeanProvider(I18nInvalidationBroadcaster.class)
        );

        ExtI18nLanguage en = new ExtI18nLanguage();
        en.setLocaleCode("en-US");
        en.setStatus(0);
        when(langMapper.selectList(any())).thenReturn(List.of(en));
        when(msgMapper.selectDistinctActiveTenantIds()).thenReturn(List.of(200L));
        when(loader.loadMessages("0", Locale.US)).thenReturn(Map.of("ui.login.title", "Sign In"));
        when(loader.loadMessages("200", Locale.US)).thenReturn(Map.of("ui.login.title", "Acme Sign In"));

        SolidExtI18nProperties props = new SolidExtI18nProperties();
        props.setEnabled(true);
        props.setWarmupOnStartup(true);

        ExtI18nWarmupRunner runner = new ExtI18nWarmupRunner(props, langMapper, msgMapper, cacheSync);
        runner.runWarmupSafely();

        verify(writableL2).put("0", "en-US", Map.of("ui.login.title", "Sign In"));
        verify(writableL2).put("200", "en-US", Map.of("ui.login.title", "Acme Sign In"));
        verify(writableL2, never()).evictAll();
        verify(messageSource).invalidateLocal(null, null);
        verify(broadcaster).broadcast(null, null);

        I18nCacheRefreshService refreshService = new I18nCacheRefreshService(langMapper, msgMapper, cacheSync);
        I18nCacheRefreshVO vo = refreshService.refresh(null);
        assertThat(vo.getRefreshedLanguages()).isEqualTo(1);
        assertThat(vo.getRefreshedTenants()).isEqualTo(1);
        assertThat(vo.getRefreshedBuckets()).isEqualTo(2);
        assertThat(vo.isL2Writable()).isTrue();
    }

    @Test
    @DisplayName("只读 L2 消费壳或未配置 Redis 时应判定 l2Writable=false 并静默跳过预热")
    void shouldTreatReadOnlyL2AsNotWritableAndSkipWarmup() {
        DbI18nMessageLoader loader = mock(DbI18nMessageLoader.class);
        ReadOnlyRedisI18nL2CacheStore readOnly = new ReadOnlyRedisI18nL2CacheStore(mock(I18nL2CacheStore.class));
        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("l2", readOnly);

        I18nCacheSyncSupport cacheSync = new I18nCacheSyncSupport(
                loader,
                beanFactory.getBeanProvider(I18nL2CacheStore.class),
                beanFactory.getBeanProvider(DynamicMessageSource.class),
                beanFactory.getBeanProvider(I18nInvalidationBroadcaster.class)
        );
        assertThat(cacheSync.isWritableL2Available()).isFalse();

        ExtI18nWarmupRunner runner = new ExtI18nWarmupRunner(
                new SolidExtI18nProperties(),
                mock(ExtI18nLanguageMapper.class),
                mock(ExtI18nMessageMapper.class),
                cacheSync
        );
        runner.onApplicationEvent(null);
    }
}
