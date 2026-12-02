package io.github.atengk.solid.cloud.auth.extension;

import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.system.api.dto.ExtensionDescriptorDTO;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link CloudExtensionCatalogProvider} 短 TTL 缓存、跨壳并集归并与门禁异常降级单元测试。
 *
 * @author Ateng
 * @since 2026-12-03
 */
class CloudExtensionCatalogProviderTest {

    @Test
    @DisplayName("远端扩展列表成功响应应当在 60s TTL 内命中缓存，过期后自动刷新")
    void shouldCacheRemoteExtensionsWithinTtlAndRefreshAfterExpiration() {
        AtomicLong clockNanos = new AtomicLong(1_000_000L);
        RemoteExtensionService remoteExtensionService = mock(RemoteExtensionService.class);
        when(remoteExtensionService.listSystemExtensions())
                .thenReturn(List.of(ExtensionDescriptorDTO.builder().extensionId("file").build()))
                .thenReturn(List.of(
                        ExtensionDescriptorDTO.builder().extensionId("file").build(),
                        ExtensionDescriptorDTO.builder().extensionId("notice").build()
                ));

        @SuppressWarnings("unchecked")
        ObjectProvider<SolidExtensionDescriptor> emptyProvider = mock(ObjectProvider.class);
        when(emptyProvider.iterator()).thenAnswer(ignored -> Stream.<SolidExtensionDescriptor>empty().iterator());

        CloudExtensionCatalogProvider provider = new CloudExtensionCatalogProvider(
                emptyProvider,
                remoteExtensionService,
                Duration.ofSeconds(60),
                clockNanos::get
        );

        assertThat(provider.listAllDescriptors())
                .extracting(ExtensionDescriptorDTO::getExtensionId)
                .containsExactly("file");
        clockNanos.addAndGet(Duration.ofSeconds(59).toNanos());
        assertThat(provider.listAllDescriptors())
                .extracting(ExtensionDescriptorDTO::getExtensionId)
                .containsExactly("file");
        verify(remoteExtensionService, times(1)).listSystemExtensions();

        clockNanos.addAndGet(Duration.ofSeconds(1).toNanos());
        assertThat(provider.listAllDescriptors())
                .extracting(ExtensionDescriptorDTO::getExtensionId)
                .containsExactly("file", "notice");
        verify(remoteExtensionService, times(2)).listSystemExtensions();
    }

    @Test
    @DisplayName("跨壳合并应当安全过滤 null 并归并同 extensionId 元数据，门禁裁决应当清洗平台短路与 Fail-Closed 异常")
    void shouldMergeSameIdSafelyAndHandleTenantGatingContract() {
        RemoteExtensionService remoteExtensionService = mock(RemoteExtensionService.class);
        when(remoteExtensionService.listSystemExtensions()).thenReturn(Arrays.asList(
                null,
                ExtensionDescriptorDTO.builder().extensionId("   ").build(),
                ExtensionDescriptorDTO.builder()
                        .extensionId(" Auth-Demo ")
                        .exposeBeforeLogin(false)
                        .beforeLoginMetadata(Map.of("remoteKey", "v2"))
                        .tenantPackageGated(true)
                        .build(),
                ExtensionDescriptorDTO.builder()
                        .extensionId("notice")
                        .tenantPackageGated(true)
                        .build()
        ));
        when(remoteExtensionService.resolveTenantGrantedExtensions(2001L, List.of("notice", "file")))
                .thenReturn(Arrays.asList(" NOTICE ", null));
        when(remoteExtensionService.resolveTenantGrantedExtensions(2002L, List.of("notice")))
                .thenThrow(new IllegalStateException("Dubbo timeout"));

        SolidExtensionDescriptor localAuthDemo = new SolidExtensionDescriptor() {
            @Override
            public String getExtensionId() {
                return "auth-demo";
            }

            @Override
            public boolean exposeBeforeLogin() {
                return true;
            }

            @Override
            public Map<String, Object> getBeforeLoginMetadata() {
                return Map.of("localKey", "v1");
            }
        };

        @SuppressWarnings("unchecked")
        ObjectProvider<SolidExtensionDescriptor> localProvider = mock(ObjectProvider.class);
        when(localProvider.iterator()).thenAnswer(ignored -> Stream.of(localAuthDemo).iterator());

        CloudExtensionCatalogProvider provider = new CloudExtensionCatalogProvider(
                localProvider,
                remoteExtensionService
        );

        List<ExtensionDescriptorDTO> merged = provider.listAllDescriptors();
        assertThat(merged).extracting(ExtensionDescriptorDTO::getExtensionId)
                .containsExactly("auth-demo", "notice");
        ExtensionDescriptorDTO authDemo = merged.getFirst();
        assertThat(authDemo.isExposeBeforeLogin()).isTrue();
        assertThat(authDemo.isTenantPackageGated()).isTrue();
        assertThat(authDemo.getBeforeLoginMetadata())
                .containsEntry("localKey", "v1")
                .containsEntry("remoteKey", "v2");

        List<String> platformGranted = provider.resolveTenantGrantedExtensions(
                0L, Arrays.asList(" NOTICE ", null, "notice", "File")
        );
        assertThat(platformGranted).containsExactly("notice", "file");
        assertThatThrownBy(() -> platformGranted.add("extra"))
                .isInstanceOf(UnsupportedOperationException.class);
        verify(remoteExtensionService, never()).resolveTenantGrantedExtensions(0L, List.of("notice", "file"));

        assertThat(provider.resolveTenantGrantedExtensions(2001L, List.of("notice", "file")))
                .containsExactly("notice");
        assertThat(provider.resolveTenantGrantedExtensions(2002L, List.of("notice")))
                .isEmpty();
    }
}
