package io.github.atengk.solid.common.spi.search;

import io.github.atengk.boot.core.enums.IBaseEnum;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@code ateng-solid-common} 跨扩展全局聚合检索 SPI 契约、枚举隔离、不可变夹逼与序列化单元测试。
 *
 * @author Ateng
 * @since 2026-12-30
 */
class GlobalSearchCommonSpiTest {

    @Test
    @DisplayName("全局检索类别常量不实现 IBaseEnum 且覆盖五类标准编码")
    void shouldKeepCategoriesPureWithoutIBaseEnum() {
        assertThat(IBaseEnum.class.isAssignableFrom(SolidGlobalSearchCategories.class)).isFalse();
        assertThat(SolidGlobalSearchCategories.NOTICE).isEqualTo("NOTICE");
        assertThat(SolidGlobalSearchCategories.WORKFLOW).isEqualTo("WORKFLOW");
        assertThat(SolidGlobalSearchCategories.FILE).isEqualTo("FILE");
        assertThat(SolidGlobalSearchCategories.DOCUMENT).isEqualTo("DOCUMENT");
        assertThat(SolidGlobalSearchCategories.WORKSPACE).isEqualTo("WORKSPACE");
    }

    @Test
    @DisplayName("上下文与查询模型应当不可变、正确夹逼 limit 并支持二进制序列化往返")
    void shouldBeImmutableClampLimitAndRoundTripSerialize() throws Exception {
        Set<String> mutablePerms = new HashSet<>();
        mutablePerms.add(" ext:file:list ");
        mutablePerms.add(" ");
        mutablePerms.add(null);
        Set<String> mutableExts = new HashSet<>();
        mutableExts.add("file");
        mutableExts.add("notice");

        SolidGlobalSearchContext context = new SolidGlobalSearchContext(
                1001L, 2002L, 88L, mutablePerms, mutableExts
        );
        mutablePerms.clear();
        mutableExts.clear();

        assertThat(context.permissions()).containsExactly("ext:file:list");
        assertThat(context.enabledExtensions()).containsExactlyInAnyOrder("file", "notice");
        assertThat(context.hasPermission("ext:file:list")).isTrue();
        assertThat(context.hasPermission("ext:file:delete")).isFalse();
        assertThat(context.hasExtension("notice")).isTrue();
        assertThat(context.hasExtension("document")).isFalse();
        assertThatThrownBy(() -> context.permissions().add("x"))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> context.enabledExtensions().add("x"))
                .isInstanceOf(UnsupportedOperationException.class);

        SolidGlobalSearchContext superContext = new SolidGlobalSearchContext(
                0L, 2002L, 1L, Set.of("*:*:*"), Set.of("notice")
        );
        assertThat(superContext.hasPermission("ext:workflow:approve")).isTrue();

        assertThat(SolidGlobalSearchQuery.clampLimit(null)).isEqualTo(5);
        assertThat(SolidGlobalSearchQuery.clampLimit(0)).isEqualTo(5);
        assertThat(SolidGlobalSearchQuery.clampLimit(-8)).isEqualTo(5);
        assertThat(SolidGlobalSearchQuery.clampLimit(1)).isEqualTo(1);
        assertThat(SolidGlobalSearchQuery.clampLimit(7)).isEqualTo(7);
        assertThat(SolidGlobalSearchQuery.clampLimit(99)).isEqualTo(10);

        SolidGlobalSearchQuery defaultQuery = new SolidGlobalSearchQuery(
                1001L, 1001L, 88L, Set.of("ext:notice:list"), "  报销单  "
        );
        assertThat(defaultQuery.keyword()).isEqualTo("报销单");
        assertThat(defaultQuery.limit()).isEqualTo(5);
        assertThat(defaultQuery.hasPermission("ext:notice:list")).isTrue();

        SolidGlobalSearchQuery clampedQuery = new SolidGlobalSearchQuery(
                1001L, 1001L, 88L, null, null, 50
        );
        assertThat(clampedQuery.keyword()).isEmpty();
        assertThat(clampedQuery.permissions()).isEmpty();
        assertThat(clampedQuery.limit()).isEqualTo(10);

        SolidGlobalSearchHit hit = new SolidGlobalSearchHit(
                SolidGlobalSearchCategories.NOTICE,
                "9001",
                "年度放假通知",
                "行政部发布",
                "重要",
                "/ext/notice?noticeId=9001",
                LocalDateTime.of(2026, 12, 30, 9, 30, 0)
        );

        for (Serializable model : List.of(context, defaultQuery, hit)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (ObjectOutputStream oos = new ObjectOutputStream(out)) {
                oos.writeObject(model);
            }
            try (ObjectInputStream ois = new ObjectInputStream(new ByteArrayInputStream(out.toByteArray()))) {
                assertThat(ois.readObject()).isEqualTo(model);
            }
        }
    }

    @Test
    @DisplayName("SolidGlobalSearchProvider 默认方法应当提供零权重排序与默认启用语义")
    void shouldProvideSensibleProviderDefaults() {
        SolidGlobalSearchProvider provider = new SolidGlobalSearchProvider() {
            @Override
            public String getCategory() {
                return SolidGlobalSearchCategories.NOTICE;
            }

            @Override
            public List<SolidGlobalSearchHit> search(SolidGlobalSearchQuery query) {
                return List.of();
            }
        };
        assertThat(provider.getOrder()).isZero();
        assertThat(provider.isEnabledFor(new SolidGlobalSearchContext(0L, 0L, 1L, Set.of(), Set.of()))).isTrue();
    }
}
