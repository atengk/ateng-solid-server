package io.github.atengk.solid.ext.notice.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchCategories;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchContext;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchHit;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchQuery;
import io.github.atengk.solid.ext.notice.enums.ExtNoticeResultCode;
import io.github.atengk.solid.ext.notice.mapper.ExtNoticeMapper;
import io.github.atengk.solid.ext.notice.request.NoticeUserPrefUpdateRequest;
import io.github.atengk.solid.ext.notice.search.ExtNoticeGlobalSearchProvider;
import io.github.atengk.solid.ext.notice.support.ExtNoticePersonalAccessSupport;
import io.github.atengk.solid.ext.notice.vo.NoticeInboxVO;
import io.github.atengk.solid.system.api.dto.AdminProfileDTO;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link ExtNoticePreferenceService} 参数校验与 {@link ExtNoticeGlobalSearchProvider} 隔离检索单元测试。
 *
 * @author Ateng
 * @since 2026-12-30
 */
class ExtNoticePreferenceAndSearchUnitTest {

    @Test
    @DisplayName("免打扰偏好校验应当支持跨午夜 HH:mm 与白名单分类归一，并拦截非法参数抛出 111011")
    void shouldValidateDndPreferencesStrictly() {
        NoticeUserPrefUpdateRequest validReq = new NoticeUserPrefUpdateRequest();
        validReq.setDndEnabled(true);
        validReq.setDndStartTime(" 22:30 ");
        validReq.setDndEndTime("08:00");
        validReq.setMutedTypes(List.of("announcement", "MESSAGE", "ANNOUNCEMENT"));
        validReq.setAllowUrgentBreakthrough(null);

        ExtNoticePreferenceService.NormalizedPref normalized =
                ExtNoticePreferenceService.validateAndNormalize(validReq);
        assertThat(normalized.dndEnabled()).isTrue();
        assertThat(normalized.dndStartTime()).isEqualTo("22:30");
        assertThat(normalized.dndEndTime()).isEqualTo("08:00");
        assertThat(normalized.mutedTypes()).containsExactly("ANNOUNCEMENT", "MESSAGE");
        assertThat(normalized.allowUrgentBreakthrough()).isTrue();

        String serialized = ExtNoticePreferenceService.serializeMutedTypes(normalized.mutedTypes());
        assertThat(serialized).isEqualTo("[\"ANNOUNCEMENT\",\"MESSAGE\"]");
        assertThat(ExtNoticePreferenceService.parseMutedTypes(serialized))
                .containsExactly("ANNOUNCEMENT", "MESSAGE");

        // 仅填开始时间未填结束时间 -> 111011
        NoticeUserPrefUpdateRequest halfRange = new NoticeUserPrefUpdateRequest();
        halfRange.setDndStartTime("22:00");
        assertPrefInvalid(halfRange);

        // 非法 HH:mm 格式 -> 111011
        NoticeUserPrefUpdateRequest badTime = new NoticeUserPrefUpdateRequest();
        badTime.setDndStartTime("25:00");
        badTime.setDndEndTime("08:00");
        assertPrefInvalid(badTime);

        NoticeUserPrefUpdateRequest shortTime = new NoticeUserPrefUpdateRequest();
        shortTime.setDndStartTime("8:00");
        shortTime.setDndEndTime("22:00");
        assertPrefInvalid(shortTime);

        // 开始与结束时间相同 -> 111011
        NoticeUserPrefUpdateRequest sameTime = new NoticeUserPrefUpdateRequest();
        sameTime.setDndStartTime("22:00");
        sameTime.setDndEndTime("22:00");
        assertPrefInvalid(sameTime);

        // 未知静音分类 -> 111011
        NoticeUserPrefUpdateRequest badType = new NoticeUserPrefUpdateRequest();
        badType.setMutedTypes(List.of("UNKNOWN_TYPE"));
        assertPrefInvalid(badType);
    }

