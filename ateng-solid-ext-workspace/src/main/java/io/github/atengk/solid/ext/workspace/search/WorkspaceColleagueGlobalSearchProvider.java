package io.github.atengk.solid.ext.workspace.search;

import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchCategories;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchContext;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchHit;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchProvider;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchQuery;
import io.github.atengk.solid.ext.workspace.autoconfigure.ExtWorkspaceAutoConfiguration;
import io.github.atengk.solid.system.api.dto.ColleagueCardDTO;
import io.github.atengk.solid.system.api.dto.ColleagueDirectoryQueryDTO;
import io.github.atengk.solid.system.api.service.RemoteRecipientService;
import lombok.RequiredArgsConstructor;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.List;

/**
 * 同事通讯录跨扩展全局聚合检索提供者（类别 {@code COLLEAGUE}，排序权重 {@code 5}）。
 * <p>
 * 强锁定 {@link SolidGlobalSearchQuery#ownerTenantId()}，委托 {@link RemoteRecipientService#pageColleagueDirectory}
 * 检索归属租户在职未删脱敏同事，输出合规站内深链 {@code /ext/workspace/directory?userId=...}，零 Servlet 依赖。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-30
 */
@RequiredArgsConstructor
public class WorkspaceColleagueGlobalSearchProvider implements SolidGlobalSearchProvider {

    private static final int PROVIDER_ORDER = 5;

    private final RemoteRecipientService remoteRecipientService;

    @Override
    public String getCategory() {
        return SolidGlobalSearchCategories.COLLEAGUE;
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
        return context.enabledExtensions().isEmpty()
                || context.hasExtension(ExtWorkspaceAutoConfiguration.EXTENSION_ID);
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
        ColleagueDirectoryQueryDTO directoryQuery = ColleagueDirectoryQueryDTO.builder()
                .tenantId(ownerTenantId)
                .keyword(query.keyword())
                .current(1L)
                .size(query.limit())
                .build();

        PageResult<ColleagueCardDTO> page = TenantContextHolder.runWithTenant(
                ownerTenantId,
                () -> remoteRecipientService.pageColleagueDirectory(directoryQuery)
        );
        if (page == null || CollectionUtils.isEmpty(page.getRecords())) {
            return Collections.emptyList();
        }
        return page.getRecords().stream()
                .filter(card -> card != null && card.getUserId() != null)
                .limit(query.limit())
                .map(WorkspaceColleagueGlobalSearchProvider::toHit)
                .toList();
    }

    private static SolidGlobalSearchHit toHit(ColleagueCardDTO card) {
        String displayTitle = StringUtils.hasText(card.getNickname())
                ? card.getNickname().trim()
                : (StringUtils.hasText(card.getUsername()) ? card.getUsername().trim() : "同事 #" + card.getUserId());

        StringBuilder subtitle = new StringBuilder();
        if (StringUtils.hasText(card.getDeptName())) {
            subtitle.append(card.getDeptName().trim());
        }
        if (!CollectionUtils.isEmpty(card.getPostNames())) {
            String posts = String.join("/", card.getPostNames().stream()
                    .filter(StringUtils::hasText)
                    .map(String::trim)
                    .toList());
            if (!posts.isEmpty()) {
                if (!subtitle.isEmpty()) {
                    subtitle.append(" · ");
                }
                subtitle.append(posts);
            }
        }
        if (subtitle.isEmpty() && StringUtils.hasText(card.getUsername())) {
            subtitle.append("@").append(card.getUsername().trim());
        }

        return new SolidGlobalSearchHit(
                SolidGlobalSearchCategories.COLLEAGUE,
                String.valueOf(card.getUserId()),
                displayTitle,
                subtitle.isEmpty() ? null : subtitle.toString(),
                "同事",
                "/ext/workspace/directory?userId=" + card.getUserId(),
                null
        );
    }
}
