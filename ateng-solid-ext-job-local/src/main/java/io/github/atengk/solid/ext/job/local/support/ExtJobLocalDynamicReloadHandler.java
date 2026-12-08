package io.github.atengk.solid.ext.job.local.support;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.job.local.handler.JobHandler;
import io.github.atengk.boot.job.local.model.JobDefinition;
import io.github.atengk.boot.job.local.sync.LocalJobDynamicReloadHandler;
import io.github.atengk.boot.job.local.sync.LocalJobRegistration;
import io.github.atengk.solid.ext.job.local.entity.ExtJob;
import io.github.atengk.solid.ext.job.local.enums.JobSourceEnum;
import io.github.atengk.solid.ext.job.local.mapper.ExtJobMapper;
import io.github.atengk.solid.ext.job.local.spi.SolidLocalJobHandler;
import io.github.atengk.solid.ext.job.local.spi.SolidLocalJobHandlerRegistry;
import io.github.atengk.solid.ext.job.local.storage.DbJobMetadataRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;

import java.util.Map;
import java.util.Optional;

/**
 * 动态任务按需重建与跨节点 {@code RELOAD} 同步处理器，将持久化台账转换为底座受管 {@link LocalJobRegistration}。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Slf4j
@RequiredArgsConstructor
public class ExtJobLocalDynamicReloadHandler implements LocalJobDynamicReloadHandler {

    private final ExtJobMapper extJobMapper;
    private final SolidLocalJobHandlerRegistry handlerRegistry;
    private final ExtJobLocalParamSupport paramSupport;

    @Override
    public Optional<LocalJobRegistration> reload(String jobName) {
        if (!StringUtils.hasText(jobName)) {
            return Optional.empty();
        }
        String trimmedName = jobName.trim();
        ExtJob entity = TenantContextHolder.runWithoutTenant(() ->
                extJobMapper.selectOne(
                        Wrappers.<ExtJob>lambdaQuery()
                                .eq(ExtJob::getJobName, trimmedName)
                                .eq(ExtJob::getJobSource, JobSourceEnum.DYNAMIC.getCode())
                                .last("LIMIT 1")
                )
        );
        if (entity == null) {
            return Optional.empty();
        }
        return buildRegistration(entity);
    }

    /**
     * 基于持久层 {@link ExtJob} 实体构建 {@link LocalJobRegistration}；若声明的白名单处理器缺失则返回空并告警。
     *
     * @param entity 动态任务台账实体
     * @return 任务注册载体 {@link Optional}
     */
    public Optional<LocalJobRegistration> buildRegistration(ExtJob entity) {
        if (entity == null || !JobSourceEnum.DYNAMIC.getCode().equals(entity.getJobSource())) {
            return Optional.empty();
        }
        String handlerCode = entity.getHandlerCode();
        Optional<SolidLocalJobHandler> handlerOpt = handlerRegistry.findHandler(handlerCode);
        if (handlerOpt.isEmpty()) {
            log.warn("动态任务 [{}] 声明的白名单处理器 [{}] 未在当前节点注册，保持只读 MISSING_HANDLER 状态",
                    entity.getJobName(), handlerCode);
            return Optional.empty();
        }
        SolidLocalJobHandler targetHandler = handlerOpt.get();
        JobDefinition definition = DbJobMetadataRepository.toJobDefinition(entity);
        String defaultParamsJson = entity.getDefaultParams();
        JobHandler adaptedHandler = context -> {
            Map<String, Object> runtimeParams = context != null ? context.getParams() : null;
            Map<String, Object> effectiveParams = paramSupport.mergeEffectiveParams(defaultParamsJson, runtimeParams);
            return targetHandler.execute(context, effectiveParams);
        };
        return Optional.of(LocalJobRegistration.of(definition, adaptedHandler));
    }
}
