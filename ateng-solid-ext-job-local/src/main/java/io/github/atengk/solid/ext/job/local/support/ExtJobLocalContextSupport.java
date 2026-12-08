package io.github.atengk.solid.ext.job.local.support;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.LambdaUtils;
import com.baomidou.mybatisplus.core.toolkit.support.ColumnCache;
import com.baomidou.mybatisplus.core.toolkit.support.LambdaMeta;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import org.apache.ibatis.reflection.property.PropertyNamer;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * 定时任务扩展核心文本规范化、分页限制、时间转换与跨数据库标准查询辅助工具。
 *
 * @author Ateng
 * @since 2026-12-08
 */
public final class ExtJobLocalContextSupport {

    /**
     * 管理台列表单页最大查询条数上限
     */
    public static final long DEFAULT_MAX_PAGE_SIZE = 100L;

    /**
     * SQL LIKE 查询跨数据库统一转义字符（兼容 MySQL、PostgreSQL 与 H2 双模）
     */
    public static final char LIKE_ESCAPE_CHAR = '!';

    private ExtJobLocalContextSupport() {
    }

    /**
     * 校验查询起止时间范围合法性。
     *
     * @param beginTime 起始时间（可空）
     * @param endTime   截止时间（可空）
     */
    public static void assertValidTimeRange(LocalDateTime beginTime, LocalDateTime endTime) {
        if (beginTime != null && endTime != null && beginTime.isAfter(endTime)) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "查询时间起止范围不合法");
        }
    }

    /**
     * 解析并校验批量删除逗号分隔主键列表。
     *
     * @param ids      逗号分隔雪花主键串
     * @param maxCount 单批允许最大删除条数
     * @return 去重保序的正整数主键列表
     */
    public static List<Long> parseBatchDeleteIds(String ids, int maxCount) {
        if (!StringUtils.hasText(ids)) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "待删除任务主键不能为空");
        }
        String[] segments = ids.split(",");
        Set<Long> parsed = new LinkedHashSet<>(segments.length);
        for (String segment : segments) {
            if (!StringUtils.hasText(segment)) {
                throw new BusinessException(CommonResultCode.BAD_REQUEST, "任务主键标识格式无效");
            }
            long value;
            try {
                value = Long.parseLong(segment.trim());
            } catch (NumberFormatException ex) {
                throw new BusinessException(CommonResultCode.BAD_REQUEST, "任务主键标识必须为有效数字", ex);
            }
            if (value <= 0L) {
                throw new BusinessException(CommonResultCode.BAD_REQUEST, "任务主键标识必须为正整数");
            }
            parsed.add(value);
        }
        if (parsed.size() > maxCount) {
            throw new BusinessException(
                    CommonBizResultCode.PARAM_INVALID,
                    "单次最多允许批量删除 " + maxCount + " 条定时任务"
            );
        }
        return new ArrayList<>(parsed);
    }

    /**
     * 为 MyBatis-Plus {@link LambdaQueryWrapper} 追加跨数据库安全的包含模糊匹配。
     *
     * @param wrapper  查询包装器
     * @param column   实体列 Lambda 引用
     * @param rawValue 原始模糊关键字（为空白时忽略）
     * @param <T>      实体类型
     */
    public static <T> void applyContainsLike(
            LambdaQueryWrapper<T> wrapper,
            SFunction<T, ?> column,
            String rawValue
    ) {
        String pattern = buildContainsLikePattern(rawValue);
        if (wrapper == null || column == null || pattern == null) {
            return;
        }
        String columnName = resolveColumnName(column);
        wrapper.apply(columnName + " LIKE {0} ESCAPE '" + LIKE_ESCAPE_CHAR + "'", pattern);
    }

    /**
     * 构造跨库安全 {@code %escaped%} LIKE 模式串。
     *
     * @param rawValue 原始模糊关键字
     * @return 转义后的包含匹配模式串或 {@code null}
     */
    public static String buildContainsLikePattern(String rawValue) {
        String escaped = escapeLikePattern(rawValue);
        return escaped != null ? "%" + escaped + "%" : null;
    }

    /**
     * 将 MyBatis-Plus 分页结果映射为标准 {@link PageResult}。
     *
     * @param page   持久层分页结果
     * @param mapper 实体转 VO 映射函数
     * @param <E>    实体类型
     * @param <V>    视图类型
     * @return 标准分页响应模型
     */
    public static <E, V> PageResult<V> toPageResult(Page<E> page, Function<E, V> mapper) {
        if (page == null) {
            return PageResult.empty();
        }
        List<E> source = page.getRecords();
        List<V> mapped = CollectionUtils.isEmpty(source)
                ? Collections.emptyList()
                : source.stream().map(mapper).toList();
        return PageResult.of(mapped, page.getTotal(), page.getCurrent(), page.getSize(), page.getPages());
    }

    /**
     * {@link Instant} 转为系统默认时区 {@link LocalDateTime}（空安全）。
     *
     * @param instant 时间戳
     * @return 本地日期时间或 {@code null}
     */
    public static LocalDateTime toLocalDateTime(Instant instant) {
        return instant != null ? LocalDateTime.ofInstant(instant, ZoneId.systemDefault()) : null;
    }

    /**
     * 系统默认时区 {@link LocalDateTime} 转为 {@link Instant}（空安全）。
     *
     * @param localDateTime 本地日期时间
     * @return 时间戳或 {@code null}
     */
    public static Instant toInstant(LocalDateTime localDateTime) {
        return localDateTime != null ? localDateTime.atZone(ZoneId.systemDefault()).toInstant() : null;
    }

    /**
     * 去除首尾空白并将纯空白字符串归一化为 {@code null}。
     *
     * @param value 原始字符串
     * @return 规范化字符串或 {@code null}
     */
    public static String trimToNull(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        return value.trim();
    }

    /**
     * 规范化编码为大写（空白返回 {@code null}）。
     *
     * @param value 原始编码
     * @return 大写编码或 {@code null}
     */
    public static String trimUpperToNull(String value) {
        String trimmed = trimToNull(value);
        return trimmed != null ? trimmed.toUpperCase(Locale.ROOT) : null;
    }

    private static String escapeLikePattern(String raw) {
        String trimmed = trimToNull(raw);
        if (trimmed == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder(trimmed.length() + 4);
        for (int i = 0; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (ch == LIKE_ESCAPE_CHAR || ch == '%' || ch == '_') {
                sb.append(LIKE_ESCAPE_CHAR);
            }
            sb.append(ch);
        }
        return sb.toString();
    }

    private static <T> String resolveColumnName(SFunction<T, ?> column) {
        LambdaMeta meta = LambdaUtils.extract(column);
        String fieldName = PropertyNamer.methodToProperty(meta.getImplMethodName());
        Map<String, ColumnCache> columnMap = LambdaUtils.getColumnMap(meta.getInstantiatedClass());
        ColumnCache columnCache = columnMap != null ? columnMap.get(LambdaUtils.formatKey(fieldName)) : null;
        if (columnCache == null) {
            throw new IllegalArgumentException(
                    "无法解析实体数据库列名: " + meta.getInstantiatedClass().getName() + "#" + fieldName
            );
        }
        return columnCache.getColumn();
    }
}
