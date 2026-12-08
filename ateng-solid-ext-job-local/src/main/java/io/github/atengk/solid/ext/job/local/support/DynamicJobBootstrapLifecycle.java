package io.github.atengk.solid.ext.job.local.support;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.job.local.lifecycle.LocalJobLifecycleManager;
import io.github.atengk.boot.job.local.sync.LocalJobRegistration;
import io.github.atengk.boot.job.local.template.LocalJobTemplate;
import io.github.atengk.solid.ext.job.local.entity.ExtJob;
import io.github.atengk.solid.ext.job.local.enums.JobSourceEnum;
import io.github.atengk.solid.ext.job.local.mapper.ExtJobMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 动态任务启动装载组件（三段启停相序第二段：{@code LIFECYCLE_PHASE - 10}）。
 * <p>
 * 晚于异步日志刷盘启动、早于底座 {@link LocalJobLifecycleManager#start()} 激活调度前，读取数据库中所有有效
 * {@code DYNAMIC} 任务并逐条向 {@link LocalJobTemplate} 注册；单条处理器缺失或注册异常仅记告警并跳过，
 * 不自动删除数据库台账、不阻断容器启动。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Slf4j
@RequiredArgsConstructor
public class DynamicJobBootstrapLifecycle implements SmartLifecycle {

    /**
     * 动态任务启动装载阶段值
     */
    public static final int LIFECYCLE_PHASE = LocalJobLifecycleManager.LIFECYCLE_PHASE - 10;

    private final ExtJobMapper extJobMapper;
    private final ExtJobLocalDynamicReloadHandler reloadHandler;
    private final LocalJobTemplate localJobTemplate;
    private final AtomicBoolean running = new AtomicBoolean(false);

    @Override
    public int getPhase() {
        return LIFECYCLE_PHASE;
    }

    @Override
    public boolean isAutoStartup() {
        return true;
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    @Override
    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        List<ExtJob> dynamicJobs = TenantContextHolder.runWithoutTenant(() ->
                extJobMapper.selectList(
                        Wrappers.<ExtJob>lambdaQuery()
                                .eq(ExtJob::getJobSource, JobSourceEnum.DYNAMIC.getCode())
                                .orderByAsc(ExtJob::getId)
                )
        );
        if (dynamicJobs == null || dynamicJobs.isEmpty()) {
            log.info("未发现待装配的动态定时任务 [phase={}]", getPhase());
            return;
        }

        int loaded = 0;
        int skipped = 0;
        for (ExtJob job : dynamicJobs) {
            try {
                Optional<LocalJobRegistration> regOpt = reloadHandler.buildRegistration(job);
                if (regOpt.isEmpty()) {
                    skipped++;
                    continue;
                }
                LocalJobRegistration reg = regOpt.get();
                if (!localJobTemplate.exists(reg.getDefinition().getJobName())) {
                    localJobTemplate.register(reg.getDefinition(), reg.getHandler());
                    loaded++;
                }
            } catch (Throwable ex) {
                skipped++;
                log.warn("启动装载动态定时任务 [{}] 失败（已跳过，保留台账记录）: {}",
                        job.getJobName(), ex.getMessage(), ex);
            }
        }
        log.info("动态定时任务启动装载完成 [phase={}, total={}, loaded={}, skipped={}]",
                getPhase(), dynamicJobs.size(), loaded, skipped);
    }

    @Override
    public void stop() {
        running.set(false);
    }

    @Override
    public void stop(Runnable callback) {
        try {
            stop();
        } finally {
            if (callback != null) {
                callback.run();
            }
        }
    }
}
