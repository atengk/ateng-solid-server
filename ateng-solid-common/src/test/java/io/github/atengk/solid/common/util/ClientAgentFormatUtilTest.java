package io.github.atengk.solid.common.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ClientAgentFormatUtil} 单元测试。
 *
 * @author Ateng
 * @since 2026-11-30
 */
class ClientAgentFormatUtilTest {

    private static final String CHROME_WIN_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/158.0.0.0 Safari/537.36";

    @Test
    @DisplayName("parse 应当解析出带版本号的浏览器与操作系统展示粒度")
    void shouldParseBrowserAndOsWithVersion() {
        ClientAgentFormatUtil.ClientAgentSnapshot snapshot = ClientAgentFormatUtil.parse(CHROME_WIN_UA);

        assertThat(snapshot.browser()).isEqualTo("Chrome 158.0.0.0");
        assertThat(snapshot.os()).isEqualTo("Windows 10/11");
    }

    @Test
    @DisplayName("resolveOrFallback 在存在原始 UA 时应当以带版本号结果覆盖不带版本的短名")
    void shouldPreferParsedUaWithVersionOverShortFallbacks() {
        ClientAgentFormatUtil.ClientAgentSnapshot snapshot =
                ClientAgentFormatUtil.resolveOrFallback(CHROME_WIN_UA, "Chrome", "Windows");

        assertThat(snapshot.browser()).isEqualTo("Chrome 158.0.0.0");
        assertThat(snapshot.os()).isEqualTo("Windows 10/11");
    }

    @Test
    @DisplayName("resolveOrFallback 在 UA 为空或无法识别时应当无损回退且对 null 安全")
    void shouldFallbackWhenUserAgentIsBlankOrUnrecognized() {
        ClientAgentFormatUtil.ClientAgentSnapshot blankSnapshot =
                ClientAgentFormatUtil.resolveOrFallback("   ", "Chrome 131", "Windows 11");
        assertThat(blankSnapshot.browser()).isEqualTo("Chrome 131");
        assertThat(blankSnapshot.os()).isEqualTo("Windows 11");

        ClientAgentFormatUtil.ClientAgentSnapshot nullSnapshot =
                ClientAgentFormatUtil.resolveOrFallback(null, null, null);
        assertThat(nullSnapshot.browser()).isNull();
        assertThat(nullSnapshot.os()).isNull();

        ClientAgentFormatUtil.ClientAgentSnapshot unrecognizedSnapshot =
                ClientAgentFormatUtil.resolveOrFallback("X-Unrecognized-Probe", "CustomAgent", "CustomOS");
        assertThat(unrecognizedSnapshot.browser()).isEqualTo("CustomAgent");
        assertThat(unrecognizedSnapshot.os()).isEqualTo("CustomOS");
    }

    @Test
    @DisplayName("formatClientMetric 应当忽略 Unknown 版本号并按 64 字符上限截断超长指标")
    void shouldHandleUnknownVersionAndTruncateOver64Chars() {
        assertThat(ClientAgentFormatUtil.formatClientMetric("Postman", null)).isEqualTo("Postman");
        assertThat(ClientAgentFormatUtil.formatClientMetric("Postman", "Unknown")).isEqualTo("Postman");
        assertThat(ClientAgentFormatUtil.formatClientMetric("  ", "1.0")).isEqualTo("Unknown");

        String longName = "VeryLongBrowserEngineNameForAuditColumnLengthBoundaryValidationCheck";
        String formatted = ClientAgentFormatUtil.formatClientMetric(longName, "99.0.1");
        assertThat(formatted).hasSize(ClientAgentFormatUtil.MAX_CLIENT_METRIC_LENGTH);

        ClientAgentFormatUtil.ClientAgentSnapshot fallbackTruncated =
                ClientAgentFormatUtil.resolveOrFallback(null, longName, longName);
        assertThat(fallbackTruncated.browser()).hasSize(ClientAgentFormatUtil.MAX_CLIENT_METRIC_LENGTH);
        assertThat(fallbackTruncated.os()).hasSize(ClientAgentFormatUtil.MAX_CLIENT_METRIC_LENGTH);
    }
}
