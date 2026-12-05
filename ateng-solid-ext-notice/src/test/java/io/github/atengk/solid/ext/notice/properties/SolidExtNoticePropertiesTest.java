package io.github.atengk.solid.ext.notice.properties;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link SolidExtNoticeProperties} 默认值及边界 Fail-Fast 校验单元测试。
 *
 * @author Ateng
 * @since 2026-12-05
 */
class SolidExtNoticePropertiesTest {

    @Test
    @DisplayName("默认配置参数应当处于安全关闭态并校验通过")
    void shouldPassDefaultValidation() {
        SolidExtNoticeProperties properties = new SolidExtNoticeProperties();

        assertThat(properties.isEnabled()).isFalse();
        assertThat(properties.isRealtimeEnabled()).isFalse();
        assertThat(properties.getMaxTargetUsers()).isEqualTo(5000);
        assertThat(properties.getSchedulePollInterval()).isEqualTo(Duration.ofSeconds(30));
        assertThat(properties.getReceiptBatchSize()).isEqualTo(500);
        assertThat(properties.getInboxRecentLimit()).isEqualTo(8);
        assertThat(properties.getBatchDeleteMaxSize()).isEqualTo(50);
        assertThatCode(properties::validate).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("关键数值或周期越界时应当触发 Fail-Fast 非法参数异常")
    void shouldRejectInvalidBounds() {
        SolidExtNoticeProperties zeroTarget = new SolidExtNoticeProperties();
        zeroTarget.setMaxTargetUsers(0);
        assertThatThrownBy(zeroTarget::validate).isInstanceOf(IllegalArgumentException.class);

        SolidExtNoticeProperties tooManyTarget = new SolidExtNoticeProperties();
        tooManyTarget.setMaxTargetUsers(50001);
        assertThatThrownBy(tooManyTarget::validate).isInstanceOf(IllegalArgumentException.class);

        SolidExtNoticeProperties badInterval = new SolidExtNoticeProperties();
        badInterval.setSchedulePollInterval(Duration.ZERO);
        assertThatThrownBy(badInterval::validate).isInstanceOf(IllegalArgumentException.class);

        SolidExtNoticeProperties badBatch = new SolidExtNoticeProperties();
        badBatch.setReceiptBatchSize(1001);
        assertThatThrownBy(badBatch::validate).isInstanceOf(IllegalArgumentException.class);

        SolidExtNoticeProperties badRecent = new SolidExtNoticeProperties();
        badRecent.setInboxRecentLimit(51);
        assertThatThrownBy(badRecent::validate).isInstanceOf(IllegalArgumentException.class);

        SolidExtNoticeProperties badDelete = new SolidExtNoticeProperties();
        badDelete.setBatchDeleteMaxSize(101);
        assertThatThrownBy(badDelete::validate).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("仅启用 realtime-enabled 且关闭 enabled 主开关时校验不阻断但保持主开关关闭")
    void shouldWarnWithoutThrowingWhenOnlyRealtimeEnabled() {
        SolidExtNoticeProperties properties = new SolidExtNoticeProperties();
        properties.setEnabled(false);
        properties.setRealtimeEnabled(true);

        assertThatCode(properties::validate).doesNotThrowAnyException();
        assertThat(properties.isEnabled()).isFalse();
    }
}
