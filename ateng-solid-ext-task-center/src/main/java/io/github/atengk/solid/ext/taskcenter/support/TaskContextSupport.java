package io.github.atengk.solid.ext.taskcenter.support;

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
import io.github.atengk.solid.ext.taskcenter.enums.ExtTaskCenterResultCode;
import org.apache.ibatis.reflection.property.PropertyNamer;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

/**
 * 异步任务中心上下文、跨数据库安全 LIKE 转义、分页转换与下载文件名清洗辅助工具。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public final class TaskContextSupport {

    /**
     * 业务时间展示统一锁定东八区
     */
    public static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");

    /**
     * SQL LIKE 查询跨数据库统一转义符（兼容 MySQL、PostgreSQL 与 H2 双模）
     */
    public static final char LIKE_ESCAPE_CHAR = '!';

    private TaskContextSupport() {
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
     * 校验查询起止时间范围合法性。
     *
     * @param beginTime 起始时间
     * @param endTime   截止时间
     */
    public static void assertValidTimeRange(LocalDateTime beginTime, LocalDateTime endTime) {
        if (beginTime != null && endTime != null && beginTime.isAfter(endTime)) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_PARAMS_INVALID, "查询起止时间范围不合法");
        }
    }

    /**
     * 为 {@link LambdaQueryWrapper} 追加跨数据库安全包含匹配（{@code column LIKE '%escaped%' ESCAPE '!'}）。
     *
     * @param wrapper  查询包装器
     * @param column   实体列 Lambda 引用
     * @param rawValue 原始模糊关键字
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
     * 规范化字符串为大写（空白返回 {@code null}）。
     *
     * @param value 原始字符串
     * @return 大写字符串或 {@code null}
     */
    public static String trimUpperToNull(String value) {
        String trimmed = trimToNull(value);
        return trimmed != null ? trimmed.toUpperCase(Locale.ROOT) : null;
    }

    /**
     * 过滤控制字符、引号与路径分隔符，产出可安全放入响应头的文件名。
     *
     * @param rawFilename 原始文件名
     * @param fallbackExt 默认扩展名（不含点）
     * @return 安全下载文件名
     */
    public static String sanitizeDownloadFilename(String rawFilename, String fallbackExt) {
        String trimmed = trimToNull(rawFilename);
        if (trimmed == null) {
            return "artifact." + (StringUtils.hasText(fallbackExt) ? fallbackExt : "bin");
        }
        int slashIdx = Math.max(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'));
        String baseName = slashIdx >= 0 ? trimmed.substring(slashIdx + 1) : trimmed;
        StringBuilder clean = new StringBuilder(baseName.length());
        for (int i = 0; i < baseName.length(); i++) {
            char ch = baseName.charAt(i);
            if (ch < 32 || ch == 127 || ch == '"' || ch == ';' || ch == '\\' || ch == '/') {
                clean.append('_');
            } else {
                clean.append(ch);
            }
        }
        String result = clean.toString().replace("..", "_").trim();
        if (result.isEmpty()) {
            return "artifact." + (StringUtils.hasText(fallbackExt) ? fallbackExt : "bin");
        }
        if (result.length() > 200) {
            return result.substring(0, 200);
        }
        return result;
    }

    /**
     * 构造强制附件下载的 {@code Content-Disposition: attachment} 头值。
     *
     * @param safeFilename 清洗后的安全文件名
     * @return 完整 Content-Disposition 字符串
     */
    public static String buildAttachmentDisposition(String safeFilename) {
        String resolved = sanitizeDownloadFilename(safeFilename, "xlsx");
        String asciiFallback = resolved.replaceAll("[^\\x20-\\x7E]", "_").replace('"', '_');
        if (asciiFallback.isEmpty()) {
            asciiFallback = "artifact";
        }
        String encoded = URLEncoder.encode(resolved, StandardCharsets.UTF_8).replace("+", "%20");
        return "attachment; filename=\"" + asciiFallback + "\"; filename*=UTF-8''" + encoded;
    }

    /**
     * 截断异常文本并清洗换行符，防止错误摘要过长或日志注入。
     *
     * @param raw    原始消息
     * @param maxLen 最大长度
     * @return 截断清洗后的文本
     */
    public static String truncateSingleLine(String raw, int maxLen) {
        String trimmed = trimToNull(raw);
        if (trimmed == null) {
            return null;
        }
        String singleLine = trimmed.replace('\r', ' ').replace('\n', ' ').trim();
        if (singleLine.length() <= maxLen) {
            return singleLine;
        }
        return singleLine.substring(0, maxLen);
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
