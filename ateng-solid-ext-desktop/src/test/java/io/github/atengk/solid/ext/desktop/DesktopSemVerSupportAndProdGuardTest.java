package io.github.atengk.solid.ext.desktop;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.mybatisplus.properties.MybatisPlusProperties;
import io.github.atengk.solid.ext.desktop.guard.ExtDesktopProdFailFastGuard;
import io.github.atengk.solid.ext.desktop.properties.SolidExtDesktopProperties;
import io.github.atengk.solid.ext.desktop.result.ExtDesktopResultCode;
import io.github.atengk.solid.ext.desktop.support.DesktopSemVerSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 桌面扩展 SemVer 2.0 语义比较器与生产环境 Fail-Fast 启动守卫离线单元测试。
 *
 * @author Ateng
 * @since 2026-12-30
 */
class DesktopSemVerSupportAndProdGuardTest {

    @Test
    @DisplayName("SemVer 2.0 比较器应准确排序多位数段与预发布标签，并拒绝非法格式")
    void shouldCompareSemVerAccuratelyAndRejectInvalidFormats() {
        assertThat(DesktopSemVerSupport.compare("1.10.0", "1.2.0")).isGreaterThan(0);
        assertThat(DesktopSemVerSupport.compare("1.2.0", "1.2.0-beta.2")).isGreaterThan(0);
        assertThat(DesktopSemVerSupport.compare("1.2.0-beta.10", "1.2.0-beta.2")).isGreaterThan(0);
        assertThat(DesktopSemVerSupport.compare("1.2.0-beta.1", "1.2.0-alpha.9")).isGreaterThan(0);
        assertThat(DesktopSemVerSupport.compare("1.2.0-1", "1.2.0-alpha")).isLessThan(0);
        assertThat(DesktopSemVerSupport.compare("1.2.0", "1.2.0")).isZero();

        assertThatThrownBy(() -> DesktopSemVerSupport.parseRequired("v1.2.0", "版本号"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtDesktopResultCode.DESKTOP_RELEASE_INVALID.getCode());

        assertThatThrownBy(() -> DesktopSemVerSupport.parseRequired("01.2.0", "版本号"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtDesktopResultCode.DESKTOP_RELEASE_INVALID.getCode());

        assertThatThrownBy(() -> DesktopSemVerSupport.parseRequired("1.2.0-01", "版本号"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtDesktopResultCode.DESKTOP_RELEASE_INVALID.getCode());
    }

    @Test
    @DisplayName("生产环境启用 ext-desktop 时应强校验禁 HTTP 下载地址、有效加密密钥与 StringRedisTemplate")
    void shouldEnforceProdFailFastGuardConstraints() {
        SolidExtDesktopProperties props = new SolidExtDesktopProperties();
        props.setEnabled(true);

        MockEnvironment prodEnv = new MockEnvironment().withProperty(
                "ateng.boot.mybatis-plus.crypto.secret-key", "0123456789abcdef0123456789abcdef"
        );
        prodEnv.setActiveProfiles("prod");

        DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();
        beanFactory.registerSingleton("stringRedisTemplate", mock(StringRedisTemplate.class));
        @SuppressWarnings("unchecked")
        ObjectProvider<MybatisPlusProperties> emptyMpProps = mock(ObjectProvider.class);
        when(emptyMpProps.getIfAvailable()).thenReturn(null);

        // 1. 全项达标应放行
        ExtDesktopProdFailFastGuard validGuard = new ExtDesktopProdFailFastGuard(
                props, prodEnv, beanFactory, emptyMpProps
        );
        assertThatCode(validGuard::validate).doesNotThrowAnyException();

        // 2. 开启 allowHttpDownloadUrl 在 prod 必须熔断
        props.setAllowHttpDownloadUrl(true);
        assertThatThrownBy(validGuard::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("allow-http-download-url");
        props.setAllowHttpDownloadUrl(false);

        // 3. 占位符或缺失加密密钥在 prod 必须熔断
        MockEnvironment badKeyEnv = new MockEnvironment().withProperty(
                "ateng.boot.mybatis-plus.crypto.secret-key", "YOUR_CRYPTO_SECRET_KEY"
        );
        badKeyEnv.setActiveProfiles("prod");
        ExtDesktopProdFailFastGuard badKeyGuard = new ExtDesktopProdFailFastGuard(
                props, badKeyEnv, beanFactory, emptyMpProps
        );
        assertThatThrownBy(badKeyGuard::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("secret-key");

        // 4. 缺少 StringRedisTemplate 在 prod 必须熔断
        ExtDesktopProdFailFastGuard noRedisGuard = new ExtDesktopProdFailFastGuard(
                props, prodEnv, new DefaultListableBeanFactory(), emptyMpProps
        );
        assertThatThrownBy(noRedisGuard::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("StringRedisTemplate");

        // 5. 非 prod 环境放行 allowHttpDownloadUrl 且不强求 Redis
        MockEnvironment devEnv = new MockEnvironment();
        devEnv.setActiveProfiles("dev");
        props.setAllowHttpDownloadUrl(true);
        ExtDesktopProdFailFastGuard devGuard = new ExtDesktopProdFailFastGuard(
                props, devEnv, new DefaultListableBeanFactory(), emptyMpProps
        );
        assertThatCode(devGuard::validate).doesNotThrowAnyException();
    }
}
