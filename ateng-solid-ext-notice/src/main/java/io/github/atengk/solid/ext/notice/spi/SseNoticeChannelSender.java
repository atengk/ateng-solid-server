package io.github.atengk.solid.ext.notice.spi;

import io.github.atengk.boot.realtime.model.RealtimeMessage;
import io.github.atengk.boot.realtime.template.RealtimeTemplate;
import io.github.atengk.solid.ext.notice.enums.NoticeTargetTypeEnum;
import io.github.atengk.solid.ext.notice.properties.SolidExtNoticeProperties;
import io.github.atengk.solid.ext.notice.support.ExtNoticeContextSupport;
import io.github.atengk.solid.ext.notice.vo.NoticeSseEnvelopeVO;
import lombok.RequiredArgsConstructor;
import org.springframework.util.CollectionUtils;

import java.util.List;

/**
 * 基于 {@code ateng-boot-realtime}（{@link RealtimeTemplate}）的事务后 SSE 通知轻量信封推送通道实现。
 * 全员公告走单条租户广播，定向通知分批精确投递至目标用户的归属租户会话；推送失败由调用方记录告警不回滚主库。
 *
 * @author Ateng
 * @since 2026-12-05
 */
@RequiredArgsConstructor
public class SseNoticeChannelSender implements NoticeChannelSender {

    private final RealtimeTemplate realtimeTemplate;
    private final SolidExtNoticeProperties noticeProperties;

    /**
     * 在通知落库事务提交后向归属租户在线 SSE 会话发送 {@code event = "notice"} 轻量摘要信封。
     *
     * @param context 通知派发上下文
     */
    @Override
    public void sendAfterCommit(NoticeDispatchContext context) {
        if (context == null || context.getTenantId() == null) {
            return;
        }
        if (!noticeProperties.isEnabled() || !noticeProperties.isRealtimeEnabled()) {
            return;
        }
        NoticeSseEnvelopeVO envelope = NoticeSseEnvelopeVO.builder()
                .noticeId(context.getNoticeId())
                .title(context.getTitle())
                .noticeType(context.getNoticeType())
                .level(context.getLevel())
                .publishTime(context.getPublishTime())
                .bizUrl(context.getBizUrl())
                .build();
        String eventId = context.getNoticeId() != null ? String.valueOf(context.getNoticeId()) : null;
        RealtimeMessage<NoticeSseEnvelopeVO> message = RealtimeMessage.of(
                eventId,
                RealtimeMessage.EVENT_NOTICE,
                envelope
        );

        if (NoticeTargetTypeEnum.ALL.getCode().equals(context.getTargetType())) {
            realtimeTemplate.sendToTenant(context.getTenantId(), message);
            return;
        }

        List<Long> recipientUserIds = context.getRecipientUserIds();
        if (CollectionUtils.isEmpty(recipientUserIds)) {
            return;
        }
        int chunkSize = Math.min(Math.max(1, noticeProperties.getReceiptBatchSize()), ExtNoticeContextSupport.MAX_SQL_CHUNK_SIZE);
        for (List<Long> chunk : ExtNoticeContextSupport.partition(recipientUserIds, chunkSize)) {
            for (Long userId : chunk) {
                if (userId != null && userId > 0L) {
                    realtimeTemplate.sendToUser(String.valueOf(userId), context.getTenantId(), message);
                }
            }
        }
    }
}
