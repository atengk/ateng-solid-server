package io.github.atengk.solid.ext.document.search;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchCategories;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchContext;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchHit;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchProvider;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchQuery;
import io.github.atengk.solid.ext.document.autoconfigure.ExtDocumentAutoConfiguration;
import io.github.atengk.solid.ext.document.entity.ExtDocRecord;
import io.github.atengk.solid.ext.document.entity.ExtDocTemplate;
import io.github.atengk.solid.ext.document.mapper.ExtDocRecordMapper;
import io.github.atengk.solid.ext.document.mapper.ExtDocTemplateMapper;
import io.github.atengk.solid.ext.document.service.DocRecordService;
import io.github.atengk.solid.ext.document.support.DocumentContextSupport;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * 文档中心跨扩展全局聚合检索提供者（类别 {@code DOCUMENT}）。
 * <p>
 * 严守三项隔离约束：强锁定调用人 {@code ownerTenantId}（无视超管跨租户观察态）、复核租户套餐门控，
 * 以及按调用人实时文档权限精确分层检索：
 * <ul>
 *     <li>持 {@code ext:document:record:query} 时检索归属租户下本人文档记录（兼顾持 {@code ext:document:record:list-all} 检索全租户台账）；</li>
 *     <li>持 {@code ext:document:template:query} 或 {@code ext:document:template:render} 时检索归属租户可用模板及平台只读共享启用模板。</li>
 * </ul>
 * </p>
 *
 * @author Ateng
 * @since 2026-12-30
 */
@RequiredArgsConstructor
public class ExtDocumentGlobalSearchProvider implements SolidGlobalSearchProvider {

    private static final String PERM_RECORD_QUERY = "ext:document:record:query";
    private static final String PERM_TEMPLATE_QUERY = "ext:document:template:query";
    private static final String PERM_TEMPLATE_RENDER = "ext:document:template:render";
    private static final int PROVIDER_ORDER = 40;

    private static final Comparator<SolidGlobalSearchHit> UPDATED_AT_DESC =
            Comparator.comparing(
                    SolidGlobalSearchHit::updatedAt,
                    Comparator.nullsLast(Comparator.reverseOrder())
            );

    private final ExtDocRecordMapper recordMapper;
    private final ExtDocTemplateMapper templateMapper;
    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;
    private final ObjectProvider<RemoteExtensionService> remoteExtensionServiceProvider;

    @Override
    public String getCategory() {
        return SolidGlobalSearchCategories.DOCUMENT;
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
                && !context.hasExtension(ExtDocumentAutoConfiguration.EXTENSION_ID)) {
            return false;
        }
        boolean hasAnyDocPerm = context.hasPermission(PERM_RECORD_QUERY)
                || context.hasPermission(PERM_TEMPLATE_QUERY)
                || context.hasPermission(PERM_TEMPLATE_RENDER);
        if (!hasAnyDocPerm) {
            return false;
        }
        return isTenantPackageGranted(context.ownerTenantId());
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
        if (!isTenantPackageGranted(ownerTenantId)) {
            return Collections.emptyList();
        }

        boolean canSearchRecords = query.hasPermission(PERM_RECORD_QUERY);
        boolean canListAllRecords = query.hasPermission(DocRecordService.PERM_LIST_ALL);
        boolean canSearchTemplates = query.hasPermission(PERM_TEMPLATE_QUERY)
                || query.hasPermission(PERM_TEMPLATE_RENDER);
        if (!canSearchRecords && !canSearchTemplates) {
            return Collections.emptyList();
        }

