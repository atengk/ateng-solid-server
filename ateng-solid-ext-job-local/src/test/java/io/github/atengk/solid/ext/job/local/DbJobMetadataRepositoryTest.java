package io.github.atengk.solid.ext.job.local;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.github.atengk.boot.job.local.enums.JobStatus;
import io.github.atengk.boot.job.local.enums.JobTenantMode;
import io.github.atengk.boot.job.local.enums.OverlappingStrategy;
import io.github.atengk.boot.job.local.enums.TriggerType;
import io.github.atengk.boot.job.local.model.JobDefinition;
import io.github.atengk.solid.ext.job.local.entity.ExtJob;
import io.github.atengk.solid.ext.job.local.enums.JobSourceEnum;
import io.github.atengk.solid.ext.job.local.mapper.ExtJobMapper;
import io.github.atengk.solid.ext.job.local.storage.DbJobMetadataRepository;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link DbJobMetadataRepository} 并发冷启动主键冲突自愈、保列更新及触发周期精确变更单元测试。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@ExtendWith(MockitoExtension.class)
class DbJobMetadataRepositoryTest {

    @Mock
    private ExtJobMapper extJobMapper;

    private DbJobMetadataRepository repository;

    @BeforeEach
    void setUp() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), ExtJob.class);
        repository = new DbJobMetadataRepository(extJobMapper);
    }

    @Test
    @DisplayName("首次保存新静态任务遇到 DuplicateKeyException 时应重读活跃记录并转为保列更新")
    void shouldRecoverFromDuplicateKeyExceptionOnColdStart() {
        ExtJob existingRow = new ExtJob();
        existingRow.setId(9001L);
        existingRow.setJobName("sampleStaticJob");
        existingRow.setJobSource(JobSourceEnum.DYNAMIC.getCode());
        existingRow.setHandlerCode("solidDemoEchoHandler");
        existingRow.setDefaultParams("{\"env\":\"prod\"}");
        existingRow.setRemark("preserved remark");

        when(extJobMapper.selectOne(any())).thenReturn(null, existingRow);
        when(extJobMapper.insert(any(ExtJob.class))).thenThrow(new DuplicateKeyException("uk_ext_job_name_deleted"));

        JobDefinition def = JobDefinition.builder()
                .jobName("sampleStaticJob")
                .triggerType(TriggerType.CRON)
                .cron("0/30 * * * * ?")
                .strategy(OverlappingStrategy.QUEUE)
                .maxRetries(2)
                .clusterLock(true)
                .tenantMode(JobTenantMode.IGNORE)
                .status(JobStatus.RUNNING)
                .description("desc")
                .build();

        repository.save(def);

        ArgumentCaptor<ExtJob> insertCaptor = ArgumentCaptor.forClass(ExtJob.class);
        verify(extJobMapper).insert(insertCaptor.capture());
        assertThat(insertCaptor.getValue().getJobSource()).isEqualTo(JobSourceEnum.STATIC.getCode());
        assertThat(insertCaptor.getValue().getDeleted()).isEqualTo(0L);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaUpdateWrapper<ExtJob>> updateCaptor = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(extJobMapper).update(isNull(), updateCaptor.capture());

        String sqlSet = updateCaptor.getValue().getSqlSet();
        assertThat(sqlSet)
                .contains("trigger_type")
                .contains("cron_expression")
                .doesNotContain("job_source")
                .doesNotContain("handler_code")
                .doesNotContain("default_params")
                .doesNotContain("remark")
                .doesNotContain("last_fire_time")
                .doesNotContain("last_status");
    }

    @Test
    @DisplayName("updateFixedRate 应清空旧 Cron 与 FixedDelay 列并精确设置固定频率")
    void shouldClearStaleTriggerColumnsWhenUpdatingFixedRate() {
        when(extJobMapper.update(isNull(), any())).thenReturn(1);

        boolean updated = repository.updateFixedRate("rateJob", Duration.ofSeconds(15));

        assertThat(updated).isTrue();
        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaUpdateWrapper<ExtJob>> updateCaptor = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(extJobMapper).update(isNull(), updateCaptor.capture());
        String sqlSet = updateCaptor.getValue().getSqlSet();
        assertThat(sqlSet)
                .contains("trigger_type")
                .contains("fixed_rate_ms")
                .contains("cron_expression")
                .contains("fixed_delay_ms");
        assertThat(updateCaptor.getValue().getParamNameValuePairs().values()).contains(15000L, "FIXED_RATE");
    }

    @Test
    @DisplayName("findByJobName 应完整还原 JobDefinition 显式标志位与枚举")
    void shouldRestoreExplicitJobDefinitionFields() {
        ExtJob entity = new ExtJob();
        entity.setId(9002L);
        entity.setJobName("dynamicEcho");
        entity.setJobSource(JobSourceEnum.DYNAMIC.getCode());
        entity.setTriggerType("FIXED_DELAY");
        entity.setFixedDelayMs(5000L);
        entity.setInitialDelayMs(1000L);
        entity.setStrategy("CONCURRENT");
        entity.setTimeoutMs(30000L);
        entity.setMaxRetries(3);
        entity.setRetryIntervalMs(2000L);
        entity.setClusterLock(1);
        entity.setClusterLockLeaseMs(60000L);
        entity.setClusterLockMinHoldMs(2000L);
        entity.setTenantMode("PARAM");
        entity.setTenantConcurrency(4);
        entity.setStatus("PAUSED");
        entity.setDescription("测试任务");
        entity.setUpdateTime(LocalDateTime.now());

        when(extJobMapper.selectOne(any())).thenReturn(entity);

        Optional<JobDefinition> result = repository.findByJobName("dynamicEcho");

        assertThat(result).isPresent();
        JobDefinition def = result.get();
        assertThat(def.getTriggerType()).isEqualTo(TriggerType.FIXED_DELAY);
        assertThat(def.getFixedDelay()).isEqualTo(Duration.ofSeconds(5));
        assertThat(def.hasExplicitStrategy()).isTrue();
        assertThat(def.getStrategy()).isEqualTo(OverlappingStrategy.CONCURRENT);
        assertThat(def.hasExplicitMaxRetries()).isTrue();
        assertThat(def.getMaxRetries()).isEqualTo(3);
        assertThat(def.hasExplicitClusterLock()).isTrue();
        assertThat(def.isClusterLock()).isTrue();
        assertThat(def.hasExplicitTenantMode()).isTrue();
        assertThat(def.getTenantMode()).isEqualTo(JobTenantMode.PARAM);
        assertThat(def.hasExplicitTenantConcurrency()).isTrue();
        assertThat(def.getTenantConcurrency()).isEqualTo(4);
        assertThat(def.hasExplicitStatus()).isTrue();
        assertThat(def.getStatus()).isEqualTo(JobStatus.PAUSED);
        assertThat(def.isEnabled()).isFalse();
        assertThat(def.hasExplicitZone()).isFalse();
        assertThat(def.hasExplicitClusterLockAutoRenew()).isFalse();
        assertThat(def.getClusterLockAutoRenew()).isNull();
    }

    @Test
    @DisplayName("应严格往返保留三态 clusterLockAutoRenew、zone 与 MANUAL 触发类型")
    void shouldPreserveTriStateAutoRenewZoneAndManualTriggerType() {
        ExtJob entity = new ExtJob();
        entity.setId(9003L);
        entity.setJobName("manualUtcJob");
        entity.setJobSource(JobSourceEnum.DYNAMIC.getCode());
        entity.setTriggerType("MANUAL");
        entity.setZone("UTC");
        entity.setClusterLock(1);
        entity.setClusterLockAutoRenew(0);
        entity.setStatus("RUNNING");
        when(extJobMapper.selectOne(any())).thenReturn(entity);

        JobDefinition loaded = repository.findByJobName("manualUtcJob").orElseThrow();
        assertThat(loaded.getTriggerType()).isEqualTo(TriggerType.MANUAL);
        assertThat(loaded.hasExplicitZone()).isTrue();
        assertThat(loaded.getZone()).isEqualTo("UTC");
        assertThat(loaded.hasExplicitClusterLockAutoRenew()).isTrue();
        assertThat(loaded.getClusterLockAutoRenew()).isFalse();
        assertThat(loaded.isClusterLockAutoRenew()).isFalse();

        // 验证 save(clusterLockAutoRenew=null) 不会将 DB 字段退化写成 1
        when(extJobMapper.selectOne(any())).thenReturn(null);
        JobDefinition inheritDef = JobDefinition.builder()
                .jobName("staticManualJob")
                .triggerType(TriggerType.MANUAL)
                .zone("Asia/Tokyo")
                .clusterLockAutoRenew(null)
                .status(JobStatus.RUNNING)
                .build();
        repository.save(inheritDef);

        ArgumentCaptor<ExtJob> insertCaptor = ArgumentCaptor.forClass(ExtJob.class);
        verify(extJobMapper).insert(insertCaptor.capture());
        assertThat(insertCaptor.getValue().getTriggerType()).isEqualTo("MANUAL");
        assertThat(insertCaptor.getValue().getZone()).isEqualTo("Asia/Tokyo");
        assertThat(insertCaptor.getValue().getClusterLockAutoRenew()).isNull();
    }
}
