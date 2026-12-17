package io.github.atengk.solid.ext.i18n.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.mybatisplus.util.BatchUtil;
import io.github.atengk.solid.ext.i18n.entity.ExtI18nMessage;
import io.github.atengk.solid.ext.i18n.enums.I18nImportConflictStrategy;
import io.github.atengk.solid.ext.i18n.enums.I18nMessageCategory;
import io.github.atengk.solid.ext.i18n.mapper.ExtI18nMessageMapper;
import io.github.atengk.solid.ext.i18n.support.I18nCacheSyncSupport;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 批量词条导入短事务批写助手（使用 {@link BatchUtil} 零 N+1 落库并在 {@code afterCommit} 刷新缓存与广播失效）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class I18nMessageBatchPersistHelper {

    private static final int KEY_QUERY_CHUNK_SIZE = 500;

    private final ExtI18nMessageMapper messageMapper;
    private final I18nCacheSyncSupport cacheSyncSupport;

    /**
     * 构建批量持久化助手。
     *
     * @param messageMapper    词条 Mapper
     * @param cacheSyncSupport 缓存同步支撑
     */
    public I18nMessageBatchPersistHelper(
            ExtI18nMessageMapper messageMapper,
            I18nCacheSyncSupport cacheSyncSupport
    ) {
        this.messageMapper = messageMapper;
        this.cacheSyncSupport = cacheSyncSupport;
    }

    /**
     * 在单事务内按 {@code OVERWRITE} 或 {@code SKIP} 策略批量落库（独立 Bean 保障代理事务生效）。
     *
     * @param tenantId     当前工作租户主键
     * @param rowsByLocale 按归一化语种分组的已校验词条列表
     * @param strategy     冲突处理策略
     * @return 落库统计信息
     */
    @Transactional(rollbackFor = Exception.class)
    public PersistStats persistBatch(
            Long tenantId,
            Map<String, List<PreparedMessageRow>> rowsByLocale,
            I18nImportConflictStrategy strategy
    ) {
        if (tenantId == null || CollectionUtils.isEmpty(rowsByLocale)) {
            return new PersistStats(0, 0, 0);
        }
        I18nImportConflictStrategy effectiveStrategy = strategy != null ? strategy : I18nImportConflictStrategy.OVERWRITE;
        List<ExtI18nMessage> toInsert = new ArrayList<>();
        List<ExtI18nMessage> toUpdate = new ArrayList<>();
        Set<String> touchedLocales = new LinkedHashSet<>();
        int skippedCount = 0;

        for (Map.Entry<String, List<PreparedMessageRow>> group : rowsByLocale.entrySet()) {
            String localeCode = group.getKey();
            List<PreparedMessageRow> rows = group.getValue();
            if (CollectionUtils.isEmpty(rows)) {
                continue;
            }
            List<String> keys = rows.stream().map(PreparedMessageRow::messageKey).toList();
            Map<String, ExtI18nMessage> existingMap = loadExistingByKeys(tenantId, localeCode, keys);

            for (PreparedMessageRow row : rows) {
                ExtI18nMessage existing = existingMap.get(row.messageKey());
                if (existing == null) {
                    ExtI18nMessage insertEntity = new ExtI18nMessage();
                    insertEntity.setTenantId(tenantId);
                    insertEntity.setLocaleCode(localeCode);
                    insertEntity.setCategory(row.category().name());
                    insertEntity.setMessageKey(row.messageKey());
                    insertEntity.setMessageValue(row.messageValue());
                    insertEntity.setStatus(row.status());
                    insertEntity.setRemark(row.remark());
                    toInsert.add(insertEntity);
                    touchedLocales.add(localeCode);
                } else if (effectiveStrategy == I18nImportConflictStrategy.OVERWRITE) {
                    existing.setCategory(row.category().name());
                    existing.setMessageValue(row.messageValue());
                    existing.setStatus(row.status());
                    if (row.remark() != null) {
                        existing.setRemark(row.remark());
                    }
                    toUpdate.add(existing);
                    touchedLocales.add(localeCode);
                } else {
                    skippedCount++;
                }
            }
        }

        if (!toInsert.isEmpty()) {
            TenantContextHolder.runWithoutTenant(() -> BatchUtil.insertBatch(messageMapper, toInsert));
        }
        if (!toUpdate.isEmpty()) {
            TenantContextHolder.runWithoutTenant(() -> BatchUtil.updateBatch(messageMapper, toUpdate));
        }

        if (!touchedLocales.isEmpty()) {
            String scope = String.valueOf(tenantId);
            List<String> refreshTargets = List.copyOf(touchedLocales);
            cacheSyncSupport.runAfterCommit(() -> {
                for (String localeCode : refreshTargets) {
                    cacheSyncSupport.refreshBucket(scope, localeCode);
                }
            });
        }
        return new PersistStats(toInsert.size(), toUpdate.size(), skippedCount);
    }

    private Map<String, ExtI18nMessage> loadExistingByKeys(Long tenantId, String localeCode, List<String> keys) {
        if (CollectionUtils.isEmpty(keys)) {
            return Collections.emptyMap();
        }
        Map<String, ExtI18nMessage> result = new HashMap<>(keys.size());
        TenantContextHolder.runWithoutTenant(() -> {
            for (int start = 0; start < keys.size(); start += KEY_QUERY_CHUNK_SIZE) {
                List<String> chunk = keys.subList(start, Math.min(start + KEY_QUERY_CHUNK_SIZE, keys.size()));
                List<ExtI18nMessage> rows = messageMapper.selectList(
                        Wrappers.<ExtI18nMessage>lambdaQuery()
                                .eq(ExtI18nMessage::getTenantId, tenantId)
                                .eq(ExtI18nMessage::getLocaleCode, localeCode)
                                .in(ExtI18nMessage::getMessageKey, chunk)
                );
                if (!CollectionUtils.isEmpty(rows)) {
                    for (ExtI18nMessage item : rows) {
                        if (item != null && item.getMessageKey() != null) {
                            result.put(item.getMessageKey(), item);
                        }
                    }
                }
            }
            return null;
        });
        return result;
    }

    /**
     * 已通过全量校验待入库的单条词条快照。
     *
     * @param localeCode   归一化语种编码
     * @param category     词条分类
     * @param messageKey   合法词条键名
     * @param messageValue 译文内容
     * @param status       启停状态（0/1）
     * @param remark       备注
     */
    public record PreparedMessageRow(
            String localeCode,
            I18nMessageCategory category,
            String messageKey,
            String messageValue,
            int status,
            String remark
    ) {
    }

    /**
     * 批量持久化执行统计结果。
     *
     * @param createdCount 新增写入条数
     * @param updatedCount 覆写更新条数
     * @param skippedCount 按 {@code SKIP} 跳过条数
     */
    public record PersistStats(int createdCount, int updatedCount, int skippedCount) {
    }
}
