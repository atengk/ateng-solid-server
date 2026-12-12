package io.github.atengk.solid.ext.screen.support;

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
import org.apache.ibatis.reflection.property.PropertyNamer;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

/**
 * 实时数据大屏扩展上下文解析、分页转换与双数据库安全模糊检索辅助工具（零 Servlet 依赖）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
public final class ScreenContextSupport {

    /**
     * SQL LIKE 查询跨数据库统一转义符
     */
    public static final char LIKE_ESCAPE_CHAR = '!';

    private ScreenContextSupport() {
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
     * 生成指定租户、大屏与运行模式对应的 WebSocket 群组标识（{@code screen:{tenantId}:{screenId}:{mode}}）。
     *
     * @param tenantId 租户主键
     * @param screenId 大屏主键
     * @param mode     运行模式（{@code published} 或 {@code draft}）
     * @return 规范群组标识
     */
    public static String buildGroupId(Long tenantId, Long screenId, String mode) {
        long safeTenant = tenantId != null ? tenantId : SolidConstants.PLATFORM_TENANT_ID;
        String safeMode = "draft".equalsIgnoreCase(mode) ? "draft" : "published";
        return "screen:" + safeTenant + ":" + screenId + ":" + safeMode;
    }

    private static String escapeLikePattern(String rawValue) {
        String trimmed = trimToNull(rawValue);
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
        if (columnMap != null) {
            ColumnCache cache = columnMap.get(fieldName.toUpperCase(Locale.ENGLISH));
            if (cache != null && StringUtils.hasText(cache.getColumn())) {
                return cache.getColumn();
            }
        }
        return camelToSnakeCase(fieldName);
    }

    private static String camelToSnakeCase(String fieldName) {
        StringBuilder sb = new StringBuilder(fieldName.length() + 4);
        for (int i = 0; i < fieldName.length(); i++) {
            char ch = fieldName.charAt(i);
            if (Character.isUpperCase(ch) && i > 0) {
                sb.append('_').append(Character.toLowerCase(ch));
            } else {
                sb.append(Character.toLowerCase(ch));
            }
        }
        return sb.toString();
    }
}
