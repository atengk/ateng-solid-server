package io.github.atengk.solid.ext.notice.support;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.LambdaUtils;
import com.baomidou.mybatisplus.core.toolkit.support.ColumnCache;
import com.baomidou.mybatisplus.core.toolkit.support.LambdaMeta;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.satoken.model.LoginUser;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.ext.notice.enums.ExtNoticeResultCode;
import io.github.atengk.solid.ext.notice.enums.NoticeLevelEnum;
import io.github.atengk.solid.ext.notice.enums.NoticeStatusEnum;
import io.github.atengk.solid.ext.notice.enums.NoticeTargetTypeEnum;
import io.github.atengk.solid.ext.notice.enums.NoticeTypeEnum;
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
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 通知公告与站内信扩展核心上下文、校验、安全路由检查与跨库查询辅助工具。
 *
 * @author Ateng
 * @since 2026-12-05
 */
public final class ExtNoticeContextSupport {

    /**
     * 常规管理分页查询单页安全上限
     */
    public static final long DEFAULT_MAX_PAGE_SIZE = 100L;

    /**
     * 批量 SQL 查询安全分块上限（对齐全局分页保护阈值）
     */
    public static final int MAX_SQL_CHUNK_SIZE = 500;

    /**
     * SQL LIKE 查询跨数据库统一转义符（兼容 MySQL、PostgreSQL 与 H2 双模）
     */
    public static final char LIKE_ESCAPE_CHAR = '!';

    private static final int MAX_BIZ_URL_LENGTH = 255;

    /**
     * 安全查询串键与值字符白名单（仅允许字母、数字、点、下划线与连字符）
     */
    private static final Pattern SAFE_QUERY_TOKEN_PATTERN = Pattern.compile("^[a-zA-Z0-9._-]+$");

    private ExtNoticeContextSupport() {
    }

    /**
     * 解析当前生效的工作租户主键；单租户关闭态未显式绑定上下文时安全回退平台默认租户 {@code 0L}。
     *
     * @param tenantProperties 多租户全局配置（可为 {@code null}）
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
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "查询时间起止范围不合法");
        }
    }

    /**
     * 校验并规范化站内业务跳转路径：{@code null} 或空白归一为 {@code null}；
     * 非空时仅允许单斜杠开头的站内相对路由，严禁双斜杠、协议头、路径穿越、反斜杠、冒号、片段或空白控制符，
     * 允许携带可选安全字符白名单查询串（{@code ?k1=v1&k2=v2}，键与值均须匹配 {@code ^[a-zA-Z0-9._-]+$}，总长不超过 255）。
     *
     * @param rawBizUrl 原始业务跳转路径
     * @return 规范化后的相对路径或 {@code null}
     */
    public static String validateAndNormalizeBizUrl(String rawBizUrl) {
        String trimmed = trimToNull(rawBizUrl);
        if (trimmed == null) {
            return null;
        }
        if (trimmed.length() > MAX_BIZ_URL_LENGTH
                || !trimmed.startsWith("/")
                || trimmed.startsWith("//")
                || trimmed.contains("..")
                || trimmed.contains("\\")
                || trimmed.contains(":")
                || trimmed.contains("#")) {
            throw new BusinessException(ExtNoticeResultCode.NOTICE_BIZ_URL_INVALID);
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (Character.isWhitespace(ch) || Character.isISOControl(ch)) {
                throw new BusinessException(ExtNoticeResultCode.NOTICE_BIZ_URL_INVALID);
            }
        }
        int queryIdx = trimmed.indexOf('?');
        if (queryIdx >= 0) {
            String query = trimmed.substring(queryIdx + 1);
            if (query.isEmpty() || query.indexOf('?') >= 0) {
                throw new BusinessException(ExtNoticeResultCode.NOTICE_BIZ_URL_INVALID);
            }
            // 使用 limit=-1 保留末尾空段，防止 /ext/notice?a=1& 或 && 被静默忽略
            String[] pairs = query.split("&", -1);
            for (String pair : pairs) {
                int eqIdx = pair.indexOf('=');
                if (eqIdx <= 0 || eqIdx == pair.length() - 1 || pair.indexOf('=', eqIdx + 1) >= 0) {
                    throw new BusinessException(ExtNoticeResultCode.NOTICE_BIZ_URL_INVALID);
                }
                String key = pair.substring(0, eqIdx);
                String value = pair.substring(eqIdx + 1);
                if (!SAFE_QUERY_TOKEN_PATTERN.matcher(key).matches()
                        || !SAFE_QUERY_TOKEN_PATTERN.matcher(value).matches()) {
                    throw new BusinessException(ExtNoticeResultCode.NOTICE_BIZ_URL_INVALID);
                }
            }
        }
        return trimmed;
    }

