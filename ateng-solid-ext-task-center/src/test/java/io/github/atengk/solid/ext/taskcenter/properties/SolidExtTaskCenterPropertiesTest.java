package io.github.atengk.solid.ext.taskcenter.properties;

import io.github.atengk.solid.ext.taskcenter.enums.TaskUploadMode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link SolidExtTaskCenterProperties} 强类型配置默认值与启动期边界校验单元测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class SolidExtTaskCenterPropertiesTest {

    @Test
    @DisplayName("默认配置项应当对齐 Spec 9A 基线并通过合法性自检")
    void shouldExposeSpecDefaultsAndPassValidation() {
        SolidExtTaskCenterProperties props = new SolidExtTaskCenterProperties();
        assertThatCode(props::afterPropertiesSet).doesNotThrowAnyException();

        assertThat(props.isEnabled()).isFalse();
        assertThat(props.isNotifyEnabled()).isTrue();
        assertThat(props.getUploadMode()).isEqualTo(TaskUploadMode.AUTO);
        assertThat(props.getMaxFileSize()).isEqualTo(DataSize.ofMegabytes(50));
        assertThat(props.getPresignedSingleThreshold()).isEqualTo(DataSize.ofMegabytes(20));
        assertThat(props.getPartSize()).isEqualTo(DataSize.ofMegabytes(5));
        assertThat(props.getUploadSessionTtl()).isEqualTo(Duration.ofHours(2));
        assertThat(props.getPresignedUploadTtl()).isEqualTo(Duration.ofHours(1));
        assertThat(props.getDownloadUrlTtl()).isEqualTo(Duration.ofMinutes(5));
        assertThat(props.getMaxConcurrentPerUser()).isEqualTo(3);
        assertThat(props.getMaxConcurrentPerTenant()).isEqualTo(10);
        assertThat(props.getMaxNodeConcurrency()).isEqualTo(4);
        assertThat(props.getMaxRowsPerTask()).isEqualTo(100_000);
        assertThat(props.getImportBatchSize()).isEqualTo(500);
        assertThat(props.getPreviewErrorLimit()).isEqualTo(200);
        assertThat(props.getProgressFlushPercentStep()).isEqualTo(5);
        assertThat(props.getProgressFlushInterval()).isEqualTo(Duration.ofSeconds(2));
        assertThat(props.getLeaseDuration()).isEqualTo(Duration.ofMinutes(5));
        assertThat(props.getHeartbeatInterval()).isEqualTo(Duration.ofSeconds(60));
        assertThat(props.getOrphanScanInterval()).isEqualTo(Duration.ofMinutes(2));
        assertThat(props.getPendingTimeout()).isEqualTo(Duration.ofMinutes(15));
        assertThat(props.getShutdownGracePeriod()).isEqualTo(Duration.ofSeconds(15));
        assertThat(props.getSourceOrphanTtl()).isEqualTo(Duration.ofHours(24));
        assertThat(props.getArtifactRetentionDays()).isEqualTo(7);
        assertThat(props.getTaskRetentionDays()).isEqualTo(30);
        assertThat(props.getCleanupCron()).isEqualTo("0 45 3 * * ?");
    }

    @Test
    @DisplayName("AUTO 模式下服务端代理分片字节数应当自动封顶 8MB")
    void shouldCapProxyPartSizeAt8Mb() {
        SolidExtTaskCenterProperties props = new SolidExtTaskCenterProperties();
        props.setPartSize(DataSize.ofMegabytes(16));

        assertThatCode(props::afterPropertiesSet).doesNotThrowAnyException();
        assertThat(props.resolveEffectiveProxyPartSizeBytes()).isEqualTo(DataSize.ofMegabytes(8).toBytes());
    }

    @Test
    @DisplayName("非法文件体积、代理分片超 8MB、TTL 倒挂、非法 Cron 与保留天数倒挂应当启动期 Fail-Fast")
    void shouldRejectInvalidBoundaryConfigurations() {
        SolidExtTaskCenterProperties smallFile = new SolidExtTaskCenterProperties();
        smallFile.setMaxFileSize(DataSize.ofKilobytes(512));
        assertThatThrownBy(smallFile::afterPropertiesSet).isInstanceOf(IllegalArgumentException.class);

        SolidExtTaskCenterProperties largeFile = new SolidExtTaskCenterProperties();
        largeFile.setMaxFileSize(DataSize.ofMegabytes(201));
        assertThatThrownBy(largeFile::afterPropertiesSet).isInstanceOf(IllegalArgumentException.class);

        SolidExtTaskCenterProperties tinyPart = new SolidExtTaskCenterProperties();
        tinyPart.setPartSize(DataSize.ofMegabytes(4));
        assertThatThrownBy(tinyPart::afterPropertiesSet).isInstanceOf(IllegalArgumentException.class);

        SolidExtTaskCenterProperties hugeProxyPart = new SolidExtTaskCenterProperties();
        hugeProxyPart.setUploadMode(TaskUploadMode.SERVER_PROXY);
        hugeProxyPart.setPartSize(DataSize.ofMegabytes(9));
        assertThatThrownBy(hugeProxyPart::afterPropertiesSet).isInstanceOf(IllegalArgumentException.class);

        SolidExtTaskCenterProperties invertedTtl = new SolidExtTaskCenterProperties();
        invertedTtl.setUploadSessionTtl(Duration.ofMinutes(10));
        invertedTtl.setPresignedUploadTtl(Duration.ofMinutes(11));
        assertThatThrownBy(invertedTtl::afterPropertiesSet).isInstanceOf(IllegalArgumentException.class);

        SolidExtTaskCenterProperties badCron = new SolidExtTaskCenterProperties();
        badCron.setCleanupCron("invalid-cron");
        assertThatThrownBy(badCron::afterPropertiesSet).isInstanceOf(IllegalArgumentException.class);

        SolidExtTaskCenterProperties invertedDays = new SolidExtTaskCenterProperties();
        invertedDays.setArtifactRetentionDays(10);
        invertedDays.setTaskRetentionDays(9);
        assertThatThrownBy(invertedDays::afterPropertiesSet).isInstanceOf(IllegalArgumentException.class);
    }
}
