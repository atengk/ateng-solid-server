package io.github.atengk.solid.ext.document.support;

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
import io.github.atengk.solid.common.spi.document.DocumentRetentionPolicy;
import io.github.atengk.solid.common.spi.document.DocumentTemplateType;
import io.github.atengk.solid.ext.document.enums.DocumentSealScope;
import io.github.atengk.solid.ext.document.enums.ExtDocumentResultCode;
import org.apache.ibatis.reflection.property.PropertyNamer;
import org.springframework.core.env.Environment;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * 文档中心通用上下文、分页映射、安全 LIKE 检索、编码规范校验与摘要计算支撑工具（零 Servlet 与会话依赖）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public final class DocumentContextSupport {

    /**
     * 视觉印章法定效力澄清声明文案
     */
    public static final String VISUAL_SEAL_DISCLAIMER =
            "视觉印章仅用于版式辅助盖章与电子归档标识，不具备《电子签名法》规定的可靠 CA 数字签名法律效力";

    /**
     * SQL LIKE 查询跨数据库统一转义符
     */
    public static final char LIKE_ESCAPE_CHAR = '!';

    private static final Pattern CODE_PATTERN = Pattern.compile("^[a-zA-Z0-9][a-zA-Z0-9._-]{0,63}$");

    private DocumentContextSupport() {
    }

    /**
     * 解析当前生效工作租户主键；未开启多租户时安全回退平台默认租户 {@code 0L}。
     *
     * @param tenantProperties 多租户全局配置属性（可空）
     * @return 工作租户主键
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
     * 判断当前运行环境是否处于生产 Profile（{@code prod}/{@code production}）。
     *
     * @param environment Spring 环境上下文
     * @return 若包含生产 Profile 返回 {@code true}
     */
    public static boolean isProductionProfile(Environment environment) {
        if (environment == null) {
            return false;
        }
        for (String profile : environment.getActiveProfiles()) {
            if (profile == null) {
                continue;
            }
            String lower = profile.trim().toLowerCase(Locale.ROOT);
            if ("prod".equals(lower)
                    || "production".equals(lower)
                    || lower.startsWith("prod-")
                    || lower.startsWith("prod_")) {
                return true;
            }
        }
        return false;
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
     * 校验模板编码或印章编码格式合法性（须以字母或数字开头，仅允许字母、数字、点、下划线或连字符，长度 1~64）。
     *
     * @param raw       原始编码
     * @param fieldDesc 字段中文名称（用于报错提示）
     * @return 清理后的合法编码
     */
    public static String requireValidCode(String raw, String fieldDesc) {
        String trimmed = trimToNull(raw);
        if (trimmed == null || !CODE_PATTERN.matcher(trimmed).matches()) {
            throw new BusinessException(
                    CommonResultCode.BAD_REQUEST,
                    fieldDesc + "格式不合法（须以字母或数字开头，仅限字母/数字/点/下划线/连字符，长度 1~64）"
            );
        }
        return trimmed;
    }

    /**
     * 严格解析模板源格式类型枚举。
     *
     * @param raw 原始类型字符串
     * @return 模板类型枚举
     */
    public static DocumentTemplateType parseTemplateTypeStrict(String raw) {
        String trimmed = trimToNull(raw);
        if (trimmed == null) {
            throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_FILE_INVALID, "模板类型不能为空");
        }
        String upper = trimmed.toUpperCase(Locale.ROOT);
        for (DocumentTemplateType type : DocumentTemplateType.values()) {
            if (type.name().equals(upper)) {
                return type;
            }
        }
        throw new BusinessException(
                ExtDocumentResultCode.DOC_TEMPLATE_FILE_INVALID,
                "不支持的模板类型: " + trimmed + "，仅允许 WORD_DOCX 或 PDF_FORM"
        );
    }

    /**
     * 严格解析视觉印章作用域枚举。
     *
     * @param raw 原始作用域字符串
     * @return 印章作用域枚举
     */
    public static DocumentSealScope parseSealScopeStrict(String raw) {
        String trimmed = trimToNull(raw);
        if (trimmed == null) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "印章作用域不能为空");
        }
        String upper = trimmed.toUpperCase(Locale.ROOT);
        for (DocumentSealScope scope : DocumentSealScope.values()) {
            if (scope.name().equals(upper)) {
                return scope;
            }
        }
        throw new BusinessException(
                CommonResultCode.BAD_REQUEST,
                "不支持的印章作用域: " + trimmed + "，仅允许 TENANT_PUBLIC 或 PERSONAL"
        );
    }

    /**
     * 解析生成产物保留策略枚举；缺省值回退 {@link DocumentRetentionPolicy#STANDARD}。
     *
     * @param raw 原始保留策略字符串
     * @return 保留策略枚举
     */
    public static DocumentRetentionPolicy parseRetentionPolicyOrDefault(String raw) {
        String trimmed = trimToNull(raw);
        if (trimmed == null) {
            return DocumentRetentionPolicy.STANDARD;
        }
        String upper = trimmed.toUpperCase(Locale.ROOT);
        for (DocumentRetentionPolicy policy : DocumentRetentionPolicy.values()) {
            if (policy.name().equals(upper)) {
                return policy;
            }
        }
        throw new BusinessException(
                CommonResultCode.BAD_REQUEST,
                "不支持的产物保留策略: " + trimmed + "，仅允许 TRIAL_TEMP / STANDARD / PERMANENT"
        );
    }

    /**
     * 规范化并校验原始上传文件名（剥离目录前缀，拦截空名称、路径穿越、空字节与换行符）。
     *
     * @param rawFilename 客户端原始文件名
     * @return 净化后的单级安全文件名
     */
    public static String sanitizeFilename(String rawFilename) {
        String trimmed = trimToNull(rawFilename);
        if (trimmed == null) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "上传文件名不能为空");
        }
        if (trimmed.contains("..") || trimmed.indexOf('\0') >= 0
                || trimmed.indexOf('\r') >= 0 || trimmed.indexOf('\n') >= 0) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "上传文件名包含非法路径穿越或控制字符");
        }
        int slashIdx = Math.max(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'));
        String baseName = slashIdx >= 0 ? trimmed.substring(slashIdx + 1).trim() : trimmed;
        if (baseName.isEmpty() || baseName.length() > 255) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "上传文件名长度不合法");
        }
        return baseName;
    }

    /**
     * 解析逗号分隔的批量主键 ID 列表（去重保序，限制单批上限 100 条）。
     *
     * @param rawIds    逗号分隔的主键串
     * @param fieldDesc 主键中文描述
     * @return 非空去重主键集合
     */
    public static List<Long> parseIds(String rawIds, String fieldDesc) {
        String trimmed = trimToNull(rawIds);
        if (trimmed == null) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, fieldDesc + "不能为空");
        }
        Set<Long> uniqueIds = new LinkedHashSet<>();
        for (String part : trimmed.split(",")) {
            String segment = part.trim();
            if (segment.isEmpty()) {
                continue;
            }
            try {
                long parsed = Long.parseLong(segment);
                if (parsed <= 0L) {
                    throw new BusinessException(CommonResultCode.BAD_REQUEST, "非法的" + fieldDesc + ": " + segment);
                }
                uniqueIds.add(parsed);
            } catch (NumberFormatException ex) {
                throw new BusinessException(CommonResultCode.BAD_REQUEST, "非法的" + fieldDesc + ": " + segment, ex);
            }
        }
        if (uniqueIds.isEmpty()) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, fieldDesc + "不能为空");
        }
        if (uniqueIds.size() > 100) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "单次批量操作最多支持 100 条记录");
        }
        return new ArrayList<>(uniqueIds);
    }

    /**
     * 计算字节数组小写十六进制 SHA-256 摘要。
     *
     * @param bytes 原始字节数组
     * @return 64 位小写 SHA-256 字符串
     */
    public static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(bytes != null ? bytes : new byte[0]);
            return HexFormat.of().formatHex(hashed);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("当前 JVM 缺少 SHA-256 摘要算法实现", ex);
        }
    }

    /**
     * 计算字符串 UTF-8 字节的 SHA-256 摘要。
     *
     * @param text 原始字符串
     * @return 64 位小写 SHA-256 字符串
     */
    public static String sha256Hex(String text) {
        return sha256Hex((text != null ? text : "").getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 为 {@link LambdaQueryWrapper} 追加安全包含匹配（统一转义 {@code !}、{@code %}、{@code _}）。
     *
     * @param wrapper  查询包装器
     * @param column   列 Lambda 引用
     * @param rawValue 模糊关键字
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
     * 将 MyBatis-Plus 分页对象转换为标准 {@link PageResult}，空页返回不可变空集合。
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