    /**
     * 校验并规范化通知体裁编码。
     *
     * @param rawNoticeType 原始体裁编码
     * @return 规范化 {@link NoticeTypeEnum}
     */
    public static NoticeTypeEnum requireNoticeType(String rawNoticeType) {
        String normalized = trimUpperToNull(rawNoticeType);
        if (normalized != null) {
            for (NoticeTypeEnum item : NoticeTypeEnum.values()) {
                if (item.getCode().equals(normalized)) {
                    return item;
                }
            }
        }
        throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "不支持的通知体裁: " + rawNoticeType);
    }

    /**
     * 校验并规范化通知重要程度编码。
     *
     * @param rawLevel 原始重要程度编码
     * @return 规范化 {@link NoticeLevelEnum}
     */
    public static NoticeLevelEnum requireNoticeLevel(String rawLevel) {
        String normalized = trimUpperToNull(rawLevel);
        if (normalized != null) {
            for (NoticeLevelEnum item : NoticeLevelEnum.values()) {
                if (item.getCode().equals(normalized)) {
                    return item;
                }
            }
        }
        throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "不支持的通知重要程度: " + rawLevel);
    }

    /**
     * 校验并规范化通知投递范围编码。
     *
     * @param rawTargetType 原始投递范围编码
     * @return 规范化 {@link NoticeTargetTypeEnum}
     */
    public static NoticeTargetTypeEnum requireTargetType(String rawTargetType) {
        String normalized = trimUpperToNull(rawTargetType);
        if (normalized != null) {
            for (NoticeTargetTypeEnum item : NoticeTargetTypeEnum.values()) {
                if (item.getCode().equals(normalized)) {
                    return item;
                }
            }
        }
        throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "不支持的投递范围类型: " + rawTargetType);
    }

    /**
     * 校验并规范化可选通知体裁筛选参数。
     *
     * @param rawNoticeType 原始筛选项
     * @return 规范化大写编码或 {@code null}
     */
    public static String normalizeOptionalNoticeType(String rawNoticeType) {
        String normalized = trimUpperToNull(rawNoticeType);
        if (normalized == null) {
            return null;
        }
        return requireNoticeType(normalized).getCode();
    }

    /**
     * 校验并规范化可选通知重要程度筛选参数。
     *
     * @param rawLevel 原始筛选项
     * @return 规范化大写编码或 {@code null}
     */
    public static String normalizeOptionalLevel(String rawLevel) {
        String normalized = trimUpperToNull(rawLevel);
        if (normalized == null) {
            return null;
        }
        return requireNoticeLevel(normalized).getCode();
    }

    /**
     * 校验并规范化可选通知状态筛选参数。
     *
     * @param rawStatus 原始筛选项
     * @return 规范化大写编码或 {@code null}
     */
    public static String normalizeOptionalStatus(String rawStatus) {
        String normalized = trimUpperToNull(rawStatus);
        if (normalized == null) {
            return null;
        }
        for (NoticeStatusEnum item : NoticeStatusEnum.values()) {
            if (item.getCode().equals(normalized)) {
                return item.getCode();
            }
        }
        throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "不支持的通知状态: " + rawStatus);
    }

    /**
     * 校验并规范化可选投递范围筛选参数。
     *
     * @param rawTargetType 原始筛选项
     * @return 规范化大写编码或 {@code null}
     */
    public static String normalizeOptionalTargetType(String rawTargetType) {
        String normalized = trimUpperToNull(rawTargetType);
        if (normalized == null) {
            return null;
        }
        return requireTargetType(normalized).getCode();
    }

    /**
     * 校验并去重规范化投递目标主键列表（{@code ALL} 返回空列表）。
     *
     * @param targetType 投递范围
     * @param rawIds     原始目标主键列表
     * @return 去重保序的有效正整数目标主键列表
     */
    public static List<Long> normalizeTargetIds(NoticeTargetTypeEnum targetType, List<Long> rawIds) {
        if (targetType == NoticeTargetTypeEnum.ALL) {
            return Collections.emptyList();
        }
        Set<Long> unique = new LinkedHashSet<>();
        if (rawIds != null) {
            for (Long id : rawIds) {
                if (id == null || id <= 0L) {
                    throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "投递目标主键必须为正整数");
                }
                unique.add(id);
            }
        }
        if (unique.isEmpty()) {
            throw new BusinessException(ExtNoticeResultCode.NOTICE_TARGET_REQUIRED);
        }
        return new ArrayList<>(unique);
    }

    /**
     * 将有序目标主键列表序列化为标准紧凑 JSON 数组字符串（空列表返回 {@code null}）。
     *
     * @param targetIds 规范化目标主键列表
     * @return JSON 数组字符串或 {@code null}
     */
    public static String serializeTargetIds(List<Long> targetIds) {
        if (CollectionUtils.isEmpty(targetIds)) {
            return null;
        }
        return targetIds.stream()
                .map(String::valueOf)
                .collect(Collectors.joining(",", "[", "]"));
    }

    /**
     * 从持久层存储字符串反序列化有序目标主键列表。
     *
     * @param serialized 目标主键 JSON 数组或逗号分隔串
     * @return 有序目标主键列表（空时返回不可变空集合）
     */
    public static List<Long> parseSerializedTargetIds(String serialized) {
        String trimmed = trimToNull(serialized);
        if (trimmed == null) {
            return Collections.emptyList();
        }
        String body = trimmed;
        if (body.startsWith("[") && body.endsWith("]")) {
            body = body.substring(1, body.length() - 1).trim();
        }
        if (body.isEmpty()) {
            return Collections.emptyList();
        }
        String[] parts = body.split(",");
        Set<Long> parsed = new LinkedHashSet<>(parts.length);
        for (String part : parts) {
            if (!StringUtils.hasText(part)) {
                continue;
            }
            parsed.add(Long.parseLong(part.trim()));
        }
        return parsed.isEmpty() ? Collections.emptyList() : new ArrayList<>(parsed);
    }

    /**
     * 解析并校验批量删除的逗号分隔通知主键列表。
     *
     * @param ids      逗号分隔主键串
     * @param maxCount 单批允许最大删除条数
     * @return 去重保序的正整数主键列表
     */
    public static List<Long> parseBatchDeleteIds(String ids, int maxCount) {
        if (!StringUtils.hasText(ids)) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "待删除通知主键不能为空");
        }
        String[] segments = ids.split(",");
        Set<Long> parsed = new LinkedHashSet<>(segments.length);
        for (String segment : segments) {
            if (!StringUtils.hasText(segment)) {
                throw new BusinessException(CommonResultCode.BAD_REQUEST, "通知主键标识格式无效");
            }
            long value;
            try {
                value = Long.parseLong(segment.trim());
            } catch (NumberFormatException ex) {
                throw new BusinessException(CommonResultCode.BAD_REQUEST, "通知主键标识必须为有效数字", ex);
            }
            if (value <= 0L) {
                throw new BusinessException(CommonResultCode.BAD_REQUEST, "通知主键标识必须为正整数");
            }
            parsed.add(value);
        }
        if (parsed.size() > maxCount) {
            throw new BusinessException(
                    ExtNoticeResultCode.NOTICE_DELETE_BATCH_TOO_LARGE,
                    "单次最多允许批量删除 " + maxCount + " 条通知"
            );
        }
        return new ArrayList<>(parsed);
    }

    /**
     * 解析当前操作人主键与名称快照（非登录内部发信场景安全回退至指定/系统快照）。
     *
     * @param preferredUserId   调用方显式指定操作人主键（可空）
     * @param preferredUserName 调用方显式指定操作人名称（可空）
     * @return 操作人快照
     */
    public static OperatorSnapshot resolveOperatorSnapshot(Long preferredUserId, String preferredUserName) {
        if (preferredUserId != null && preferredUserId > 0L && StringUtils.hasText(preferredUserName)) {
            return new OperatorSnapshot(preferredUserId, preferredUserName.trim());
        }
        try {
            LoginUser loginUser = LoginHelper.getLoginUser(SolidConstants.ADMIN_LOGIN_TYPE);
            if (loginUser != null && StringUtils.hasText(loginUser.getUserId())) {
                long uid = Long.parseLong(loginUser.getUserId().trim());
                String name = StringUtils.hasText(loginUser.getUserName())
                        ? loginUser.getUserName().trim()
                        : (StringUtils.hasText(loginUser.getUserAccount())
                        ? loginUser.getUserAccount().trim()
                        : String.valueOf(uid));
                return new OperatorSnapshot(uid, name);
            }
        } catch (Exception ignored) {
            // 非 Web 请求或测试环境回退至上下文用户或系统标识
        }
        Long contextUserId = UserContextHolder.getUserIdAsLong();
        if (contextUserId != null && contextUserId > 0L) {
            return new OperatorSnapshot(contextUserId, StringUtils.hasText(preferredUserName) ? preferredUserName.trim() : String.valueOf(contextUserId));
        }
        return new OperatorSnapshot(
                preferredUserId != null && preferredUserId > 0L ? preferredUserId : 0L,
                StringUtils.hasText(preferredUserName) ? preferredUserName.trim() : "SYSTEM"
        );
    }

    /**
     * 按固定分块大小切分列表。
     *
     * @param source    源列表
     * @param chunkSize 分块上限
     * @param <T>       元素类型
     * @return 不可变分块视图列表
     */
    public static <T> List<List<T>> partition(List<T> source, int chunkSize) {
        if (CollectionUtils.isEmpty(source)) {
            return Collections.emptyList();
        }
        int safeSize = Math.max(1, chunkSize);
        List<List<T>> batches = new ArrayList<>((source.size() + safeSize - 1) / safeSize);
        for (int i = 0; i < source.size(); i += safeSize) {
            batches.add(source.subList(i, Math.min(i + safeSize, source.size())));
        }
        return batches;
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
        String pattern = buildContainsLikePattern(rawValue);
        if (wrapper == null || column == null || pattern == null) {
            return;
        }
        String columnName = resolveColumnName(column);
        wrapper.apply(columnName + " LIKE {0} ESCAPE '" + LIKE_ESCAPE_CHAR + "'", pattern);
    }

    /**
     * 构造跨数据库一致的 {@code %escaped%} LIKE 模式串（为空或纯空白时返回 {@code null}）。
     *
     * @param rawValue 原始模糊关键字
     * @return 转义后的包含匹配模式串或 {@code null}
     */
    public static String buildContainsLikePattern(String rawValue) {
        String escaped = escapeLikePattern(rawValue);
        return escaped != null ? "%" + escaped + "%" : null;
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

    /**
     * 操作人快照值对象。
     *
     * @param userId   操作人主键
     * @param userName 操作人展示名称
     */
    public record OperatorSnapshot(Long userId, String userName) {
    }
}
