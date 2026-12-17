package io.github.atengk.solid.ext.document.guard;

import io.github.atengk.boot.document.exception.DocumentFontException;
import io.github.atengk.boot.document.font.DocumentFontResolver;
import io.github.atengk.boot.document.font.FontResolutionTier;
import io.github.atengk.boot.document.font.ResolvedFont;
import io.github.atengk.solid.ext.document.properties.SolidExtDocumentProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link ExtDocumentProdFailFastGuard} 生产环境三项硬守卫 Fail-Fast 单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class ExtDocumentProdFailFastGuardTest {

    @Test
    @DisplayName("prod 全部合规（可用 CJK 字体、合法内网 Gotenberg 地址、Redis 就绪）时放行；非 prod 或关闭态跳过校验")
    void shouldPassWhenProdCompliantOrNonProdOrDisabled() {
        SolidExtDocumentProperties prodProps = compliantProdProps();
        prodProps.getGotenberg().setEnabled(true);
        prodProps.getGotenberg().setBaseUrl("http://gotenberg:3000");

        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");

        ExtDocumentProdFailFastGuard prodGuard = new ExtDocumentProdFailFastGuard(
                prodProps, prodEnv, redisBeanFactory(), availableFontProvider()
        );
        assertThatCode(prodGuard::afterSingletonsInstantiated).doesNotThrowAnyException();

        SolidExtDocumentProperties devProps = new SolidExtDocumentProperties();
        devProps.setEnabled(true);
        devProps.getGotenberg().setEnabled(true);
        devProps.getGotenberg().setBaseUrl("http://user:pass@localhost:3000");
        MockEnvironment devEnv = new MockEnvironment();
        devEnv.setActiveProfiles("dev");
        assertThatCode(() -> new ExtDocumentProdFailFastGuard(
                devProps, devEnv, new StaticListableBeanFactory(), missingFontProvider()
        ).validate()).doesNotThrowAnyException();

        SolidExtDocumentProperties offProps = new SolidExtDocumentProperties();
        offProps.setEnabled(false);
        assertThatCode(() -> new ExtDocumentProdFailFastGuard(
                offProps, prodEnv, new StaticListableBeanFactory(), missingFontProvider()
        ).validate()).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("prod 宿主机缺失可用 CJK 中文字体时直接 Fail-Fast 阻断启动")
    void shouldFailInProdWhenCjkFontUnavailable() {
        SolidExtDocumentProperties props = compliantProdProps();
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("production");

        ExtDocumentProdFailFastGuard guard = new ExtDocumentProdFailFastGuard(
                props, env, redisBeanFactory(), missingFontProvider()
        );
        assertThatThrownBy(guard::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("CJK");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            "   ",
            "ftp://gotenberg:3000",
            "http://user:secret@gotenberg:3000",
            "https://admin@10.0.0.5:3000",
            "http://gotenberg:3000?token=abc",
            "http://gotenberg:3000#frag",
            "YOUR_GOTENBERG_URL",
            "${SOLID_DOCUMENT_GOTENBERG_URL}"
    })
    @DisplayName("prod 开启 Gotenberg 且地址含明文凭据、占位符或协议非法时直接阻断启动")
    void shouldFailInProdOnInvalidOrCredentialGotenbergUrl(String invalidUrl) {
        SolidExtDocumentProperties props = compliantProdProps();
        props.getGotenberg().setEnabled(true);
        props.getGotenberg().setBaseUrl(invalidUrl);
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod");

        ExtDocumentProdFailFastGuard guard = new ExtDocumentProdFailFastGuard(
                props, env, redisBeanFactory(), availableFontProvider()
        );
        assertThatThrownBy(guard::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("gotenberg.base-url");
    }

    @Test
    @DisplayName("prod 缺失 StringRedisTemplate Bean 时直接阻断启动")
    void shouldFailInProdWhenRedisMissing() {
        SolidExtDocumentProperties props = compliantProdProps();
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod");

        ExtDocumentProdFailFastGuard guard = new ExtDocumentProdFailFastGuard(
                props, env, new StaticListableBeanFactory(), availableFontProvider()
        );
        assertThatThrownBy(guard::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("StringRedisTemplate");
    }

    private static SolidExtDocumentProperties compliantProdProps() {
        SolidExtDocumentProperties props = new SolidExtDocumentProperties();
        props.setEnabled(true);
        props.getGotenberg().setEnabled(false);
        return props;
    }

    private static StaticListableBeanFactory redisBeanFactory() {
        StaticListableBeanFactory factory = new StaticListableBeanFactory();
        factory.addBean("stringRedisTemplate", mock(StringRedisTemplate.class));
        return factory;
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<DocumentFontResolver> availableFontProvider() {
        DocumentFontResolver resolver = mock(DocumentFontResolver.class);
        when(resolver.resolveFont()).thenReturn(
                new ResolvedFont("SimSun", FontResolutionTier.CONFIG, "/fonts/simsun.ttf", null, new byte[0], false)
        );
        ObjectProvider<DocumentFontResolver> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(resolver);
        return provider;
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<DocumentFontResolver> missingFontProvider() {
        DocumentFontResolver resolver = mock(DocumentFontResolver.class);
        when(resolver.resolveFont()).thenThrow(new DocumentFontException("未找到可用中文字体"));
        ObjectProvider<DocumentFontResolver> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(resolver);
        return provider;
    }
}
