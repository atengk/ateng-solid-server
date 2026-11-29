package io.github.atengk.solid.cloud.auth.event;

import io.github.atengk.boot.core.context.AsyncContext;
import io.github.atengk.boot.core.util.TransactionUtil;
import io.github.atengk.solid.common.event.DomainEvent;
import io.github.atengk.solid.common.event.DomainEventPublisher;
import io.github.atengk.solid.common.event.LoginAuditEvent;
import io.github.atengk.solid.system.api.command.LoginAuditCommand;
import io.github.atengk.solid.system.api.service.RemoteAuditLogService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.concurrent.Executor;

/**
 * 微服务认证壳 {@code @Primary} 跨服领域事件发布器（零 MQ 异步审计桥）：
 * 拦截 {@link LoginAuditEvent} 并经受管异步线程池配合 {@link AsyncContext#wrap(Runnable)} 异步投递至
 * {@link RemoteAuditLogService#recordLoginAudit(LoginAuditCommand)}，审计异常仅记录日志绝不阻断认证主流程；
 * 其余领域事件保留透传至进程内 {@link ApplicationEventPublisher}。
 *
 * @author Ateng
 * @since 2026-11-29
 */
@Slf4j
@Primary
@Component
public class CloudDomainEventPublisher implements DomainEventPublisher {

    private final ApplicationEventPublisher eventPublisher;
    private final RemoteAuditLogService remoteAuditLogService;
    private final ObjectProvider<Executor> asyncExecutorProvider;

    /**
     * 构造跨服领域事件发布器（显式绑定受管应用级异步执行器）。
     *
     * @param eventPublisher        Spring 进程内事件发布器
     * @param remoteAuditLogService 远程审计服务 Dubbo 契约
     * @param asyncExecutorProvider 受管异步线程池（{@code applicationTaskExecutor}）提供器
     */
    public CloudDomainEventPublisher(
            ApplicationEventPublisher eventPublisher,
            RemoteAuditLogService remoteAuditLogService,
            @Qualifier("applicationTaskExecutor") ObjectProvider<Executor> asyncExecutorProvider
    ) {
        this.eventPublisher = eventPublisher;
        this.remoteAuditLogService = remoteAuditLogService;
        this.asyncExecutorProvider = asyncExecutorProvider;
    }

    @Override
    public void publish(DomainEvent event) {
        Objects.requireNonNull(event, "event 不能为空");
        if (event instanceof LoginAuditEvent loginAuditEvent) {
            dispatchLoginAuditSafely(loginAuditEvent);
            return;
        }
        eventPublisher.publishEvent(event);
    }

    @Override
    public void publishAfterCommit(DomainEvent event) {
        Objects.requireNonNull(event, "event 不能为空");
        if (event instanceof LoginAuditEvent loginAuditEvent) {
            TransactionUtil.executeAfterCommit(
                    AsyncContext.wrap(() -> dispatchLoginAuditSafely(loginAuditEvent))
            );
            return;
        }
        TransactionUtil.executeAfterCommit(AsyncContext.wrap(() -> eventPublisher.publishEvent(event)));
    }

    private void dispatchLoginAuditSafely(LoginAuditEvent event) {
        LoginAuditCommand command = toLoginAuditCommand(event);
        Runnable wrappedTask = AsyncContext.wrap(() -> invokeRemoteLoginAudit(command));
        try {
            Executor executor = asyncExecutorProvider.getIfAvailable();
            if (executor == null) {
                log.warn("未检测到受管应用异步执行器，登录审计降级为当前线程同步投递: eventId={}, traceId={}",
                        event.getEventId(), event.getTraceId());
                wrappedTask.run();
                return;
            }
            executor.execute(wrappedTask);
        } catch (RuntimeException ex) {
            log.error("提交异步登录审计投递任务被拒绝或失败: eventId={}, traceId={}, username={}",
                    event.getEventId(), event.getTraceId(), event.getUsername(), ex);
        }
    }

    private void invokeRemoteLoginAudit(LoginAuditCommand command) {
        try {
            remoteAuditLogService.recordLoginAudit(command);
        } catch (RuntimeException ex) {
            log.error("跨服异步投递登录审计失败: eventId={}, traceId={}, username={}",
                    command.getEventId(), command.getTraceId(), command.getUsername(), ex);
        }
    }

    private static LoginAuditCommand toLoginAuditCommand(LoginAuditEvent event) {
        return LoginAuditCommand.builder()
                .eventId(event.getEventId())
                .occurredAt(event.getOccurredAt())
                .tenantId(event.getTenantId())
                .traceId(event.getTraceId())
                .userId(event.getUserId())
                .username(event.getUsername())
                .loginType(event.getLoginType())
                .clientIp(event.getClientIp())
                .userAgent(event.getUserAgent())
                .status(event.getStatus())
                .action(event.getAction())
                .message(event.getMessage())
                .build();
    }
}