        int limit = query.limit();
        List<SolidGlobalSearchHit> hits = new ArrayList<>(limit * 2);
        if (canSearchRecords) {
            hits.addAll(searchRecords(ownerTenantId, query.userId(), canListAllRecords, query.keyword(), limit));
        }
        if (canSearchTemplates) {
            hits.addAll(searchTemplates(ownerTenantId, query.keyword(), limit));
        }
        if (hits.isEmpty()) {
            return Collections.emptyList();
        }
        hits.sort(UPDATED_AT_DESC);
        return hits.size() <= limit ? List.copyOf(hits) : List.copyOf(hits.subList(0, limit));
    }

    private List<SolidGlobalSearchHit> searchRecords(
            Long ownerTenantId,
            Long userId,
            boolean canListAll,
            String keyword,
            int limit
    ) {
        LambdaQueryWrapper<ExtDocRecord> wrapper = Wrappers.<ExtDocRecord>lambdaQuery()
                .select(
                        ExtDocRecord::getId,
                        ExtDocRecord::getRecordNo,
                        ExtDocRecord::getOperationType,
                        ExtDocRecord::getTemplateName,
                        ExtDocRecord::getArtifactFilename,
                        ExtDocRecord::getSourceFilename,
                        ExtDocRecord::getPrintCount,
                        ExtDocRecord::getArtifactCleaned,
                        ExtDocRecord::getCreateTime
                )
                .eq(ExtDocRecord::getTenantId, ownerTenantId);
        if (!canListAll) {
            wrapper.eq(ExtDocRecord::getOperatorUserId, userId);
        }
        wrapper.and(w -> {
            DocumentContextSupport.applyContainsLike(w, ExtDocRecord::getRecordNo, keyword);
            w.or();
            DocumentContextSupport.applyContainsLike(w, ExtDocRecord::getTemplateName, keyword);
            w.or();
            DocumentContextSupport.applyContainsLike(w, ExtDocRecord::getArtifactFilename, keyword);
            w.or();
            DocumentContextSupport.applyContainsLike(w, ExtDocRecord::getSourceFilename, keyword);
        });
        wrapper.orderByDesc(ExtDocRecord::getCreateTime).orderByDesc(ExtDocRecord::getId);

        Page<ExtDocRecord> page = TenantContextHolder.runWithTenant(
                ownerTenantId,
                () -> recordMapper.selectPage(new Page<>(1L, limit, false), wrapper)
        );
        if (page == null || CollectionUtils.isEmpty(page.getRecords())) {
            return Collections.emptyList();
        }
        return page.getRecords().stream().map(ExtDocumentGlobalSearchProvider::toRecordHit).toList();
    }

    private List<SolidGlobalSearchHit> searchTemplates(Long ownerTenantId, String keyword, int limit) {
        LambdaQueryWrapper<ExtDocTemplate> wrapper = Wrappers.<ExtDocTemplate>lambdaQuery()
                .select(
                        ExtDocTemplate::getId,
                        ExtDocTemplate::getTenantId,
                        ExtDocTemplate::getTemplateCode,
                        ExtDocTemplate::getTemplateName,
                        ExtDocTemplate::getTemplateType,
                        ExtDocTemplate::getCategory,
                        ExtDocTemplate::getPlatformShared,
                        ExtDocTemplate::getUpdateTime,
                        ExtDocTemplate::getCreateTime
                )
                .eq(ExtDocTemplate::getStatus, 0)
                .and(w -> w.eq(ExtDocTemplate::getTenantId, ownerTenantId)
                        .or(s -> s.eq(ExtDocTemplate::getTenantId, SolidConstants.PLATFORM_TENANT_ID)
                                .eq(ExtDocTemplate::getPlatformShared, 1)))
                .and(w -> {
                    DocumentContextSupport.applyContainsLike(w, ExtDocTemplate::getTemplateCode, keyword);
                    w.or();
                    DocumentContextSupport.applyContainsLike(w, ExtDocTemplate::getTemplateName, keyword);
                    w.or();
                    DocumentContextSupport.applyContainsLike(w, ExtDocTemplate::getCategory, keyword);
                })
                .orderByDesc(ExtDocTemplate::getTenantId)
                .orderByDesc(ExtDocTemplate::getUpdateTime)
                .orderByDesc(ExtDocTemplate::getId);

        Page<ExtDocTemplate> page = TenantContextHolder.runWithoutTenant(
                () -> templateMapper.selectPage(new Page<>(1L, limit, false), wrapper)
        );
        if (page == null || CollectionUtils.isEmpty(page.getRecords())) {
            return Collections.emptyList();
        }
        return page.getRecords().stream().map(ExtDocumentGlobalSearchProvider::toTemplateHit).toList();
    }

    private boolean isTenantPackageGranted(Long ownerTenantId) {
        SolidTenantProperties tenantProps = tenantPropertiesProvider != null
                ? tenantPropertiesProvider.getIfAvailable()
                : null;
        if (tenantProps == null || !tenantProps.isEnabled()) {
            return true;
        }
        if (SolidConstants.PLATFORM_TENANT_ID.equals(ownerTenantId)) {
            return true;
        }
        RemoteExtensionService remoteExtensionService = remoteExtensionServiceProvider != null
                ? remoteExtensionServiceProvider.getIfAvailable()
                : null;
        if (remoteExtensionService == null) {
            return false;
        }
        List<String> granted = remoteExtensionService.resolveTenantGrantedExtensions(
                ownerTenantId, List.of(ExtDocumentAutoConfiguration.EXTENSION_ID)
        );
        return !CollectionUtils.isEmpty(granted)
                && granted.stream().anyMatch(ExtDocumentAutoConfiguration.EXTENSION_ID::equalsIgnoreCase);
    }

    private static SolidGlobalSearchHit toRecordHit(ExtDocRecord record) {
        String title = StringUtils.hasText(record.getArtifactFilename())
                ? record.getArtifactFilename()
                : (StringUtils.hasText(record.getTemplateName()) ? record.getTemplateName() : record.getRecordNo());
        StringBuilder subtitle = new StringBuilder();
        if (StringUtils.hasText(record.getRecordNo())) {
            subtitle.append(record.getRecordNo());
        }
        if (StringUtils.hasText(record.getTemplateName())) {
            if (!subtitle.isEmpty()) {
                subtitle.append(" · ");
            }
            subtitle.append(record.getTemplateName());
        }
        int printCount = record.getPrintCount() != null ? record.getPrintCount() : 0;
        if (printCount > 0) {
            if (!subtitle.isEmpty()) {
                subtitle.append(" · ");
            }
            subtitle.append("已打印 ").append(printCount).append(" 份");
        }
        String badge = Objects.equals(record.getArtifactCleaned(), 1) ? "产物已清理" : "生成记录";
        return new SolidGlobalSearchHit(
                SolidGlobalSearchCategories.DOCUMENT,
                "record:" + record.getId(),
                title,
                subtitle.isEmpty() ? null : subtitle.toString(),
                badge,
                "/ext/document?tab=records&recordId=" + record.getId(),
                record.getCreateTime()
        );
    }

    private static SolidGlobalSearchHit toTemplateHit(ExtDocTemplate template) {
        boolean shared = Objects.equals(template.getPlatformShared(), 1)
                && Objects.equals(template.getTenantId(), SolidConstants.PLATFORM_TENANT_ID);
        StringBuilder subtitle = new StringBuilder();
        if (StringUtils.hasText(template.getTemplateCode())) {
            subtitle.append(template.getTemplateCode());
        }
        if (StringUtils.hasText(template.getCategory())) {
            if (!subtitle.isEmpty()) {
                subtitle.append(" · ");
            }
            subtitle.append(template.getCategory());
        }
        String badge = shared ? "平台共享模板" : "文档模板";
        LocalDateTime updatedAt = template.getUpdateTime() != null ? template.getUpdateTime() : template.getCreateTime();
        return new SolidGlobalSearchHit(
                SolidGlobalSearchCategories.DOCUMENT,
                "template:" + template.getId(),
                template.getTemplateName(),
                subtitle.isEmpty() ? null : subtitle.toString(),
                badge,
                "/ext/document?tab=templates&templateId=" + template.getId(),
                updatedAt
        );
    }
}
