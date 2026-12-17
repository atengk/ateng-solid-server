package io.github.atengk.solid.ext.i18n.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.i18n.enums.ExtI18nResultCode;
import io.github.atengk.solid.ext.i18n.support.I18nImportFeedbackStore.FeedbackFile;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link I18nImportFeedbackStore} 本地降级有界 LRU 淘汰、归属鉴权（403/404）与体积上限单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class I18nImportFeedbackStoreTest {

    private final ObjectProvider<StringRedisTemplate> emptyRedisProvider =
            new StaticListableBeanFactory().getBeanProvider(StringRedisTemplate.class);

    @Test
    @DisplayName("本地有界 LRU 存取往返、防御性拷贝、跨租户/跨人 403 与缺失/超限防御")
    void shouldSaveLoadCheckOwnershipAndEnforceLimit() {
        I18nImportFeedbackStore store = new I18nImportFeedbackStore(emptyRedisProvider, new ObjectMapper(), null);
        byte[] content = "excel-feedback-bytes".getBytes(StandardCharsets.UTF_8);

        String token = store.save(200L, 2001L, "错误批注_2001.xlsx", content);
        assertThat(token).isNotBlank();
        assertThat(store.localSize()).isEqualTo(1);

        // 本人同租户正常读取且返还防御性拷贝
        FeedbackFile loaded = store.load(token, 200L, 2001L);
        assertThat(loaded.filename()).isEqualTo("错误批注_2001.xlsx");
        assertThat(loaded.content()).isEqualTo(content);
        loaded.content()[0] = 0;
        assertThat(store.load(token, 200L, 2001L).content()).isEqualTo(content);

        // 跨租户读取抛 403
        assertThatThrownBy(() -> store.load(token, 201L, 2001L))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(CommonResultCode.FORBIDDEN.getCode());

        // 同租户跨用户读取抛 403
        assertThatThrownBy(() -> store.load(token, 200L, 2002L))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(CommonResultCode.FORBIDDEN.getCode());

        // 非法或不存在令牌抛 404
        assertThatThrownBy(() -> store.load("invalid", 200L, 2001L))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(CommonResultCode.NOT_FOUND.getCode());
        assertThatThrownBy(() -> store.load("abcdef1234567890abcdef1234567890", 200L, 2001L))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(CommonResultCode.NOT_FOUND.getCode());

        // 超出 8MB 上限抛 125014
        byte[] oversized = new byte[I18nImportFeedbackStore.MAX_FEEDBACK_BYTES + 1];
        assertThatThrownBy(() -> store.save(200L, 2001L, "too-large.xlsx", oversized))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtI18nResultCode.IMPORT_LIMIT_EXCEEDED.getCode());
    }

    @Test
    @DisplayName("无 Redis 本地暂存超出 50 条上限时按 LRU 淘汰最旧条目")
    void shouldEvictOldestEntriesBeyondMaxLocalCapacity() {
        I18nImportFeedbackStore store = new I18nImportFeedbackStore(emptyRedisProvider, new ObjectMapper(), null);
        byte[] sample = "xlsx".getBytes(StandardCharsets.UTF_8);
        List<String> tokens = new ArrayList<>();
        int totalWrites = I18nImportFeedbackStore.MAX_LOCAL_ENTRIES + 5;

        for (int i = 0; i < totalWrites; i++) {
            tokens.add(store.save(0L, 1L, "fb_" + i + ".xlsx", sample));
        }

        assertThat(store.localSize()).isEqualTo(I18nImportFeedbackStore.MAX_LOCAL_ENTRIES);
        for (int i = 0; i < 5; i++) {
            String evictedToken = tokens.get(i);
            assertThatThrownBy(() -> store.load(evictedToken, 0L, 1L))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code")
                    .isEqualTo(CommonResultCode.NOT_FOUND.getCode());
        }
        for (int i = 5; i < totalWrites; i++) {
            FeedbackFile file = store.load(tokens.get(i), 0L, 1L);
            assertThat(file.filename()).isEqualTo("fb_" + i + ".xlsx");
        }
    }
}
