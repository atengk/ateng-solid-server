package io.github.atengk.solid.cloud.auth;

import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.solid.cloud.auth.event.CloudDomainEventPublisher;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.LogStatusEnum;
import io.github.atengk.solid.common.event.DomainEvent;
import io.github.atengk.solid.common.event.LoginAuditEvent;
import io.github.atengk.solid.system.api.command.LoginAuditCommand;
import io.github.atengk.solid.system.api.service.RemoteAuditLogService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.Serial;
import java.time.LocalDateTime;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link CloudDomainEventPublisher} 单元测试，
 * 验证 {@link LoginAuditEvent} 全字段转换、受管异步线程池 + {@code AsyncContext} 上下文快照透传、
 * 远程异常与线程池拒绝容错隔离、非审计领域事件进程内透传及提交后发布绑定行为。
 *
 * @author Ateng
 * @since 2026-11-29
 */
class CloudDomainEventPublisherTest {

    private static final String TRACE_ID = "trace-cloud-auth-audit-001";

    @AfterEach
    void clearThreadContexts() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        MDC.clear();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    @Test
    @DisplayName("LoginAuditEvent 应当经受管线程池异步投递为 12 字段对称的 LoginAuditCommand 且透传上下文快照")
    void shouldDispatchLoginAuditEventAsynchronouslyWithContextSnapshot() throws InterruptedException {
        ApplicationEventPublisher appPublisher = mock(ApplicationEventPublisher.class);
        RemoteAuditLogService auditLogService = mock(RemoteAuditLogService.class);
        AtomicReference<Thread> workerRef = new AtomicReference<>();
        Executor singleThreadExecutor = task -> {
            Thread worker = new Thread(task, "cloud-audit-test-worker");
            workerRef.set(worker);
            worker.start();
        };
        CloudDomainEventPublisher publisher = new CloudDomainEventPublisher(
                appPublisher, auditLogService, fixedProvider(singleThreadExecutor)
        );

        TenantContextHolder.setTenantId(2001L);
        UserContextHolder.setUserId(88L);
        MDC.put("traceId", TRACE_ID);

        CountDownLatch capturedLatch = new CountDownLatch(1);
        AtomicReference<String> asyncTenantId = new AtomicReference<>();
        AtomicReference<String> asyncUserId = new AtomicReference<>();
        AtomicReference<String> asyncMdcTraceId = new AtomicReference<>();
        ArgumentCaptor<LoginAuditCommand> captor = ArgumentCaptor.forClass(LoginAuditCommand.class);

        doAnswer(invocation -> {
            asyncTenantId.set(TenantContextHolder.getExplicit());
            asyncUserId.set(UserContextHolder.getExplicit());
            asyncMdcTraceId.set(MDC.get("traceId"));
            capturedLatch.countDown();
            return null;
        }).when(auditLogService).recordLoginAudit(captor.capture());

        LocalDateTime now = LocalDateTime.of(2026, 11, 29, 13, 15, 0);
        publisher.publish(buildSampleLoginAuditEvent(now));

        assertThat(capturedLatch.await(3, TimeUnit.SECONDS)).isTrue();
        if (workerRef.get() != null) {
            workerRef.get().join(3000);
        }
        assertLoginAuditCommandFields(captor.getValue(), now);
        assertThat(asyncTenantId.get()).isEqualTo("2001");
        assertThat(asyncUserId.get()).isEqualTo("88");
        assertThat(asyncMdcTraceId.get()).isEqualTo(TRACE_ID);
        verifyNoInteractions(appPublisher);
    }

    private static LoginAuditEvent buildSampleLoginAuditEvent(LocalDateTime occurredAt) {
        return LoginAuditEvent.builder()
                .eventId("evt-login-123")
                .occurredAt(occurredAt)
                .tenantId(2001L)
                .traceId(TRACE_ID)
                .userId(88L)
                .username("alice")
                .loginType(SolidConstants.ADMIN_LOGIN_TYPE)
                .clientIp("10.0.0.18")
                .userAgent("Mozilla/5.0")
                .status(LogStatusEnum.SUCCESS.getCode())
                .action(LoginAuditEvent.ACTION_LOGIN)
                .message("登录成功")
                .build();
    }

