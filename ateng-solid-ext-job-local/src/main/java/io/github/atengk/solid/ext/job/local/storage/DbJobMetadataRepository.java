package io.github.atengk.solid.ext.job.local.storage;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.job.local.enums.JobStatus;
import io.github.atengk.boot.job.local.enums.JobTenantMode;
import io.github.atengk.boot.job.local.enums.OverlappingStrategy;
import io.github.atengk.boot.job.local.enums.TriggerType;
import io.github.atengk.boot.job.local.model.JobDefinition;
import io.github.atengk.boot.job.local.storage.JobMetadataRepository;
import io.github.atengk.solid.ext.job.local.entity.ExtJob;
import io.github.atengk.solid.ext.job.local.enums.JobSourceEnum;
import io.github.atengk.solid.ext.job.local.mapper.ExtJobMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * 定时任务台账持久化仓储（{@link JobMetadataRepository} 数据库实现）。
 * <p>
 * 保证全字段保列 UPSERT（绝不覆盖 {@code job_source}、{@code handler_code}、{@code default_params}、{@code remark} 与
 * {@code last_*} 快照列），并在多副本并发冷启动同时插入同一静态注解任务时捕获 {@link DuplicateKeyException}
 * 自动重读转化为保列更新。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Slf4j
@RequiredArgsConstructor
public class DbJobMetadataRepository implements JobMetadataRepository {

    private static final String SYSTEM_OPERATOR = "SYSTEM";
    private static final long DEFAULT_CLUSTER_LOCK_LEASE_MS = 300_000L;
    private static final long DEFAULT_RETRY_INTERVAL_MS = 1000L;

    private final ExtJobMapper extJobMapper;

    @Override
    public void save(JobDefinition definition) {
        if (definition == null || !StringUtils.hasText(definition.getJobName())) {
            return;
        }
        String jobName = definition.getJobName().trim();
        TenantContextHolder.runWithoutTenant(() -> {
            ExtJob existing = selectActiveByJobName(jobName);
            if (existing != null) {
                updatePreservingExtensionColumns(existing.getId(), definition);
                return;
            }
            ExtJob entity = toNewStaticEntity(definition, jobName);
            try {
                extJobMapper.insert(entity);
            } catch (DuplicateKeyException dupEx) {
                // 多副本冷启动同时注册同一静态注解任务发生唯一键冲突时，幂等重读转保列更新
                log.debug("并发初始化任务台账 [{}] 命中唯一键冲突，转为幂等保列更新", jobName);
                ExtJob concurrent = selectActiveByJobName(jobName);
                if (concurrent != null) {
                    updatePreservingExtensionColumns(concurrent.getId(), definition);
                } else {
                    throw dupEx;
                }
            }
        });
    }

    @Override
    public Optional<JobDefinition> findByJobName(String jobName) {
        if (!StringUtils.hasText(jobName)) {
            return Optional.empty();
        }
        String trimmed = jobName.trim();
        return TenantContextHolder.runWithoutTenant(() -> {
            ExtJob entity = selectActiveByJobName(trimmed);
            return entity != null ? Optional.of(toJobDefinition(entity)) : Optional.empty();
        });
    }

    @Override
    public boolean updateStatus(String jobName, JobStatus status) {
        if (!StringUtils.hasText(jobName) || status == null) {
            return false;
        }
        String trimmed = jobName.trim();
        return TenantContextHolder.runWithoutTenant(() -> {
            int updated = extJobMapper.update(
                    null,
                    Wrappers.<ExtJob>lambdaUpdate()
                            .eq(ExtJob::getJobName, trimmed)
                            .set(ExtJob::getStatus, status.name())
                            .set(ExtJob::getUpdateTime, LocalDateTime.now())
            );
            return updated > 0;
        });
    }

    @Override
    public boolean updateCron(String jobName, String newCron) {
        if (!StringUtils.hasText(jobName) || !StringUtils.hasText(newCron)) {
            return false;
        }
        String trimmedName = jobName.trim();
        String trimmedCron = newCron.trim();
        return TenantContextHolder.runWithoutTenant(() -> {
            int updated = extJobMapper.update(
                    null,
                    Wrappers.<ExtJob>lambdaUpdate()
                            .eq(ExtJob::getJobName, trimmedName)
                            .set(ExtJob::getTriggerType, TriggerType.CRON.name())
                            .set(ExtJob::getCronExpression, trimmedCron)
                            .set(ExtJob::getFixedRateMs, null)
                            .set(ExtJob::getFixedDelayMs, null)
                            .set(ExtJob::getUpdateTime, LocalDateTime.now())
            );
            return updated > 0;
        });
    }

