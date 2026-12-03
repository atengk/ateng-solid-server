package io.github.atengk.solid.common.spi.extension;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ExtensionMenuMatcher} 扩展菜单三前缀联合识别单元测试。
 *
 * @author Ateng
 * @since 2026-12-03
 */
class ExtensionMenuMatcherTest {

    @Test
    @DisplayName("应当通过路径 /ext/<id>、组件 ext/<id>/ 与权限 ext:<id>: 准确提取并匹配扩展标识")
    void shouldExtractAndMatchThreePrefixesAccurately() {
        assertThat(ExtensionMenuMatcher.extractExtensionId("/ext/file", null, null)).isEqualTo("file");
        assertThat(ExtensionMenuMatcher.extractExtensionId("/ext/notice/inbox", null, null)).isEqualTo("notice");
        assertThat(ExtensionMenuMatcher.extractExtensionId("/ext/job-local?tab=1", null, null))
                .isEqualTo("job-local");
        assertThat(ExtensionMenuMatcher.extractExtensionId(null, "ext/file/index", null)).isEqualTo("file");
        assertThat(ExtensionMenuMatcher.extractExtensionId(null, "/ext/notice/inbox/index", null)).isEqualTo("notice");
        assertThat(ExtensionMenuMatcher.extractExtensionId(null, null, "ext:file:list")).isEqualTo("file");
        assertThat(ExtensionMenuMatcher.extractExtensionId(null, null, "EXT:NOTICE:PUBLISH")).isEqualTo("notice");

        assertThat(ExtensionMenuMatcher.matchesExtension("FILE", "/ext/file", "ext/file/index", "ext:file:list"))
                .isTrue();
        assertThat(ExtensionMenuMatcher.extractExtensionIds("/ext/file", "ext/file/index", "ext:file:list"))
                .containsExactly("file");
        assertThat(ExtensionMenuMatcher.extractExtensionIds("/ext/alpha", "ext/beta/index", "ext:gamma:list"))
                .containsExactly("alpha", "beta", "gamma");
        assertThat(ExtensionMenuMatcher.extractExtensionIds(null, "ext/job-local/run", "ext:job-local:execute"))
                .containsExactly("job-local");
    }

    @Test
    @DisplayName("非扩展路径、相似前缀与不完整特征应当安全忽略不误判")
    void shouldIgnoreNonExtensionOrMalformedPatterns() {
        assertThat(ExtensionMenuMatcher.extractExtensionId("/external/user", "system/user/index", "system:user:list"))
                .isNull();
        assertThat(ExtensionMenuMatcher.extractExtensionId("/extension/file", "external/file/index", "extension:file:list"))
                .isNull();
        assertThat(ExtensionMenuMatcher.extractExtensionId("/ext/", "ext/file", "ext:file")).isNull();
        assertThat(ExtensionMenuMatcher.extractExtensionId("/ext", "ext/", "ext::list")).isNull();
        assertThat(ExtensionMenuMatcher.extractExtensionIds(null, "", "  ")).isEmpty();
        assertThat(ExtensionMenuMatcher.matchesExtension(" ", "/ext/file", null, null)).isFalse();
    }
}