    private static void assertLoginAuditCommandFields(LoginAuditCommand cmd, LocalDateTime expectedOccurredAt) {
        assertThat(cmd.getEventId()).isEqualTo("evt-login-123");
        assertThat(cmd.getOccurredAt()).isEqualTo(expectedOccurredAt);
        assertThat(cmd.getTenantId()).isEqualTo(2001L);
        assertThat(cmd.getTraceId()).isEqualTo(TRACE_ID);
        assertThat(cmd.getUserId()).isEqualTo(88L);
        assertThat(cmd.getUsername()).isEqualTo("alice");
        assertThat(cmd.getLoginType()).isEqualTo(SolidConstants.ADMIN_LOGIN_TYPE);
        assertThat(cmd.getClientIp()).isEqualTo("10.0.0.18");
        assertThat(cmd.getUserAgent()).isEqualTo("Mozilla/5.0");
        assertThat(cmd.getStatus()).isEqualTo(LogStatusEnum.SUCCESS.getCode());
        assertThat(cmd.getAction()).isEqualTo(LoginAuditEvent.ACTION_LOGIN);
        assertThat(cmd.getMessage()).isEqualTo("登录成功");
    }

    @Test
    @DisplayName("远程审计超时/抛出异常或线程池满拒收时应当仅记日志且绝不阻断认证主业务")
    void shouldSwallowRemoteExceptionAndRejectedExecution() {
        ApplicationEventPublisher appPublisher = mock(ApplicationEventPublisher.class);
        RemoteAuditLogService auditLogService = mock(RemoteAuditLogService.class);
        doThrow(new RuntimeException("dubbo timeout")).when(auditLogService).recordLoginAudit(any());

        Executor directExecutor = Runnable::run;
        CloudDomainEventPublisher directPublisher = new CloudDomainEventPublisher(
                appPublisher, auditLogService, fixedProvider(directExecutor)
        );
        LoginAuditEvent event = LoginAuditEvent.builder()
                .eventId("evt-fail-1")
                .tenantId(0L)
                .username("superadmin")
                .action(LoginAuditEvent.ACTION_LOGOUT)
                .status(LogStatusEnum.SUCCESS.getCode())
                .build();

        assertThatCode(() -> directPublisher.publish(event)).doesNotThrowAnyException();
        verify(auditLogService).recordLoginAudit(any());

        Executor rejectingExecutor = task -> {
            throw new RejectedExecutionException("queue full");
        };
        CloudDomainEventPublisher rejectedPublisher = new CloudDomainEventPublisher(
                appPublisher, auditLogService, fixedProvider(rejectingExecutor)
        );
        assertThatCode(() -> rejectedPublisher.publish(event)).doesNotThrowAnyException();

        CloudDomainEventPublisher noExecutorPublisher = new CloudDomainEventPublisher(
                appPublisher, auditLogService, fixedProvider(null)
        );
        assertThatCode(() -> noExecutorPublisher.publish(event)).doesNotThrowAnyException();
        verifyNoInteractions(appPublisher);
    }

    @Test
    @DisplayName("普通领域事件应透传至进程内 ApplicationEventPublisher，且 publishAfterCommit 遵守事务回调")
    void shouldForwardNonLoginAuditEventsAndHonorAfterCommit() {
        ApplicationEventPublisher appPublisher = mock(ApplicationEventPublisher.class);
        RemoteAuditLogService auditLogService = mock(RemoteAuditLogService.class);
        CloudDomainEventPublisher publisher = new CloudDomainEventPublisher(
                appPublisher, auditLogService, fixedProvider(Runnable::run)
        );

        DomainEvent customEvent = new SampleCustomEvent();
        publisher.publish(customEvent);
        publisher.publishAfterCommit(customEvent);
        verify(appPublisher, times(2)).publishEvent(customEvent);
        verifyNoInteractions(auditLogService);

        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        LoginAuditEvent afterCommitEvent = LoginAuditEvent.builder()
                .eventId("evt-tx-commit")
                .tenantId(0L)
                .username("tx_user")
                .action(LoginAuditEvent.ACTION_LOGIN)
                .status(LogStatusEnum.SUCCESS.getCode())
                .build();

        publisher.publishAfterCommit(afterCommitEvent);
        verifyNoInteractions(auditLogService);

        for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
            sync.afterCommit();
        }
        verify(auditLogService).recordLoginAudit(any());
        verifyNoMoreInteractions(auditLogService);

        assertThatThrownBy(() -> publisher.publish(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> publisher.publishAfterCommit(null)).isInstanceOf(NullPointerException.class);
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<Executor> fixedProvider(Executor executor) {
        ObjectProvider<Executor> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(executor);
        return provider;
    }

    private static final class SampleCustomEvent implements DomainEvent {
        @Serial
        private static final long serialVersionUID = 1L;

        @Override
        public String getEventId() {
            return "evt-custom-1";
        }

        @Override
        public LocalDateTime getOccurredAt() {
            return LocalDateTime.of(2026, 11, 29, 13, 15, 0);
        }

        @Override
        public Long getTenantId() {
            return 0L;
        }

        @Override
        public String getTraceId() {
            return TRACE_ID;
        }
    }
}