    @Override
    public boolean updateFixedRate(String jobName, Duration newFixedRate) {
        if (!StringUtils.hasText(jobName) || newFixedRate == null || newFixedRate.isZero() || newFixedRate.isNegative()) {
            return false;
        }
        String trimmedName = jobName.trim();
        long rateMs = newFixedRate.toMillis();
        return TenantContextHolder.runWithoutTenant(() -> {
            int updated = extJobMapper.update(
                    null,
                    Wrappers.<ExtJob>lambdaUpdate()
                            .eq(ExtJob::getJobName, trimmedName)
                            .set(ExtJob::getTriggerType, TriggerType.FIXED_RATE.name())
                            .set(ExtJob::getFixedRateMs, rateMs)
                            .set(ExtJob::getCronExpression, null)
                            .set(ExtJob::getFixedDelayMs, null)
                            .set(ExtJob::getUpdateTime, LocalDateTime.now())
            );
            return updated > 0;
        });
    }

    @Override
    public boolean updateFixedDelay(String jobName, Duration newFixedDelay) {
        if (!StringUtils.hasText(jobName) || newFixedDelay == null
                || newFixedDelay.isZero() || newFixedDelay.isNegative()) {
            return false;
        }
        String trimmedName = jobName.trim();
        long delayMs = newFixedDelay.toMillis();
        return TenantContextHolder.runWithoutTenant(() -> {
            int updated = extJobMapper.update(
                    null,
                    Wrappers.<ExtJob>lambdaUpdate()
                            .eq(ExtJob::getJobName, trimmedName)
                            .set(ExtJob::getTriggerType, TriggerType.FIXED_DELAY.name())
                            .set(ExtJob::getFixedDelayMs, delayMs)
                            .set(ExtJob::getCronExpression, null)
                            .set(ExtJob::getFixedRateMs, null)
                            .set(ExtJob::getUpdateTime, LocalDateTime.now())
            );
            return updated > 0;
        });
    }

    @Override
    public List<JobDefinition> findAll() {
        return TenantContextHolder.runWithoutTenant(() -> {
            List<ExtJob> entities = extJobMapper.selectList(
                    Wrappers.<ExtJob>lambdaQuery().orderByAsc(ExtJob::getId)
            );
            if (entities == null || entities.isEmpty()) {
                return Collections.emptyList();
            }
            return entities.stream().map(DbJobMetadataRepository::toJobDefinition).toList();
        });
    }

    @Override
    public boolean delete(String jobName) {
        if (!StringUtils.hasText(jobName)) {
            return false;
        }
        String trimmedName = jobName.trim();
        return TenantContextHolder.runWithoutTenant(() -> {
            int deleted = extJobMapper.delete(
                    Wrappers.<ExtJob>lambdaQuery().eq(ExtJob::getJobName, trimmedName)
            );
            return deleted > 0;
        });
    }

