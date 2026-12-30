package io.github.atengk.solid.ext.file.search;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchCategories;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchContext;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchHit;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchProvider;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchQuery;
import io.github.atengk.solid.ext.file.autoconfigure.ExtFileAutoConfiguration;
import io.github.atengk.solid.ext.file.entity.ExtFile;
import io.github.atengk.solid.ext.file.enums.ExtFileBizScope;
import io.github.atengk.solid.ext.file.mapper.ExtFileMapper;
import io.github.atengk.solid.ext.file.support.ExtFileAccessControlSupport;
import io.github.atengk.solid.ext.file.support.ExtFileContextSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 文件中心跨扩展全局聚合检索提供者（类别 {@code FILE}）。
 * <p>
 * 严守三项隔离约束：强锁定调用人 {@code ownerTenantId}（无视超管观察态）、复核租户套餐门控，
 * 以及按实时权限隔离范围——普通员工仅检索本人上传记录，持有 {@code ext:file:list} 时兼顾同租户后台 {@code LEDGER} 台账。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-30
 */
@RequiredArgsConstructor
public class ExtFileGlobalSearchProvider implements SolidGlobalSearchProvider {

    private static final String PERM_FILE_LIST = "ext:file:list";
    private static final int PROVIDER_ORDER = 30;

    private final ExtFileMapper extFileMapper;
    private final ExtFileAccessControlSupport accessControlSupport;

    @Override
    public String getCategory() {
        return SolidGlobalSearchCategories.FILE;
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
                && !context.hasExtension(ExtFileAutoConfiguration.EXTENSION_ID)) {
            return false;
        }
        return accessControlSupport.isTenantPackageGranted(context.ownerTenantId());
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
        if (!accessControlSupport.isTenantPackageGranted(ownerTenantId)) {
            return Collections.emptyList();
        }

        boolean canListLedger = query.hasPermission(PERM_FILE_LIST);
        LambdaQueryWrapper<ExtFile> wrapper = Wrappers.<ExtFile>lambdaQuery()
                .select(
                        ExtFile::getId,
                        ExtFile::getOriginalName,
                        ExtFile::getFileExt,
                        ExtFile::getFileSize,
                        ExtFile::getBizScope,
                        ExtFile::getCreateTime,
                        ExtFile::getUpdateTime
                )
                .eq(ExtFile::getTenantId, ownerTenantId);
        if (canListLedger) {
            wrapper.and(w -> w.eq(ExtFile::getUploadUserId, query.userId())
                    .or()
                    .eq(ExtFile::getBizScope, ExtFileBizScope.LEDGER));
        } else {
            wrapper.eq(ExtFile::getUploadUserId, query.userId());
        }
        ExtFileContextSupport.applyContainsLike(wrapper, ExtFile::getOriginalName, query.keyword());
        wrapper.orderByDesc(ExtFile::getCreateTime).orderByDesc(ExtFile::getId);

        Page<ExtFile> pageReq = new Page<>(1L, query.limit(), false);
        Page<ExtFile> result = TenantContextHolder.runWithTenant(
                ownerTenantId,
                () -> extFileMapper.selectPage(pageReq, wrapper)
        );
        if (result == null || CollectionUtils.isEmpty(result.getRecords())) {
            return Collections.emptyList();
        }
        return result.getRecords().stream()
                .map(ExtFileGlobalSearchProvider::toHit)
                .toList();
    }

    private static SolidGlobalSearchHit toHit(ExtFile entity) {
        String scope = ExtFileBizScope.normalizeOrDefault(entity.getBizScope());
        String badge = ExtFileBizScope.PERSONAL_DROP.equals(scope) ? "个人快传" : "后台台账";
        String ext = StringUtils.hasText(entity.getFileExt())
                ? entity.getFileExt().trim().toUpperCase(Locale.ROOT)
                : "FILE";
        String subtitle = ext + " · " + formatFileSize(entity.getFileSize());
        LocalDateTime updatedAt = entity.getUpdateTime() != null ? entity.getUpdateTime() : entity.getCreateTime();
        return new SolidGlobalSearchHit(
                SolidGlobalSearchCategories.FILE,
                String.valueOf(entity.getId()),
                entity.getOriginalName(),
                subtitle,
                badge,
                "/ext/file?fileId=" + entity.getId(),
                updatedAt
        );
    }

    private static String formatFileSize(Long bytes) {
        if (bytes == null || bytes < 0L) {
            return "0 B";
        }
        if (bytes < 1024L) {
            return bytes + " B";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024.0) {
            return String.format(Locale.ROOT, "%.1f KB", kb);
        }
        double mb = kb / 1024.0;
        if (mb < 1024.0) {
            return String.format(Locale.ROOT, "%.1f MB", mb);
        }
        return String.format(Locale.ROOT, "%.2f GB", mb / 1024.0);
    }
}
