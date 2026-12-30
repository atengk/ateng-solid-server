package io.github.atengk.solid.ext.notice.search;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchCategories;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchContext;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchHit;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchProvider;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchQuery;
import io.github.atengk.solid.ext.notice.autoconfigure.ExtNoticeAutoConfiguration;
import io.github.atengk.solid.ext.notice.enums.NoticeLevelEnum;
import io.github.atengk.solid.ext.notice.enums.NoticeTypeEnum;
import io.github.atengk.solid.ext.notice.mapper.ExtNoticeMapper;
import io.github.atengk.solid.ext.notice.support.ExtNoticeContextSupport;
import io.github.atengk.solid.ext.notice.support.ExtNoticePersonalAccessSupport;
import io.github.atengk.solid.ext.notice.vo.NoticeInboxVO;
import io.github.atengk.solid.system.api.dto.AdminProfileDTO;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import lombok.RequiredArgsConstructor;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

/**
 * 通知中心跨扩展全局聚合检索提供者（类别 {@code NOTICE}）。
 * <p>
 * 严守三项隔离不变量：强锁定调用人 {@code ownerTenantId}（无视平台超管跨租户观察态）、
 * 复核归属租户套餐门控，并严格沿用个人收件箱可见边界（已发布、未隐藏、全员公告受账号创建时间下界约束）。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-30
 */
@RequiredArgsConstructor
public class ExtNoticeGlobalSearchProvider implements SolidGlobalSearchProvider {

    private static final int PROVIDER_ORDER = 10;

    private final ExtNoticeMapper extNoticeMapper;
    private final ExtNoticePersonalAccessSupport personalAccessSupport;
    private final RemoteUserService remoteUserService;

    @Override
    public String getCategory() {
        return SolidGlobalSearchCategories.NOTICE;
    }

    @Override
    public int getOrder() {
        return PROVIDER_ORDER;
    }

    @Override
    public boolean isEnabledFor(SolidGlobalSearchContext context) {
        if (context == null || context.ownerTenantId() == null || context.userId() == null) {
            return false;
        }
        if (!context.enabledExtensions().isEmpty()
                && !context.hasExtension(ExtNoticeAutoConfiguration.EXTENSION_ID)) {
            return false;
        }
        return personalAccessSupport.isOwnerTenantPackageGranted(context.ownerTenantId());
    }

    @Override
    public List<SolidGlobalSearchHit> search(SolidGlobalSearchQuery query) {
        if (query == null
                || query.ownerTenantId() == null
                || query.userId() == null
                || !StringUtils.hasText(query.keyword())) {
            return Collections.emptyList();
        }
        Long ownerTenantId = query.ownerTenantId();
        if (!personalAccessSupport.isOwnerTenantPackageGranted(ownerTenantId)) {
            return Collections.emptyList();
        }

        String likeTitlePattern = ExtNoticeContextSupport.buildContainsLikePattern(query.keyword());
        if (likeTitlePattern == null) {
            return Collections.emptyList();
        }

        LocalDateTime userCreateTime = loadUserCreateTime(ownerTenantId, query.userId());
        Page<NoticeInboxVO> pageReq = new Page<>(1L, query.limit(), false);
        Page<NoticeInboxVO> result = TenantContextHolder.runWithTenant(ownerTenantId, () ->
                extNoticeMapper.selectInboxPage(
                        pageReq,
                        ownerTenantId,
                        query.userId(),
                        userCreateTime,
                        null,
                        null,
                        null,
                        likeTitlePattern,
                        null,
                        false
                )
        );
        if (result == null || CollectionUtils.isEmpty(result.getRecords())) {
            return Collections.emptyList();
        }
        return result.getRecords().stream()
                .map(ExtNoticeGlobalSearchProvider::toHit)
                .toList();
    }

    private LocalDateTime loadUserCreateTime(Long ownerTenantId, Long userId) {
        AdminProfileDTO profile = TenantContextHolder.runWithTenant(ownerTenantId, () ->
                remoteUserService.getAdminProfile(ownerTenantId, userId)
        );
        return profile != null ? profile.getCreateTime() : null;
    }

    private static SolidGlobalSearchHit toHit(NoticeInboxVO item) {
        String typeLabel = NoticeTypeEnum.ANNOUNCEMENT.getCode().equals(item.getNoticeType()) ? "公告" : "站内信";
        String readLabel = Integer.valueOf(1).equals(item.getIsRead()) ? "已读" : "未读";
        String subtitle = typeLabel + " · " + readLabel;

        String badge;
        if (NoticeLevelEnum.URGENT.getCode().equals(item.getLevel())) {
            badge = "紧急";
        } else if (NoticeLevelEnum.IMPORTANT.getCode().equals(item.getLevel())) {
            badge = "重要";
        } else {
            badge = typeLabel;
        }

        String bizUrl = StringUtils.hasText(item.getBizUrl())
                ? item.getBizUrl()
                : "/ext/notice?noticeId=" + item.getId();

        return new SolidGlobalSearchHit(
                SolidGlobalSearchCategories.NOTICE,
                String.valueOf(item.getId()),
                item.getTitle(),
                subtitle,
                badge,
                bizUrl,
                item.getPublishTime()
        );
    }
}
