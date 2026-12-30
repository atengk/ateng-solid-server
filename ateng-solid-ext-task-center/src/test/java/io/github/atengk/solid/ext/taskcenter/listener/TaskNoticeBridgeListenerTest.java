package io.github.atengk.solid.ext.taskcenter.listener;

import io.github.atengk.solid.common.spi.notice.NoticeSendCommand;
import io.github.atengk.solid.common.spi.notice.NoticeSendService;
import io.github.atengk.solid.common.spi.task.AsyncTaskFinishedEvent;
import io.github.atengk.solid.common.spi.task.AsyncTaskStatus;
import io.github.atengk.solid.common.spi.task.AsyncTaskType;
import io.github.atengk.solid.ext.taskcenter.properties.SolidExtTaskCenterProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link TaskNoticeBridgeListener} 终态通知桥接策略、归属租户回流与异常隔离单元测试。
 *
 * @author Ateng
 * @since 2026-12-30
 */
class TaskNoticeBridgeListenerTest {

    @Test
    @DisplayName("SUCCESS/PARTIAL_SUCCESS/FAILED 应当向提交人归属租户立即发送合规深链站内信，CANCELLED 应当跳过")
    @SuppressWarnings("unchecked")
    void shouldDispatchNoticeForNonCancelledTerminalStatesAndSkipCancelled() {
        SolidExtTaskCenterProperties props = new SolidExtTaskCenterProperties();
        NoticeSendService noticeSendService = Mockito.mock(NoticeSendService.class);
        when(noticeSendService.isAvailable()).thenReturn(true);
        ObjectProvider<NoticeSendService> provider = Mockito.mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(noticeSendService);

        TaskNoticeBridgeListener listener = new TaskNoticeBridgeListener(props, provider);

        // 1. 平台超管在租户 9910 观察态提交的导出任务成功 -> 投递至归属租户 0、NORMAL、publishTime=null
        listener.onTaskFinished(AsyncTaskFinishedEvent.builder()
                .tenantId(9910L)
                .operatorOwnerTenantId(0L)
                .taskId(10001L)
                .operatorUserId(1L)
                .taskCode("sys_user_export")
                .taskName("用户列表导出")
                .taskType(AsyncTaskType.EXPORT)
                .finalStatus(AsyncTaskStatus.SUCCESS)
                .totalCount(100L)
                .successCount(100L)
                .failCount(0L)
                .hasArtifact(true)
                .finishedAt(LocalDateTime.now())
                .build());

        ArgumentCaptor<NoticeSendCommand> captor = ArgumentCaptor.forClass(NoticeSendCommand.class);
        verify(noticeSendService).sendNotice(captor.capture());
        NoticeSendCommand successCmd = captor.getValue();
        assertThat(successCmd.getTenantId()).isEqualTo(0L);
        assertThat(successCmd.getNoticeType()).isEqualTo("MESSAGE");
        assertThat(successCmd.getLevel()).isEqualTo("NORMAL");
        assertThat(successCmd.getTargetType()).isEqualTo("USER");
        assertThat(successCmd.getTargetIds()).containsExactly(1L);
        assertThat(successCmd.getBizUrl()).isEqualTo("/ext/task-center?taskId=10001");
        assertThat(successCmd.getPublishTime()).isNull();

        // 2. FAILED 终态 -> level=IMPORTANT，包含失败摘要；未填 operatorOwnerTenantId 时兼容回退 tenantId
        Mockito.reset(noticeSendService);
        when(noticeSendService.isAvailable()).thenReturn(true);
        listener.onTaskFinished(AsyncTaskFinishedEvent.builder()
                .tenantId(2002L)
                .taskId(10002L)
                .operatorUserId(88L)
                .taskCode("sys_user_import")
                .taskName("批量用户导入")
                .taskType(AsyncTaskType.IMPORT)
                .finalStatus(AsyncTaskStatus.FAILED)
                .errorMessage("表头校验失败")
                .finishedAt(LocalDateTime.now())
                .build());

        verify(noticeSendService).sendNotice(captor.capture());
        NoticeSendCommand failedCmd = captor.getValue();
        assertThat(failedCmd.getTenantId()).isEqualTo(2002L);
        assertThat(failedCmd.getLevel()).isEqualTo("IMPORTANT");
        assertThat(failedCmd.getContent()).contains("表头校验失败");
        assertThat(failedCmd.getBizUrl()).isEqualTo("/ext/task-center?taskId=10002");
        assertThat(failedCmd.getPublishTime()).isNull();

        // 3. PARTIAL_SUCCESS -> level=NORMAL
        Mockito.reset(noticeSendService);
        when(noticeSendService.isAvailable()).thenReturn(true);
        listener.onTaskFinished(AsyncTaskFinishedEvent.builder()
                .tenantId(2002L)
                .operatorOwnerTenantId(2002L)
                .taskId(10003L)
                .operatorUserId(88L)
                .taskCode("sys_user_import")
                .taskName("分段导入")
                .taskType(AsyncTaskType.IMPORT)
                .finalStatus(AsyncTaskStatus.PARTIAL_SUCCESS)
                .totalCount(10L)
                .successCount(8L)
                .failCount(2L)
                .finishedAt(LocalDateTime.now())
                .build());

        verify(noticeSendService).sendNotice(captor.capture());
        assertThat(captor.getValue().getLevel()).isEqualTo("NORMAL");
        assertThat(captor.getValue().getBizUrl()).isEqualTo("/ext/task-center?taskId=10003");

        // 4. CANCELLED 明确跳过不发信
        Mockito.reset(noticeSendService);
        when(noticeSendService.isAvailable()).thenReturn(true);
        listener.onTaskFinished(AsyncTaskFinishedEvent.builder()
                .tenantId(2002L)
                .operatorOwnerTenantId(2002L)
                .taskId(10004L)
                .operatorUserId(88L)
                .taskCode("sys_user_export")
                .taskName("取消导出")
                .taskType(AsyncTaskType.EXPORT)
                .finalStatus(AsyncTaskStatus.CANCELLED)
                .finishedAt(LocalDateTime.now())
                .build());
        verify(noticeSendService, never()).sendNotice(any());
    }

