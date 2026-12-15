package io.github.atengk.solid.ext.auditdiff.properties;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link SolidExtAuditDiffProperties} 默认基线、Trace 上限夹逼与边界校验单元测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class SolidExtAuditDiffPropertiesTest {

    @Test
    @DisplayName("默认值应当对齐 180 天留存、03:50 清理与 50 条 Trace 检索上限")
    void shouldExposeExpectedDefaultsAndValidateBounds() {
        SolidExtAuditDiffProperties props = new SolidExtAuditDiffProperties();

        assertThat(props.isEnabled()).isFalse();
        assertThat(props.getRetentionDays()).isEqualTo(180);
        assertThat(props.getCleanupCron()).isEqualTo("0 50 3 * * ?");
        assertThat(props.getMaxTraceQueryLimit()).isEqualTo(50);
        assertThat(props.getRedactedConfigKeys()).isEmpty();
        assertThat(props.effectiveMaxTraceQueryLimit()).isEqualTo(50);
        assertThatCode(props::validateBounds).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("非法 maxTraceQueryLimit 与空 cleanupCron 应当触发边界阻断")
    void shouldRejectInvalidBoundsAndClampEffectiveLimit() {
        SolidExtAuditDiffProperties props = new SolidExtAuditDiffProperties();
        props.setMaxTraceQueryLimit(0);
        assertThat(props.effectiveMaxTraceQueryLimit()).isEqualTo(1);
        assertThatThrownBy(props::validateBounds).isInstanceOf(IllegalStateException.class);

        props.setMaxTraceQueryLimit(150);
        assertThat(props.effectiveMaxTraceQueryLimit()).isEqualTo(100);
        assertThatThrownBy(props::validateBounds).isInstanceOf(IllegalStateException.class);

        props.setMaxTraceQueryLimit(50);
        props.setCleanupCron(" ");
        assertThatThrownBy(props::validateBounds).isInstanceOf(IllegalStateException.class);
    }
}
