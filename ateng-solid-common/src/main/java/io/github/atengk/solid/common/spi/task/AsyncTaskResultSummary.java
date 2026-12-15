package io.github.atengk.solid.common.spi.task;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 异步任务结构化结果摘要（持久化于台账摘要 JSON）。
 *
 * @param totalCount       总数据条数
 * @param processedCount   已处理条数
 * @param successCount     成功条数
 * @param failCount        失败条数
 * @param previewTruncated 失败预览是否因达到条数上限而被截断
 * @param previewErrors    截断后的脱敏错误预览条目列表
 * @param extra            扩展业务摘要键值对
 * @author Ateng
 * @since 2026-12-15
 */
public record AsyncTaskResultSummary(
        long totalCount,
        long processedCount,
        long successCount,
        long failCount,
        boolean previewTruncated,
        List<AsyncTaskPreviewError> previewErrors,
        Map<String, Object> extra
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    public AsyncTaskResultSummary {
        previewErrors = normalizeList(previewErrors);
        extra = normalizeMap(extra);
    }

    private static List<AsyncTaskPreviewError> normalizeList(List<AsyncTaskPreviewError> source) {
        if (source == null || source.isEmpty()) {
            return List.of();
        }
        return source.stream()
                .filter(Objects::nonNull)
                .toList();
    }

    private static Map<String, Object> normalizeMap(Map<String, Object> source) {
        if (source == null || source.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> copy = new LinkedHashMap<>(source.size());
        for (Map.Entry<String, Object> entry : source.entrySet()) {
            if (entry != null && entry.getKey() != null) {
                copy.put(entry.getKey(), entry.getValue());
            }
        }
        return copy.isEmpty() ? Map.of() : Collections.unmodifiableMap(copy);
    }
}