    /**
     * 将持久层 {@link ExtJob} 转换为底座 {@link JobDefinition}，确保所有显式标志位均准确恢复。
     *
     * @param entity 持久层实体
     * @return 底座任务定义
     */
    public static JobDefinition toJobDefinition(ExtJob entity) {
        JobDefinition.JobDefinitionBuilder builder = JobDefinition.builder()
                .jobName(entity.getJobName())
                .cron(StringUtils.hasText(entity.getCronExpression()) ? entity.getCronExpression().trim() : null)
                .fixedRate(entity.getFixedRateMs() != null ? Duration.ofMillis(entity.getFixedRateMs()) : null)
                .fixedDelay(entity.getFixedDelayMs() != null ? Duration.ofMillis(entity.getFixedDelayMs()) : null)
                .initialDelay(entity.getInitialDelayMs() != null ? Duration.ofMillis(entity.getInitialDelayMs()) : null)
                .timeout(entity.getTimeoutMs() != null ? Duration.ofMillis(entity.getTimeoutMs()) : null)
                .retryInterval(entity.getRetryIntervalMs() != null ? Duration.ofMillis(entity.getRetryIntervalMs()) : null)
                .clusterLockLeaseTime(entity.getClusterLockLeaseMs() != null
                        ? Duration.ofMillis(entity.getClusterLockLeaseMs())
                        : null)
                .clusterLockMinHoldTime(entity.getClusterLockMinHoldMs() != null
                        ? Duration.ofMillis(entity.getClusterLockMinHoldMs())
                        : null)
                .zone(StringUtils.hasText(entity.getZone()) ? entity.getZone().trim() : null)
                .clusterLockAutoRenew(entity.getClusterLockAutoRenew() == null
                        ? null
                        : Integer.valueOf(1).equals(entity.getClusterLockAutoRenew()))
                .fallbackMethod(entity.getFallbackMethod())
                .description(entity.getDescription());

        if (StringUtils.hasText(entity.getTriggerType())) {
            builder.triggerType(TriggerType.valueOf(entity.getTriggerType().trim()));
        }
        if (StringUtils.hasText(entity.getStrategy())) {
            builder.strategy(OverlappingStrategy.valueOf(entity.getStrategy().trim()));
        }
        if (entity.getMaxRetries() != null) {
            builder.maxRetries(entity.getMaxRetries());
        }
        if (entity.getClusterLock() != null) {
            builder.clusterLock(Integer.valueOf(1).equals(entity.getClusterLock()));
        }
        if (StringUtils.hasText(entity.getTenantMode())) {
            builder.tenantMode(JobTenantMode.valueOf(entity.getTenantMode().trim()));
        }
        if (entity.getTenantConcurrency() != null) {
            builder.tenantConcurrency(entity.getTenantConcurrency());
        }
        if (StringUtils.hasText(entity.getStatus())) {
            JobStatus parsedStatus = JobStatus.valueOf(entity.getStatus().trim());
            builder.status(parsedStatus);
            builder.enabled(JobStatus.RUNNING == parsedStatus);
        }
        return builder.build();
    }

    private ExtJob selectActiveByJobName(String jobName) {
        return extJobMapper.selectOne(
                Wrappers.<ExtJob>lambdaQuery()
                        .eq(ExtJob::getJobName, jobName)
                        .last("LIMIT 1")
        );
    }

    private void updatePreservingExtensionColumns(Long id, JobDefinition def) {
        // 严格仅更新 JobDefinition 所属调度与策略列，保留 job_source、handler_code、default_params、remark 与 last_* 快照列
        LambdaUpdateWrapper<ExtJob> wrapper = Wrappers.<ExtJob>lambdaUpdate()
                .eq(ExtJob::getId, id)
                .set(ExtJob::getTriggerType, resolveTriggerTypeName(def))
                .set(ExtJob::getCronExpression, StringUtils.hasText(def.getCron()) ? def.getCron().trim() : null)
                .set(ExtJob::getFixedRateMs, def.getFixedRate() != null ? def.getFixedRate().toMillis() : null)
                .set(ExtJob::getFixedDelayMs, def.getFixedDelay() != null ? def.getFixedDelay().toMillis() : null)
                .set(ExtJob::getInitialDelayMs, def.getInitialDelay() != null ? def.getInitialDelay().toMillis() : null)
                .set(ExtJob::getStrategy, def.getStrategy().name())
                .set(ExtJob::getTimeoutMs, def.getTimeout() != null ? def.getTimeout().toMillis() : null)
                .set(ExtJob::getMaxRetries, def.getMaxRetries())
                .set(ExtJob::getRetryIntervalMs, def.getRetryInterval() != null
                        ? def.getRetryInterval().toMillis()
                        : DEFAULT_RETRY_INTERVAL_MS)
                .set(ExtJob::getClusterLock, def.isClusterLock() ? 1 : 0)
                .set(ExtJob::getClusterLockLeaseMs, def.getClusterLockLeaseTime() != null
                        ? def.getClusterLockLeaseTime().toMillis()
                        : DEFAULT_CLUSTER_LOCK_LEASE_MS)
                .set(ExtJob::getClusterLockMinHoldMs, def.getClusterLockMinHoldTime() != null
                        ? def.getClusterLockMinHoldTime().toMillis()
                        : null)
                .set(ExtJob::getZone, StringUtils.hasText(def.getZone()) ? def.getZone().trim() : null)
                .set(ExtJob::getClusterLockAutoRenew, def.getClusterLockAutoRenew() == null
                        ? null
                        : (def.getClusterLockAutoRenew() ? 1 : 0))
                .set(ExtJob::getFallbackMethod, StringUtils.hasText(def.getFallbackMethod())
                        ? def.getFallbackMethod().trim()
                        : null)
                .set(ExtJob::getTenantMode, def.getTenantMode().name())
                .set(ExtJob::getTenantConcurrency, Math.max(1, def.getTenantConcurrency()))
                .set(ExtJob::getStatus, def.getStatus().name())
                .set(ExtJob::getDescription, def.getDescription())
                .set(ExtJob::getUpdateTime, LocalDateTime.now());
        extJobMapper.update(null, wrapper);
    }

