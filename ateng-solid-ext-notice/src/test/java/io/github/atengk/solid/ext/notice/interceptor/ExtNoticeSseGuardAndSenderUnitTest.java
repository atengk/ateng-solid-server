package io.github.atengk.solid.ext.notice.interceptor;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.realtime.auth.RealtimeHandshakeContext;
import io.github.atengk.boot.realtime.model.RealtimeMessage;
import io.github.atengk.boot.realtime.properties.RealtimeProperties;
import io.github.atengk.boot.realtime.template.RealtimeTemplate;
import io.github.atengk.solid.ext.notice.autoconfigure.ExtNoticeRealtimeTenantAutoConfiguration;
import io.github.atengk.solid.ext.notice.enums.ExtNoticeResultCode;
import io.github.atengk.solid.ext.notice.enums.NoticeTargetTypeEnum;
import io.github.atengk.solid.ext.notice.properties.SolidExtNoticeProperties;
import io.github.atengk.solid.ext.notice.spi.NoticeDispatchContext;
import io.github.atengk.solid.ext.notice.spi.SseNoticeChannelSender;
import io.github.atengk.solid.ext.notice.support.ExtNoticePersonalAccessSupport;
import io.github.atengk.solid.ext.notice.support.ExtNoticePersonalAccessSupport.PersonalActor;
import io.github.atengk.solid.ext.notice.vo.NoticeSseEnvelopeVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link ExtNoticeSseGuardInterceptor} 与 {@link SseNoticeChannelSender} 核心守卫及推送信封单元测试。
 *
 * @author Ateng
 * @since 2026-12-05
 */
class ExtNoticeSseGuardAndSenderUnitTest {

    @Test
    @DisplayName("前置拦截器应当拦截查询参数覆盖、只开实时开关与未开通套餐归属租户")
    void shouldEnforceAllSseGuardPreconditions() {
        SolidExtNoticeProperties properties = new SolidExtNoticeProperties();
        properties.setEnabled(true);
        properties.setRealtimeEnabled(true);

        ExtNoticePersonalAccessSupport accessSupport = Mockito.mock(ExtNoticePersonalAccessSupport.class);
        when(accessSupport.requireAuthenticatedOwner()).thenReturn(new PersonalActor(1001L, 88L));
        when(accessSupport.isOwnerTenantPackageGranted(1001L)).thenReturn(true);

        ExtNoticeSseGuardInterceptor interceptor = new ExtNoticeSseGuardInterceptor(properties, accessSupport);
        MockHttpServletResponse response = new MockHttpServletResponse();

        MockHttpServletRequest forgedUserReq = new MockHttpServletRequest("GET", "/admin/ext/notice/stream");
        forgedUserReq.setParameter("userId", "1");
        assertThatThrownBy(() -> interceptor.preHandle(forgedUserReq, response, new Object()))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtNoticeResultCode.NOTICE_REALTIME_FORBIDDEN.getCode());

