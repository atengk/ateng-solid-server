package io.github.atengk.solid.ext.job.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.job.engine.JobEngine;
import io.github.atengk.job.transport.http.protocol.WorkerAuthMode;
import io.github.atengk.job.worker.spring.autoconfigure.AtengJobWorkerLifecycle;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.job.enums.ExtJobMode;
import io.github.atengk.solid.ext.job.properties.SolidExtJobProperties;
import io.github.atengk.solid.ext.job.support.ExtJobAccessResolver;
import io.github.atengk.solid.ext.job.vo.ExtJobMetaVO;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 分布式任务调度扩展（{@code ext-job}）前端嵌入挂载元数据与本节点运行态摘要接口（兼容内嵌与外接双模式）。
 *
 * @author Ateng
 * @since 2027-01-01
 */
@RestController
@RequestMapping("/admin/ext/job")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.job", name = "enabled", havingValue = "true")
public class ExtJobMetaController {

    /**
     * 同源受权控制台入口路径（带尾斜杠，确保控制台相对资源解析稳定无额外 302）
     */
    public static final String CONSOLE_ENTRY_URL = SolidExtJobProperties.CONSOLE_PROXY_PREFIX + "/ateng-job/";

    private final SolidExtJobProperties properties;
    private final ExtJobAccessResolver accessResolver;
    private final ObjectProvider<AtengJobWorkerLifecycle> workerLifecycleProvider;
    private final ObjectProvider<JobEngine> jobEngineProvider;

    /**
     * 获取当前登录主体的调度控制台嵌入元数据、运行模式、请求头约定与本节点执行器运行摘要。
     *
     * @return 前端挂载元数据视图
     */
    @GetMapping("/meta")
    @SaCheckPermission(value = "ext:job:read", type = SolidConstants.ADMIN_LOGIN_TYPE)
    public Result<ExtJobMetaVO> getMeta() {
        ExtJobAccessResolver.ExtJobActorSnapshot actor = accessResolver.resolveCurrentActor();
        ExtJobMode mode = properties.resolveEffectiveMode();
        SolidExtJobProperties.ConsoleProperties console = properties.getConsole();

        boolean workerRunning;
        String workerAuthMode;
        boolean upstreamConfigured;

        if (mode == ExtJobMode.EMBEDDED) {
            JobEngine engine = jobEngineProvider != null ? jobEngineProvider.getIfAvailable() : null;
            workerRunning = engine != null && engine.isRunning();
            workerAuthMode = "EMBEDDED";
            upstreamConfigured = true;
        } else {
            AtengJobWorkerLifecycle lifecycle = workerLifecycleProvider != null
                    ? workerLifecycleProvider.getIfAvailable()
                    : null;
            workerRunning = lifecycle != null && lifecycle.isRunning();
            WorkerAuthMode authMode = properties.getWorkerAuthMode() != null
                    ? properties.getWorkerAuthMode()
                    : WorkerAuthMode.HMAC_SHA256;
            workerAuthMode = authMode.name();
            upstreamConfigured = StringUtils.hasText(properties.resolveConsoleUpstreamUrl());
        }

        ExtJobMetaVO meta = new ExtJobMetaVO(
                mode.configValue(),
                CONSOLE_ENTRY_URL,
                console.resolveAuthHeaderName(),
                console.getAuthHeaderPrefix() != null ? console.getAuthHeaderPrefix() : "",
                console.resolveTenantHeaderName(),
                actor.multiTenantEnabled(),
                actor.initialTenantScope(),
                actor.canSwitchTenant(),
                properties.isWorkerEnabled(),
                properties.resolveEffectiveWorkerGroup(),
                workerRunning,
                workerAuthMode,
                upstreamConfigured,
                actor.solidPermissions(),
                actor.allowedWorkerGroups()
        );
        return Result.success(meta);
    }
}