    @Test
    @DisplayName("关闭 notifyEnabled、通知服务不可用或发信抛出异常时应当安全降级不抛出")
    @SuppressWarnings("unchecked")
    void shouldSwallowFailuresAndRespectSwitch() {
        SolidExtTaskCenterProperties props = new SolidExtTaskCenterProperties();
        NoticeSendService noticeSendService = Mockito.mock(NoticeSendService.class);
        ObjectProvider<NoticeSendService> provider = Mockito.mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(noticeSendService);

        TaskNoticeBridgeListener listener = new TaskNoticeBridgeListener(props, provider);
        AsyncTaskFinishedEvent event = AsyncTaskFinishedEvent.builder()
                .tenantId(10L)
                .operatorOwnerTenantId(10L)
                .taskId(20001L)
                .operatorUserId(99L)
                .taskCode("stub")
                .taskName("测试任务")
                .taskType(AsyncTaskType.EXPORT)
                .finalStatus(AsyncTaskStatus.SUCCESS)
                .build();

        // notifyEnabled=false 时不触发发信
        props.setNotifyEnabled(false);
        when(noticeSendService.isAvailable()).thenReturn(true);
        listener.onTaskFinished(event);
        verify(noticeSendService, never()).sendNotice(any());

        // noticeSendService.isAvailable()=false 时不触发发信
        props.setNotifyEnabled(true);
        when(noticeSendService.isAvailable()).thenReturn(false);
        listener.onTaskFinished(event);
        verify(noticeSendService, never()).sendNotice(any());

        // 发信异常时必须吞掉不阻断任务终态
        when(noticeSendService.isAvailable()).thenReturn(true);
        when(noticeSendService.sendNotice(any())).thenThrow(new RuntimeException("模拟通知库故障"));
        assertThatCode(() -> listener.onTaskFinished(event)).doesNotThrowAnyException();
    }
}
