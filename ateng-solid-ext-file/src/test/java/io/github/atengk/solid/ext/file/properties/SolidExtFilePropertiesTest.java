package io.github.atengk.solid.ext.file.properties;

import io.github.atengk.solid.ext.file.enums.ExtFileUploadMode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link SolidExtFileProperties} 启动期 Fail-Fast 安全校验单元测试。
 *
 * @author Ateng
 * @since 2026-12-04
 */
class SolidExtFilePropertiesTest {

    @Test
    @DisplayName("默认配置应当默认关闭且通过全部边界校验")
    void shouldAcceptDefaultSafeProperties() {
        SolidExtFileProperties props = new SolidExtFileProperties();
        props.afterPropertiesSet();

        assertThat(props.isEnabled()).isFalse();
        assertThat(props.getUploadMode()).isEqualTo(ExtFileUploadMode.AUTO);
        assertThat(props.resolveNormalizedAllowedExtensions()).hasSize(21);
        assertThat(props.getSyncHashVerifyMaxSize()).isEqualTo(DataSize.ofMegabytes(50));
        assertThat(props.getShareDefaultExpireDays()).isEqualTo(7);
        assertThat(props.getShareMaxExpireDays()).isEqualTo(30);
        assertThat(props.isShareAllowPermanent()).isFalse();
        assertThat(props.getShareMaxDownloadsCap()).isEqualTo(10_000);
        assertThat(props.getShareDownloadUrlTtl()).isEqualTo(Duration.ofMinutes(3));
        assertThat(props.getShareVerifyMaxFailures()).isEqualTo(5);
        assertThat(props.getShareVerifyLockDuration()).isEqualTo(Duration.ofMinutes(15));
    }

    @Test
    @DisplayName("允许扩展名列表混入 svg/html/exe 等高危类型或非法 publicBaseUrl 时应当 Fail-Fast 拒绝启动")
    void shouldFailFastOnDangerousExtensionsAndInvalidUrls() {
        SolidExtFileProperties dangerousSvg = new SolidExtFileProperties();
        dangerousSvg.setAllowedExtensions(List.of("png", ".SVG"));
        assertThatThrownBy(dangerousSvg::afterPropertiesSet)
                .isInstanceOf(IllegalArgumentException.class);

        SolidExtFileProperties dangerousHtml = new SolidExtFileProperties();
        dangerousHtml.setAllowedExtensions(List.of("jpg", "html"));
        assertThatThrownBy(dangerousHtml::afterPropertiesSet)
                .isInstanceOf(IllegalArgumentException.class);

        SolidExtFileProperties badUrl = new SolidExtFileProperties();
        badUrl.setPublicBaseUrl("ftp://cdn.example.com");
        assertThatThrownBy(badUrl::afterPropertiesSet)
                .isInstanceOf(IllegalArgumentException.class);

        SolidExtFileProperties badTtl = new SolidExtFileProperties();
        badTtl.setSessionTtl(Duration.ofMinutes(10));
        badTtl.setPresignedUploadTtl(Duration.ofMinutes(20));
        assertThatThrownBy(badTtl::afterPropertiesSet)
                .isInstanceOf(IllegalArgumentException.class);

        SolidExtFileProperties badPreviewSize = new SolidExtFileProperties();
        badPreviewSize.setTextPreviewMaxSize(DataSize.ofMegabytes(11));
        assertThatThrownBy(badPreviewSize::afterPropertiesSet)
                .isInstanceOf(IllegalArgumentException.class);

        SolidExtFileProperties badShareDays = new SolidExtFileProperties();
        badShareDays.setShareDefaultExpireDays(15);
        badShareDays.setShareMaxExpireDays(7);
        assertThatThrownBy(badShareDays::afterPropertiesSet)
                .isInstanceOf(IllegalArgumentException.class);

        SolidExtFileProperties badShareTtl = new SolidExtFileProperties();
        badShareTtl.setShareDownloadUrlTtl(Duration.ofHours(2));
        assertThatThrownBy(badShareTtl::afterPropertiesSet)
                .isInstanceOf(IllegalArgumentException.class);

        SolidExtFileProperties badVerifyFailures = new SolidExtFileProperties();
        badVerifyFailures.setShareVerifyMaxFailures(0);
        assertThatThrownBy(badVerifyFailures::afterPropertiesSet)
                .isInstanceOf(IllegalArgumentException.class);
    }
}
