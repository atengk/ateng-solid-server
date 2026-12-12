package io.github.atengk.solid.ext.open.platform.support;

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
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.ext.open.platform.enums.ExtOpenPlatformResultCode;
import org.apache.ibatis.reflection.property.PropertyNamer;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * 开放平台扩展上下文、分页转换、JSON 序列化与双数据库安全模糊检索辅助工具（零 Servlet 依赖）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
public final class OpenPlatformContextSupport {

    /**
     * 后台分页查询单页记录上限
     */
    public static final long DEFAULT_MAX_PAGE_SIZE = 100L;

    /**
     * SQL LIKE 查询跨数据库统一转义符
     */
    public static final char LIKE_ESCAPE_CHAR = '!';

    private OpenPlatformContextSupport() {
    }

    /**
     * 解析当前生效的工作租户主键；单租户关闭态未显式绑定上下文时安全回退平台默认租户 {@code 0L}。
     *
     * @param tenantProperties 多租户全局配置属性（可空）
     * @return 当前生效的工作租户主键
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
     * 校验查询起止时间范围合法性。
     *
     * @param beginTime 起始时间（可空）
     * @param endTime   截止时间（可空）
     */
    public static void assertValidTimeRange(LocalDateTime beginTime, LocalDateTime endTime) {
        if (beginTime != null && endTime != null && beginTime.isAfter(endTime)) {
            throw new BusinessException(
                    ExtOpenPlatformResultCode.OPEN_CONFIG_PARAM_INVALID,
                    "查询起止时间范围不合法"
            );
        }
    }

    /**
     * 为 MyBatis-Plus {@link LambdaQueryWrapper} 追加安全包含匹配（{@code column LIKE '%escaped%' ESCAPE '!'}）。
     *
     * @param wrapper  查询条件包装器
     * @param column   实体列 Lambda 引用
     * @param rawValue 原始模糊关键字（空白时跳过）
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
     * @param mapper 实体到视图转换函数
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
     * 规范化授权 Scope 集合为去重、去空白后的有序不可变列表。
     *
     * @param rawScopes 原始 Scope 集合
     * @return 规范化 Scope 列表（永不为 {@code null}）
     */
    public static List<String> normalizeStringList(Collection<String> rawScopes) {
        if (CollectionUtils.isEmpty(rawScopes)) {
            return Collections.emptyList();
        }
        Set<String> deduplicated = new LinkedHashSet<>(rawScopes.size());
        for (String item : rawScopes) {
            String trimmed = trimToNull(item);
            if (trimmed != null) {
                deduplicated.add(trimmed);
            }
        }
        return deduplicated.isEmpty() ? Collections.emptyList() : List.copyOf(deduplicated);
    }

    /**
     * 解析数据库存储的 JSON 字符串数组为不可变字符串列表（异常或空值安全回落空集合）。
     *
     * @param json JSON 数组字符串
     * @return 不可变字符串列表
     */
    public static List<String> parseStringListJson(String json) {
        String trimmed = trimToNull(json);
        if (trimmed == null) {
            return Collections.emptyList();
        }
        try {
            List<String> parsed = JsonUtil.parseList(trimmed, String.class);
            return normalizeStringList(parsed);
        } catch (Exception ex) {
            return Collections.emptyList();
        }
    }

    /**
     * 将字符串列表序列化为标准 JSON 数组文本。
     *
     * @param values 字符串列表
     * @return JSON 数组文本
     */
    public static String toJsonString(Collection<String> values) {
        return JsonUtil.toJsonString(normalizeStringList(values));
    }

    /**
     * 去除首尾空白并将纯空白字符串归一化为 {@code null}。
     *
     * @param value 原始字符串
     * @return 去空白字符串或 {@code null}
     */
    public static String trimToNull(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        return value.trim();
    }

    /**
     * 截断超长文本以匹配数据库列长度约束。
     *
     * @param text      原始文本
     * @param maxLength 最大字符数
     * @return 截断后文本（可空）
     */
    public static String truncate(String text, int maxLength) {
        if (text == null || maxLength <= 0) {
            return null;
        }
        if (text.length() <= maxLength) {
            return text;
        }
        return text.substring(0, maxLength);
    }

    /**
     * 规范化 HTTP 方法或编码字符串为大写（空白返回 {@code null}）。
     *
     * @param value 原始文本
     * @return 大写文本或 {@code null}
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
