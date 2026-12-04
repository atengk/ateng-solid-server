package io.github.atengk.solid.ext.file.support;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.LambdaUtils;
import com.baomidou.mybatisplus.core.toolkit.support.ColumnCache;
import com.baomidou.mybatisplus.core.toolkit.support.LambdaMeta;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.ext.file.enums.ExtFileResultCode;
import org.apache.ibatis.reflection.property.PropertyNamer;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * 文件与附件扩展上下文与通用查询辅助工具，遵守规则 18 不反向依赖 {@code system} 实现包。
 *
 * @author Ateng
 * @since 2026-12-04
 */
public final class ExtFileContextSupport {

    /**
     * 常规管理分页查询单页安全上限
     */
    public static final long DEFAULT_MAX_PAGE_SIZE = 100L;

    /**
     * SQL LIKE 查询跨数据库统一转义符（兼容 MySQL、PostgreSQL 与 H2 双模）
     */
    public static final char LIKE_ESCAPE_CHAR = '!';

    private ExtFileContextSupport() {
    }

    /**
     * 解析当前生效的工作租户主键；单租户关闭态未显式绑定上下文时安全回退平台默认租户 {@code 0L}。
     *
     * @param tenantProperties 多租户全局开关配置（可为 {@code null}）
     * @return 当前生效工作租户主键
     */
    public static Long requireEffectiveTenantId(SolidTenantProperties tenantProperties) {
        Long tenantId = TenantContextHolder.getTenantIdAsLong();
        if (tenantId != null) {
            return tenantId;
        }
        boolean multiTenantEnabled = tenantProperties != null && tenantProperties.isEnabled();
        if (!multiTenantEnabled) {
            return SolidConstants.PLATFORM_TENANT_ID;
        }
        throw new BusinessException(CommonResultCode.UNAUTHORIZED, "未识别当前工作租户上下文");
    }

    /**
     * 校验查询起止时间范围。
     *
     * @param beginTime 起始时间（可空）
     * @param endTime   截止时间（可空）
     */
    public static void assertValidTimeRange(LocalDateTime beginTime, LocalDateTime endTime) {
        if (beginTime != null && endTime != null && beginTime.isAfter(endTime)) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "上传时间起止范围不合法");
        }
    }

    /**
     * 解析并校验批量删除的逗号分隔文件主键列表，超过最大上限时抛出 {@code 110009}。
     *
     * @param ids      逗号分隔主键字符串
     * @param maxCount 单批允许最大数量
     * @return 去重后的有效主键列表
     */
    public static List<Long> parseBatchDeleteIds(String ids, int maxCount) {
        if (!StringUtils.hasText(ids)) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "待删除文件主键不能为空");
        }
        String[] segments = ids.split(",");
        Set<Long> parsed = new LinkedHashSet<>(segments.length);
        for (String segment : segments) {
            if (!StringUtils.hasText(segment)) {
                throw new BusinessException(CommonResultCode.BAD_REQUEST, "文件主键标识格式无效");
            }
            long value;
            try {
                value = Long.parseLong(segment.trim());
            } catch (NumberFormatException ex) {
                throw new BusinessException(CommonResultCode.BAD_REQUEST, "文件主键标识必须为有效数字", ex);
            }
            if (value <= 0L) {
                throw new BusinessException(CommonResultCode.BAD_REQUEST, "文件主键标识必须为正整数");
            }
            parsed.add(value);
        }
        if (parsed.size() > maxCount) {
            throw new BusinessException(
                    ExtFileResultCode.FILE_BATCH_DELETE_EXCEEDED,
                    "单次最多允许批量删除 " + maxCount + " 个文件"
            );
        }
        return new ArrayList<>(parsed);
    }

    /**
     * 为 MyBatis-Plus {@link LambdaQueryWrapper} 追加安全包含匹配（{@code column LIKE '%escaped%' ESCAPE '!'}）。
     *
     * @param wrapper  查询包装器
     * @param column   实体列 Lambda 引用
     * @param rawValue 原始模糊关键字（为空或空白时不追加条件）
     * @param <T>      实体类型
     */
    public static <T> void applyContainsLike(
            LambdaQueryWrapper<T> wrapper,
            SFunction<T, ?> column,
            String rawValue
    ) {
        String escaped = escapeLikePattern(rawValue);
        if (wrapper == null || column == null || escaped == null) {
            return;
        }
        String columnName = resolveColumnName(column);
        wrapper.apply(columnName + " LIKE {0} ESCAPE '" + LIKE_ESCAPE_CHAR + "'", "%" + escaped + "%");
    }

    /**
     * 将 MyBatis-Plus 分页结果转换为标准 {@link PageResult}，空页返回不可变空集合。
     *
     * @param page   持久层分页结果
     * @param mapper 实体转 VO 映射函数
     * @param <E>    实体类型
     * @param <V>    视图类型
     * @return 标准分页结果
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
     * 规范化枚举或字符串编码为大写（空白返回 {@code null}）。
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
