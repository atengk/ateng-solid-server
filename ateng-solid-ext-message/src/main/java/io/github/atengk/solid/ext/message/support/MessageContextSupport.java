package io.github.atengk.solid.ext.message.support;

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
import io.github.atengk.boot.core.util.DesensitizeUtil;
import io.github.atengk.boot.satoken.model.LoginUser;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.message.MessageChannelType;
import io.github.atengk.solid.ext.message.enums.ExtMessageResultCode;
import io.github.atengk.solid.ext.message.enums.MessageReceiverType;
import org.apache.ibatis.reflection.property.PropertyNamer;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 消息中心上下文解析、分页转换、安全检索、脱敏展示与逻辑渠道命名空间工具（零 Servlet 依赖）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
public final class MessageContextSupport {

    /**
     * SQL LIKE 查询跨数据库统一转义符
     */
    public static final char LIKE_ESCAPE_CHAR = '!';

    /**
     * 消息中心专属动态渠道逻辑命名空间正则：{@code extmsg:t{tenantId}:{channelCode}}
     */
    public static final Pattern LOGICAL_CHANNEL_NAME_PATTERN =
            Pattern.compile("^extmsg:t(\\d+):([a-z0-9][a-z0-9_-]{0,63})$");

    private static final Pattern SENSITIVE_QUERY_PARAM_PATTERN =
            Pattern.compile("(?i)([?&](?:key|access_token|secret|token|password|pwd)=)([^&\\s]+)");

