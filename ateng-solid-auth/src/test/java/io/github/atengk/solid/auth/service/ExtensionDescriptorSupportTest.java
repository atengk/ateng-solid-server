package io.github.atengk.solid.auth.service;

import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.system.api.dto.ExtensionDescriptorDTO;
import io.github.atengk.solid.system.api.support.ExtensionDescriptorSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link ExtensionDescriptorSupport} 扩展标识校验、重复检测与登录前元数据防御拷贝单元测试。
 *
 * @author Ateng
 * @since 2026-12-03
 */
class ExtensionDescriptorSupportTest {

    @Test
    @DisplayName("空标识、非法格式或重复 extensionId 应当 Fail-Fast 抛出 IllegalStateException")
    void shouldRejectBlankInvalidFormatAndDuplicateExtensionIds() {
        SolidExtensionDescriptor blankDescriptor = descriptor("   ", false, Map.of());
        assertThatThrownBy(() -> ExtensionDescriptorSupport.toDescriptorList(List.of(blankDescriptor)))
                .isInstanceOf(IllegalStateException.class);

        SolidExtensionDescriptor invalidFormatDescriptor = descriptor("bad_ext", false, Map.of());
        assertThatThrownBy(() -> ExtensionDescriptorSupport.toDescriptorList(List.of(invalidFormatDescriptor)))
                .isInstanceOf(IllegalStateException.class);

        SolidExtensionDescriptor first = descriptor(" Demo-Ext ", false, Map.of());
        SolidExtensionDescriptor duplicate = descriptor("demo-ext", false, Map.of());
        assertThatThrownBy(() -> ExtensionDescriptorSupport.toDescriptorList(List.of(first, duplicate)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("未开启 exposeBeforeLogin 时应当强制抹除登录前元数据，开启时返回不可变防御拷贝")
    void shouldStripMetadataWhenNotExposedBeforeLoginAndCopySafelyWhenExposed() {
        Map<String, Object> rawMutableMap = new LinkedHashMap<>();
        rawMutableMap.put("provider", "sso");

        SolidExtensionDescriptor hidden = descriptor("notice", false, rawMutableMap);
        SolidExtensionDescriptor exposed = descriptor(" Demo-SSO ", true, rawMutableMap);

        List<ExtensionDescriptorDTO> result = ExtensionDescriptorSupport.toDescriptorList(
                Arrays.asList(null, hidden, exposed)
        );
        rawMutableMap.put("provider", "tampered");

        assertThat(result).hasSize(2);
        assertThat(result.get(0).getExtensionId()).isEqualTo("notice");
        assertThat(result.get(0).getBeforeLoginMetadata()).isEmpty();

        assertThat(result.get(1).getExtensionId()).isEqualTo("demo-sso");
        assertThat(result.get(1).getBeforeLoginMetadata()).containsExactlyEntriesOf(Map.of("provider", "sso"));
        assertThatThrownBy(() -> result.get(1).getBeforeLoginMetadata().put("x", "y"))
                .isInstanceOf(UnsupportedOperationException.class);

        assertThat(ExtensionDescriptorSupport.normalizeExtensionIds(
                Arrays.asList(" NOTICE ", null, "  ", "notice", "File")
        )).containsExactly("notice", "file");
    }

    private static SolidExtensionDescriptor descriptor(
            String extensionId,
            boolean exposeBeforeLogin,
            Map<String, Object> metadata
    ) {
        return new SolidExtensionDescriptor() {
            @Override
            public String getExtensionId() {
                return extensionId;
            }

            @Override
            public boolean exposeBeforeLogin() {
                return exposeBeforeLogin;
            }

            @Override
            public Map<String, Object> getBeforeLoginMetadata() {
                return metadata;
            }
        };
    }
}
