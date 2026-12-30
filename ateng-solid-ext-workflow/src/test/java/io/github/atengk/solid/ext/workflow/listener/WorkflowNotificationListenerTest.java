package io.github.atengk.solid.ext.workflow.listener;

import io.github.atengk.boot.workflow.enums.ProcessInstanceStatus;
import io.github.atengk.boot.workflow.enums.SignType;
import io.github.atengk.boot.workflow.enums.WorkflowActionType;
import io.github.atengk.boot.workflow.event.CcCreatedEvent;
import io.github.atengk.boot.workflow.event.ProcessCompletedEvent;
import io.github.atengk.boot.workflow.event.TaskCompletedEvent;
import io.github.atengk.boot.workflow.event.TaskCreatedEvent;
import io.github.atengk.boot.workflow.model.domain.ProcessInstance;
import io.github.atengk.boot.workflow.spi.repository.ProcessInstanceRepository;
import io.github.atengk.solid.common.event.UserDeletedEvent;
import io.github.atengk.solid.common.spi.message.MessageSendCommand;
import io.github.atengk.solid.common.spi.message.MessageSendService;
import io.github.atengk.solid.common.spi.message.NoopMessageSendService;
import io.github.atengk.solid.common.spi.notice.NoopNoticeSendService;
import io.github.atengk.solid.common.spi.notice.NoticeSendCommand;
import io.github.atengk.solid.common.spi.notice.NoticeSendService;
import io.github.atengk.solid.ext.workflow.api.properties.SolidExtWorkflowProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link WorkflowNotificationListener} 提交后通知联动、Opt-in 外部消息、异常隔离与离职非破坏性监听单元测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class WorkflowNotificationListenerTest {

    @Test
    @DisplayName("TaskCreatedEvent 应发送站内信深链并仅在配置模板编码时触发外部消息")
    void shouldSendNoticeAndOptInMessageOnTaskCreated() {
        SolidExtWorkflowProperties props = new SolidExtWorkflowProperties();
        props.getNotify().getMessageTemplateCodes().setTaskCreated("wf_task_created");

        ProcessInstanceRepository instanceRepo = mock(ProcessInstanceRepository.class);
        NoticeSendService noticeService = mock(NoticeSendService.class);
        MessageSendService messageService = mock(MessageSendService.class);
        when(noticeService.isAvailable()).thenReturn(true);
        when(instanceRepo.findById("1001", 88L)).thenReturn(ProcessInstance.builder()
                .id(88L)
                .tenantId("1001")
                .processKey("leave_apply")
                .title("张三年假申请")
                .starterId("10")
                .status(ProcessInstanceStatus.RUNNING)
                .build());

        WorkflowNotificationListener listener = buildListener(props, instanceRepo, noticeService, messageService);
        listener.onTaskCreated(TaskCreatedEvent.builder()
                .tenantId("1001")
                .instanceId(88L)
                .taskId(99L)
                .processKey("leave_apply")
                .versionNo(1)
                .nodeId("dept_approve")
                .nodeName("部门负责人审批")
                .assigneeId("20")
                .signType(SignType.SINGLE)
                .occurredAt(Instant.now())
                .build());

        ArgumentCaptor<NoticeSendCommand> noticeCaptor = ArgumentCaptor.forClass(NoticeSendCommand.class);
        verify(noticeService).sendNotice(noticeCaptor.capture());
        NoticeSendCommand sentNotice = noticeCaptor.getValue();
        assertThat(sentNotice.getTenantId()).isEqualTo(1001L);
        assertThat(sentNotice.getTitle()).contains("【待办审批】张三年假申请");
        assertThat(sentNotice.getTargetIds()).containsExactly(20L);
        assertThat(sentNotice.getBizUrl()).isEqualTo("/ext/workflow/workbench?tab=todo&instanceId=88&taskId=99");
        assertThat(sentNotice.getPublishTime()).isNull();
        assertThat(sentNotice.getPublishUserId()).isEqualTo(10L);

        ArgumentCaptor<MessageSendCommand> msgCaptor = ArgumentCaptor.forClass(MessageSendCommand.class);
        verify(messageService).sendAfterCommit(msgCaptor.capture());
        assertThat(msgCaptor.getValue().templateCode()).isEqualTo("wf_task_created");
        assertThat(msgCaptor.getValue().userIds()).containsExactly(20L);
        assertThat(msgCaptor.getValue().bizType()).isEqualTo("EXT_WORKFLOW_TASK");
    }

    @Test
    @DisplayName("CcCreatedEvent 应向去重后的合法接收人发送抄送通知且未配模板时不发外部消息")
    void shouldSendCcNoticeAndSkipMessageWithoutTemplate() {
        SolidExtWorkflowProperties props = new SolidExtWorkflowProperties();
        ProcessInstanceRepository instanceRepo = mock(ProcessInstanceRepository.class);
        NoticeSendService noticeService = mock(NoticeSendService.class);
        MessageSendService messageService = mock(MessageSendService.class);
        when(noticeService.isAvailable()).thenReturn(true);
        when(instanceRepo.findById("1001", 88L)).thenReturn(ProcessInstance.builder()
                .id(88L)
                .tenantId("1001")
                .title("报销审批")
                .starterId("10")
                .build());

        WorkflowNotificationListener listener = buildListener(props, instanceRepo, noticeService, messageService);
        listener.onCcCreated(CcCreatedEvent.builder()
                .tenantId("1001")
                .instanceId(88L)
                .taskId(12L)
                .nodeId("cc_hr")
                .receiverIds(List.of("30", "30", "31", "invalid"))
                .occurredAt(Instant.now())
                .build());

        ArgumentCaptor<NoticeSendCommand> noticeCaptor = ArgumentCaptor.forClass(NoticeSendCommand.class);
        verify(noticeService).sendNotice(noticeCaptor.capture());
        assertThat(noticeCaptor.getValue().getTargetIds()).containsExactly(30L, 31L);
        assertThat(noticeCaptor.getValue().getBizUrl()).isEqualTo("/ext/workflow/workbench?tab=cc&instanceId=88");
        assertThat(noticeCaptor.getValue().getPublishTime()).isNull();
        verify(messageService, never()).sendAfterCommit(any());
    }

    @Test
    @DisplayName("TaskCompletedEvent 仅在 RETURN 且实例变为 RETURNED 时通知发起人")
    void shouldNotifyStarterOnlyWhenReturnedToStart() {
        SolidExtWorkflowProperties props = new SolidExtWorkflowProperties();
        ProcessInstanceRepository instanceRepo = mock(ProcessInstanceRepository.class);
        NoticeSendService noticeService = mock(NoticeSendService.class);
        when(noticeService.isAvailable()).thenReturn(true);

        when(instanceRepo.findById("1001", 88L)).thenReturn(ProcessInstance.builder()
                .id(88L).tenantId("1001").title("采购申请").starterId("10").status(ProcessInstanceStatus.RUNNING).build());
        when(instanceRepo.findById("1001", 89L)).thenReturn(ProcessInstance.builder()
                .id(89L).tenantId("1001").title("合同申请").starterId("10").status(ProcessInstanceStatus.RETURNED).build());

        WorkflowNotificationListener listener = buildListener(props, instanceRepo, noticeService, null);
        listener.onTaskCompleted(TaskCompletedEvent.builder()
                .tenantId("1001").instanceId(88L).taskId(1L).nodeName("财务审批")
                .actionType(WorkflowActionType.APPROVE).occurredAt(Instant.now()).build());
        listener.onTaskCompleted(TaskCompletedEvent.builder()
                .tenantId("1001").instanceId(88L).taskId(2L).nodeName("财务审批")
                .actionType(WorkflowActionType.RETURN).occurredAt(Instant.now()).build());
        verify(noticeService, never()).sendNotice(any());

        listener.onTaskCompleted(TaskCompletedEvent.builder()
                .tenantId("1001").instanceId(89L).taskId(3L).nodeName("法务审批")
                .actionType(WorkflowActionType.RETURN).occurredAt(Instant.now()).build());
        ArgumentCaptor<NoticeSendCommand> captor = ArgumentCaptor.forClass(NoticeSendCommand.class);
        verify(noticeService).sendNotice(captor.capture());
        assertThat(captor.getValue().getTargetIds()).containsExactly(10L);
        assertThat(captor.getValue().getBizUrl()).isEqualTo("/ext/workflow/workbench?tab=started&instanceId=89");
        assertThat(captor.getValue().getPublishTime()).isNull();
    }

    @Test
    @DisplayName("ProcessCompletedEvent 应向发起人发送终态通知并跳过本人主动撤回 WITHDRAWN")
    void shouldNotifyOnTerminalStatusAndSkipWithdrawn() {
        SolidExtWorkflowProperties props = new SolidExtWorkflowProperties();
        ProcessInstanceRepository instanceRepo = mock(ProcessInstanceRepository.class);
        NoticeSendService noticeService = mock(NoticeSendService.class);
        when(noticeService.isAvailable()).thenReturn(true);
        when(instanceRepo.findById("1001", 90L)).thenReturn(ProcessInstance.builder()
                .id(90L).tenantId("1001").title("请假单").starterId("10").build());

        WorkflowNotificationListener listener = buildListener(props, instanceRepo, noticeService, null);
        listener.onProcessCompleted(ProcessCompletedEvent.builder()
                .tenantId("1001").instanceId(90L).finalStatus(ProcessInstanceStatus.WITHDRAWN)
                .occurredAt(Instant.now()).build());
        verify(noticeService, never()).sendNotice(any());

        listener.onProcessCompleted(ProcessCompletedEvent.builder()
                .tenantId("1001").instanceId(90L).finalStatus(ProcessInstanceStatus.APPROVED)
                .occurredAt(Instant.now()).build());
        listener.onProcessCompleted(ProcessCompletedEvent.builder()
                .tenantId("1001").instanceId(90L).finalStatus(ProcessInstanceStatus.TERMINATED)
                .occurredAt(Instant.now()).build());

        ArgumentCaptor<NoticeSendCommand> captor = ArgumentCaptor.forClass(NoticeSendCommand.class);
        verify(noticeService, org.mockito.Mockito.times(2)).sendNotice(captor.capture());
        assertThat(captor.getAllValues().get(0).getTitle()).contains("已通过");
        assertThat(captor.getAllValues().get(0).getPublishTime()).isNull();
        assertThat(captor.getAllValues().get(1).getTitle()).contains("已被管理员终止");
        assertThat(captor.getAllValues().get(1).getPublishTime()).isNull();
    }

    @Test
    @DisplayName("Noop 服务应静默跳过且通知异常不得向外抛出破坏审批主事务")
    void shouldSkipNoopAndIsolateExceptions() {
        SolidExtWorkflowProperties props = new SolidExtWorkflowProperties();
        props.getNotify().getMessageTemplateCodes().setTaskCreated("tpl_task");
        ProcessInstanceRepository instanceRepo = mock(ProcessInstanceRepository.class);
        when(instanceRepo.findById("1001", 91L)).thenReturn(ProcessInstance.builder()
                .id(91L).tenantId("1001").title("异常隔离单").starterId("10").build());

        WorkflowNotificationListener noopListener = buildListener(
                props, instanceRepo, new NoopNoticeSendService(), new NoopMessageSendService());
        assertThatCode(() -> noopListener.onTaskCreated(TaskCreatedEvent.builder()
                .tenantId("1001").instanceId(91L).taskId(1L).assigneeId("20").occurredAt(Instant.now()).build()))
                .doesNotThrowAnyException();

        NoticeSendService brokenNotice = mock(NoticeSendService.class);
        MessageSendService brokenMsg = mock(MessageSendService.class);
        when(brokenNotice.isAvailable()).thenReturn(true);
        doThrow(new IllegalStateException("notice down")).when(brokenNotice).sendNotice(any());
        doThrow(new IllegalStateException("msg down")).when(brokenMsg).sendAfterCommit(any());

        WorkflowNotificationListener brokenListener = buildListener(props, instanceRepo, brokenNotice, brokenMsg);
        assertThatCode(() -> brokenListener.onTaskCreated(TaskCreatedEvent.builder()
                .tenantId("1001").instanceId(91L).taskId(2L).assigneeId("20").occurredAt(Instant.now()).build()))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("UserDeletedEvent 监听严禁对在途实例与仓储执行任何删改或终止操作")
    void shouldNeverMutateWorkflowStateOnUserDeleted() {
        SolidExtWorkflowProperties props = new SolidExtWorkflowProperties();
        ProcessInstanceRepository instanceRepo = mock(ProcessInstanceRepository.class);
        NoticeSendService noticeService = mock(NoticeSendService.class);
        WorkflowNotificationListener listener = buildListener(props, instanceRepo, noticeService, null);

        listener.onUserDeleted(UserDeletedEvent.builder()
                .tenantId(1001L)
                .userIds(List.of(20L, 21L))
                .build());

        verifyNoInteractions(instanceRepo, noticeService);
    }

    private static WorkflowNotificationListener buildListener(
            SolidExtWorkflowProperties props,
            ProcessInstanceRepository instanceRepo,
            NoticeSendService noticeService,
            MessageSendService messageService
    ) {
        Map<String, Object> beans = new java.util.LinkedHashMap<>();
        if (noticeService != null) {
            beans.put("noticeSendService", noticeService);
        }
        if (messageService != null) {
            beans.put("messageSendService", messageService);
        }
        StaticListableBeanFactory factory = new StaticListableBeanFactory(beans);
        return new WorkflowNotificationListener(
                props,
                instanceRepo,
                factory.getBeanProvider(NoticeSendService.class),
                factory.getBeanProvider(MessageSendService.class)
        );
    }
}