    private MessageContextSupport() {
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
     * 获取当前操作人账号名称（优先取登录账号与用户名，脱离 Web 上下文执行时安全回退 {@code SYSTEM}）。
     *
     * @return 当前操作人账号名称
     */
    public static String currentOperatorUsername() {
        try {
            LoginUser loginUser = LoginHelper.getLoginUser(SolidConstants.ADMIN_LOGIN_TYPE);
            if (loginUser != null) {
                if (StringUtils.hasText(loginUser.getUserAccount())) {
                    return loginUser.getUserAccount().trim();
                }
                if (StringUtils.hasText(loginUser.getUserName())) {
                    return loginUser.getUserName().trim();
                }
                if (StringUtils.hasText(loginUser.getUserId())) {
                    return loginUser.getUserId().trim();
                }
            }
        } catch (Throwable ignored) {
            // 单元测试或非 Web 线程未初始化 Sa-Token 上下文时继续回退 UserContextHolder
        }
        String userId = UserContextHolder.get();
        if (StringUtils.hasText(userId)) {
            return userId.trim();
        }
        return "SYSTEM";
    }

    /**
     * 构建动态渠道与底座注册表/缓存驱逐隔离的逻辑命名空间名称（{@code extmsg:t{tenantId}:{channelCode}}）。
     *
     * @param tenantId    租户主键
     * @param channelCode 渠道编码
     * @return 规范逻辑渠道名
     */
    public static String buildLogicalChannelName(Long tenantId, String channelCode) {
        long safeTenant = tenantId != null ? tenantId : SolidConstants.PLATFORM_TENANT_ID;
        String safeCode = trimToNull(channelCode);
        return "extmsg:t" + safeTenant + ":" + (safeCode != null ? safeCode : "");
    }

    /**
     * 严格解析消息中心专属逻辑渠道名（{@code extmsg:t{tenantId}:{channelCode}}），任何非本命名空间的名称直接返回 {@code null}。
     *
     * @param logicalChannelName 逻辑渠道名称
     * @return 规范租户与渠道编码键值对；不匹配时返回 {@code null}
     */
    public static LogicalChannelKey parseLogicalChannelName(String logicalChannelName) {
        String trimmed = trimToNull(logicalChannelName);
        if (trimmed == null) {
            return null;
        }
        Matcher matcher = LOGICAL_CHANNEL_NAME_PATTERN.matcher(trimmed);
        if (!matcher.matches()) {
            return null;
        }
        try {
            long tenantId = Long.parseLong(matcher.group(1));
            if (tenantId < 0L) {
                return null;
            }
            return new LogicalChannelKey(tenantId, matcher.group(2));
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    /**
     * 严格解析并校验通道类型，拒绝除五类官方出口以外的一切枚举值（含 {@code GENERIC}）。
     *
     * @param raw 原始通道类型字符串
     * @return 合法的 {@link MessageChannelType}
     */
    public static MessageChannelType parseChannelTypeStrict(String raw) {
        String trimmed = trimToNull(raw);
        if (trimmed == null) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_CHANNEL_CONFIG_INVALID, "通道类型不能为空");
        }
        String upper = trimmed.toUpperCase(Locale.ROOT);
        for (MessageChannelType type : MessageChannelType.values()) {
            if (type.name().equals(upper)) {
                return type;
            }
        }
        throw new BusinessException(
                ExtMessageResultCode.MESSAGE_CHANNEL_CONFIG_INVALID,
                "不支持的通道类型: " + trimmed + "，仅允许 WECOM / DINGTALK / FEISHU / SMS / EMAIL"
        );
    }

    /**
     * 判断通道类型是否属于协同群机器人出口。
     *
     * @param channelType 通道类型
     * @return true 若为企微、钉钉或飞书群机器人
     */
    public static boolean isRobotChannel(MessageChannelType channelType) {
        return channelType == MessageChannelType.WECOM
                || channelType == MessageChannelType.DINGTALK
                || channelType == MessageChannelType.FEISHU;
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
     * 对 Webhook 地址执行严格脱敏（仅保留协议、主机与端口，彻底掩码路径与查询密钥）。
     *
     * @param webhookUrl 原始 Webhook 地址
     * @return 脱敏展示地址；为空时返回 {@code null}
     */
    public static String maskWebhookUrl(String webhookUrl) {
        String trimmed = trimToNull(webhookUrl);
        if (trimmed == null) {
            return null;
        }
        try {
            URI uri = URI.create(trimmed);
            if (StringUtils.hasText(uri.getScheme()) && StringUtils.hasText(uri.getHost())) {
                String portPart = uri.getPort() > 0 ? ":" + uri.getPort() : "";
                return uri.getScheme().toLowerCase(Locale.ROOT) + "://" + uri.getHost() + portPart + "/***";
            }
        } catch (IllegalArgumentException ignored) {
            // 非标准 URI 时回退长度掩码
        }
        return DesensitizeUtil.mask(trimmed, Math.min(8, trimmed.length()), Math.max(8, trimmed.length() - 4));
    }

    /**
     * 按目标类型生成脱敏收件人展示串。
     *
     * @param receiverType 目标类型
     * @param rawReceiver  原始目标（手机、邮箱或群显示名称）
     * @return 脱敏展示串
     */
    public static String maskReceiver(MessageReceiverType receiverType, String rawReceiver) {
        String trimmed = trimToNull(rawReceiver);
        if (trimmed == null) {
            return "***";
        }
        if (receiverType == MessageReceiverType.PHONE) {
            return truncate(DesensitizeUtil.mobilePhone(trimmed), 128);
        }
        if (receiverType == MessageReceiverType.EMAIL) {
            return truncate(DesensitizeUtil.email(trimmed), 128);
        }
        return truncate(trimmed, 128);
    }

    /**
     * 清理并截断错误摘要，同时掩码潜在 URL 查询串中的敏感参数（上限 500 字符）。
     *
     * @param raw 原始错误信息
     * @return 脱敏后的错误摘要
     */
    public static String sanitizeErrorMessage(String raw) {
        String trimmed = trimToNull(raw);
        if (trimmed == null) {
            return null;
        }
        String singleLine = trimmed.replace('\r', ' ').replace('\n', ' ').replace('\0', ' ');
        String masked = SENSITIVE_QUERY_PARAM_PATTERN.matcher(singleLine).replaceAll("$1***");
        return truncate(masked, 500);
    }

    /**
     * 按最大字符数安全截断文本。
     *
     * @param value    原始文本
     * @param maxChars 最大字符数
     * @return 截断后文本
     */
    public static String truncate(String value, int maxChars) {
        if (value == null || maxChars <= 0) {
            return value;
        }
        if (value.length() <= maxChars) {
            return value;
        }
        return value.substring(0, maxChars);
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

    /**
     * 已解析的消息中心逻辑渠道命名空间键。
     *
     * @param tenantId    渠道归属租户主键
     * @param channelCode 渠道编码
     */
    public record LogicalChannelKey(long tenantId, String channelCode) {
    }
}