    private static ExtJob toNewStaticEntity(JobDefinition def, String jobName) {
        LocalDateTime now = LocalDateTime.now();
        ExtJob entity = new ExtJob();
        entity.setJobName(jobName);
        entity.setJobSource(JobSourceEnum.STATIC.getCode());
        entity.setHandlerCode(null);
        entity.setTriggerType(resolveTriggerTypeName(def));
        entity.setCronExpression(StringUtils.hasText(def.getCron()) ? def.getCron().trim() : null);
        entity.setFixedRateMs(def.getFixedRate() != null ? def.getFixedRate().toMillis() : null);
        entity.setFixedDelayMs(def.getFixedDelay() != null ? def.getFixedDelay().toMillis() : null);
        entity.setInitialDelayMs(def.getInitialDelay() != null ? def.getInitialDelay().toMillis() : null);
        entity.setStrategy(def.getStrategy().name());
        entity.setTimeoutMs(def.getTimeout() != null ? def.getTimeout().toMillis() : null);
        entity.setMaxRetries(def.getMaxRetries());
        entity.setRetryIntervalMs(def.getRetryInterval() != null
                ? def.getRetryInterval().toMillis()
                : DEFAULT_RETRY_INTERVAL_MS);
        entity.setClusterLock(def.isClusterLock() ? 1 : 0);
        entity.setClusterLockLeaseMs(def.getClusterLockLeaseTime() != null
                ? def.getClusterLockLeaseTime().toMillis()
                : DEFAULT_CLUSTER_LOCK_LEASE_MS);
        entity.setClusterLockMinHoldMs(def.getClusterLockMinHoldTime() != null
                ? def.getClusterLockMinHoldTime().toMillis()
                : null);
        entity.setZone(StringUtils.hasText(def.getZone()) ? def.getZone().trim() : null);
        entity.setClusterLockAutoRenew(def.getClusterLockAutoRenew() == null
                ? null
                : (def.getClusterLockAutoRenew() ? 1 : 0));
        entity.setFallbackMethod(StringUtils.hasText(def.getFallbackMethod())
                ? def.getFallbackMethod().trim()
                : null);
        entity.setTenantMode(def.getTenantMode().name());
        entity.setTenantConcurrency(Math.max(1, def.getTenantConcurrency()));
        entity.setStatus(def.getStatus().name());
        entity.setDescription(def.getDescription());
        entity.setCreateBy(SYSTEM_OPERATOR);
        entity.setCreateTime(now);
        entity.setUpdateBy(SYSTEM_OPERATOR);
        entity.setUpdateTime(now);
        entity.setDeleted(0L);
        return entity;
    }

    private static String resolveTriggerTypeName(JobDefinition def) {
        if (def.getTriggerType() != null) {
            return def.getTriggerType().name();
        }
        if (StringUtils.hasText(def.getCron())) {
            return TriggerType.CRON.name();
        }
        if (def.getFixedRate() != null) {
            return TriggerType.FIXED_RATE.name();
        }
        if (def.getFixedDelay() != null) {
            return TriggerType.FIXED_DELAY.name();
        }
        return TriggerType.CRON.name();
    }
}