        MockHttpServletRequest forgedTenantReq = new MockHttpServletRequest("GET", "/admin/ext/notice/stream");
        forgedTenantReq.setParameter("tenantId", "0");
        assertThatThrownBy(() -> interceptor.preHandle(forgedTenantReq, response, new Object()))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtNoticeResultCode.NOTICE_REALTIME_FORBIDDEN.getCode());

        properties.setEnabled(false);
        MockHttpServletRequest validReq = new MockHttpServletRequest("GET", "/admin/ext/notice/stream");
        assertThatThrownBy(() -> interceptor.preHandle(validReq, response, new Object()))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtNoticeResultCode.NOTICE_REALTIME_FORBIDDEN.getCode());

        properties.setEnabled(true);
        when(accessSupport.isOwnerTenantPackageGranted(1001L)).thenReturn(false);
        assertThatThrownBy(() -> interceptor.preHandle(validReq, response, new Object()))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtNoticeResultCode.NOTICE_REALTIME_FORBIDDEN.getCode());

        when(accessSupport.isOwnerTenantPackageGranted(1001L)).thenReturn(true);
        assertThat(interceptor.preHandle(validReq, response, new Object())).isTrue();
    }

    @Test
    @DisplayName("SseNoticeChannelSender 全员走租户广播、定向按用户精准推送轻量信封")
    @SuppressWarnings("unchecked")
    void shouldDispatchLightweightEnvelopeForAllAndTargetedNotices() {
        RealtimeTemplate template = Mockito.mock(RealtimeTemplate.class);
        SolidExtNoticeProperties properties = new SolidExtNoticeProperties();
        properties.setEnabled(true);
        properties.setRealtimeEnabled(true);
        SseNoticeChannelSender sender = new SseNoticeChannelSender(template, properties);

        LocalDateTime now = LocalDateTime.now();
        sender.sendAfterCommit(NoticeDispatchContext.builder()
                .tenantId(2001L)
                .noticeId(11L)
                .title("全员维护公告")
                .noticeType("ANNOUNCEMENT")
                .level("IMPORTANT")
                .targetType(NoticeTargetTypeEnum.ALL.getCode())
                .bizUrl("/ext/notice/inbox")
                .publishTime(now)
                .build());

        ArgumentCaptor<RealtimeMessage<?>> allMsgCaptor = ArgumentCaptor.forClass(RealtimeMessage.class);
        verify(template).sendToTenant(eq(2001L), allMsgCaptor.capture());
        assertThat(allMsgCaptor.getValue().getId()).isEqualTo("11");
        assertThat(allMsgCaptor.getValue().getEvent()).isEqualTo(RealtimeMessage.EVENT_NOTICE);
        NoticeSseEnvelopeVO envelope = (NoticeSseEnvelopeVO) allMsgCaptor.getValue().getData();
        assertThat(envelope.getNoticeId()).isEqualTo(11L);
        assertThat(envelope.getTitle()).isEqualTo("全员维护公告");
        assertThat(envelope.getBizUrl()).isEqualTo("/ext/notice/inbox");

        sender.sendAfterCommit(NoticeDispatchContext.builder()
                .tenantId(2001L)
                .noticeId(12L)
                .title("审批待办提醒")
                .noticeType("MESSAGE")
                .level("URGENT")
                .targetType(NoticeTargetTypeEnum.USER.getCode())
                .publishTime(now)
                .recipientUserIds(List.of(101L, 102L))
                .build());

        ArgumentCaptor<RealtimeMessage<?>> userMsgCaptor = ArgumentCaptor.forClass(RealtimeMessage.class);
        verify(template).sendToUser(eq("101"), eq(2001L), userMsgCaptor.capture());
        assertThat(userMsgCaptor.getValue().getId()).isEqualTo("12");
        assertThat(userMsgCaptor.getValue().getEvent()).isEqualTo(RealtimeMessage.EVENT_NOTICE);
        verify(template).sendToUser(eq("102"), eq(2001L), any(RealtimeMessage.class));
    }

    @Test
    @DisplayName("通知 SSE 流租户解析器在携带 X-Tenant-Id 跨租户观察头时仍锁定原始归属租户")
    @SuppressWarnings("unchecked")
    void shouldLockOriginTenantIdForNoticeSseStreamDespiteSwitchHeader() {
        RealtimeProperties realtimeProperties = new RealtimeProperties();
        realtimeProperties.getSse().setPath("/admin/ext/notice/stream");
        ObjectProvider<RealtimeProperties> provider = Mockito.mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(realtimeProperties);
        ApplicationContext applicationContext = Mockito.mock(ApplicationContext.class);

        var resolver = new ExtNoticeRealtimeTenantAutoConfiguration()
                .extNoticeRealtimeTenantResolver(provider, applicationContext);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/admin/ext/notice/stream");
        request.addHeader("X-Tenant-Id", "9701");
        RealtimeHandshakeContext context = RealtimeHandshakeContext.ofSse(
                request,
                "/admin/ext/notice/stream",
                Collections.emptyMap(),
                Collections.emptySet(),
                Map.of()
        );

        Long resolved = resolver.resolveTenantId(context, "admin", "1", 0L, null);
        assertThat(resolved).isEqualTo(0L);
    }
}