    @Test
    @DisplayName("ExtNoticeGlobalSearchProvider 应当锁定 ownerTenantId 复核套餐门控并返回合规命中项")
    @SuppressWarnings("unchecked")
    void shouldSearchNoticeLockedToOwnerTenantId() {
        ExtNoticeMapper mapper = Mockito.mock(ExtNoticeMapper.class);
        ExtNoticePersonalAccessSupport accessSupport = Mockito.mock(ExtNoticePersonalAccessSupport.class);
        RemoteUserService remoteUserService = Mockito.mock(RemoteUserService.class);

        when(accessSupport.isOwnerTenantPackageGranted(0L)).thenReturn(true);
        when(accessSupport.isOwnerTenantPackageGranted(99L)).thenReturn(false);

        ExtNoticeGlobalSearchProvider provider =
                new ExtNoticeGlobalSearchProvider(mapper, accessSupport, remoteUserService);

        assertThat(provider.getCategory()).isEqualTo(SolidGlobalSearchCategories.NOTICE);
        assertThat(provider.getOrder()).isEqualTo(10);

        SolidGlobalSearchContext enabledCtx = new SolidGlobalSearchContext(
                0L, 100L, 1L, Set.of("*:*:*"), Set.of("notice")
        );
        SolidGlobalSearchContext blockedByExt = new SolidGlobalSearchContext(
                0L, 100L, 1L, Set.of("*:*:*"), Set.of("file")
        );
        SolidGlobalSearchContext blockedByPkg = new SolidGlobalSearchContext(
                99L, 99L, 2L, Set.of(), Set.of("notice")
        );
        assertThat(provider.isEnabledFor(enabledCtx)).isTrue();
        assertThat(provider.isEnabledFor(blockedByExt)).isFalse();
        assertThat(provider.isEnabledFor(blockedByPkg)).isFalse();

        LocalDateTime userCreatedAt = LocalDateTime.of(2026, 1, 1, 0, 0, 0);
        AdminProfileDTO profile = new AdminProfileDTO();
        profile.setCreateTime(userCreatedAt);
        when(remoteUserService.getAdminProfile(0L, 1L)).thenReturn(profile);

        LocalDateTime pubTime = LocalDateTime.of(2026, 12, 30, 10, 0, 0);
        Page<NoticeInboxVO> mockPage = new Page<>(1, 5);
        mockPage.setRecords(List.of(
                NoticeInboxVO.builder()
                        .id(501L)
                        .noticeType("MESSAGE")
                        .level("URGENT")
                        .title("异步导出任务已完成")
                        .bizUrl("/ext/task-center?taskId=888")
                        .publishTime(pubTime)
                        .isRead(0)
                        .build(),
                NoticeInboxVO.builder()
                        .id(502L)
                        .noticeType("ANNOUNCEMENT")
                        .level("NORMAL")
                        .title("季度任务公告")
                        .bizUrl(null)
                        .publishTime(pubTime.minusMinutes(10))
                        .isRead(1)
                        .build()
        ));
        when(mapper.selectInboxPage(
                any(Page.class),
                eq(0L),
                eq(1L),
                eq(userCreatedAt),
                isNull(),
                isNull(),
                isNull(),
                eq("%任务%"),
                isNull(),
                eq(false)
        )).thenReturn(mockPage);

        // 即使 effectiveTenantId=100（观察态），也必须强锁定 ownerTenantId=0
        SolidGlobalSearchQuery query = new SolidGlobalSearchQuery(0L, 100L, 1L, Set.of(), "任务", 5);
        List<SolidGlobalSearchHit> hits = provider.search(query);
        assertThat(hits).hasSize(2);
        assertThat(hits.get(0).category()).isEqualTo(SolidGlobalSearchCategories.NOTICE);
        assertThat(hits.get(0).id()).isEqualTo("501");
        assertThat(hits.get(0).badge()).isEqualTo("紧急");
        assertThat(hits.get(0).bizUrl()).isEqualTo("/ext/task-center?taskId=888");
        assertThat(hits.get(1).id()).isEqualTo("502");
        assertThat(hits.get(1).bizUrl()).isEqualTo("/ext/notice?noticeId=502");

        verify(remoteUserService).getAdminProfile(0L, 1L);
    }

    private static void assertPrefInvalid(NoticeUserPrefUpdateRequest request) {
        assertThatThrownBy(() -> ExtNoticePreferenceService.validateAndNormalize(request))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtNoticeResultCode.NOTICE_PREFERENCE_INVALID.getCode());
    }
}
