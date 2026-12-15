package io.github.atengk.solid.cloud.system.facade;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.workflow.api.command.WorkflowRemoteStartCommand;
import io.github.atengk.solid.ext.workflow.api.dto.WorkflowRemoteHistoryDTO;
import io.github.atengk.solid.ext.workflow.api.dto.WorkflowRemoteInstanceDTO;
import io.github.atengk.solid.ext.workflow.api.service.RemoteWorkflowService;
import lombok.RequiredArgsConstructor;
import org.apache.dubbo.config.annotation.DubboService;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;

/**
 * 审批工作流跨模块远程契约服务 Dubbo 3 Triple 薄门面，1:1 委托至可选 {@link RemoteWorkflowService} 默认实现；
 * 扩展未启用时保障云系统节点正常启动，跨服务误调时 Fail-Closed 抛出 {@code 503}。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@DubboService
@RequiredArgsConstructor
public class RemoteWorkflowDubboFacade implements RemoteWorkflowService {

    private final ObjectProvider<RemoteWorkflowService> delegateProvider;

    @Override
    public WorkflowRemoteInstanceDTO startProcess(WorkflowRemoteStartCommand command) {
        return requireDelegate().startProcess(command);
    }

    @Override
    public WorkflowRemoteInstanceDTO getInstance(Long tenantId, Long instanceId) {
        return requireDelegate().getInstance(tenantId, instanceId);
    }

    @Override
    public WorkflowRemoteInstanceDTO withdraw(Long tenantId, Long operatorUserId, Long instanceId, String comment) {
        return requireDelegate().withdraw(tenantId, operatorUserId, instanceId, comment);
    }

    @Override
    public WorkflowRemoteInstanceDTO terminate(Long tenantId, Long operatorUserId, Long instanceId, String reason) {
        return requireDelegate().terminate(tenantId, operatorUserId, instanceId, reason);
    }

    @Override
    public List<WorkflowRemoteHistoryDTO> listTaskHistories(Long tenantId, Long instanceId) {
        return requireDelegate().listTaskHistories(tenantId, instanceId);
    }

    private RemoteWorkflowService requireDelegate() {
        RemoteWorkflowService delegate = delegateProvider.orderedStream()
                .filter(candidate -> candidate != this && !(candidate instanceof RemoteWorkflowDubboFacade))
                .findFirst()
                .orElse(null);
        if (delegate == null) {
            throw new BusinessException(
                    CommonResultCode.SERVICE_UNAVAILABLE,
                    "审批工作流服务未启用或跨服务配置不一致"
            );
        }
        return delegate;
    }
}
