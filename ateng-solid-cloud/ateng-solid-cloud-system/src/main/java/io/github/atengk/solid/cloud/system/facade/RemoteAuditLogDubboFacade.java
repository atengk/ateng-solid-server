package io.github.atengk.solid.cloud.system.facade;

import io.github.atengk.solid.system.api.command.LoginAuditCommand;
import io.github.atengk.solid.system.api.command.OperateAuditCommand;
import io.github.atengk.solid.system.api.service.RemoteAuditLogService;
import lombok.RequiredArgsConstructor;
import org.apache.dubbo.config.annotation.DubboService;

/**
 * 审计日志远程落库服务 Dubbo 3 Triple 薄门面，仅 1:1 委托至原生 {@link RemoteAuditLogService} 实现。
 *
 * @author Ateng
 * @since 2026-11-29
 */
@DubboService
@RequiredArgsConstructor
public class RemoteAuditLogDubboFacade implements RemoteAuditLogService {

    private final RemoteAuditLogService remoteAuditLogService;

    @Override
    public void recordLoginAudit(LoginAuditCommand cmd) {
        remoteAuditLogService.recordLoginAudit(cmd);
    }

    @Override
    public void recordOperateLog(OperateAuditCommand cmd) {
        remoteAuditLogService.recordOperateLog(cmd);
    }
}
