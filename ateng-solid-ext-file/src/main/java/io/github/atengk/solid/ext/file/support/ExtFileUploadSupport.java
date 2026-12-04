package io.github.atengk.solid.ext.file.support;

import cn.dev33.satoken.SaManager;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.model.LoginUser;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.ext.file.enums.ExtFileUploadMode;
import io.github.atengk.solid.ext.file.enums.FileAccessLevelEnum;
import io.github.atengk.solid.ext.file.properties.SolidExtFileProperties;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 上传协议辅助工具：处理操作人快照解析、公私对象键生成、三态模式裁决及浏览器禁用请求头过滤。
 *
 * @author Ateng
 * @since 2026-12-04
 */
public final class ExtFileUploadSupport {

    /**
     * 单文件预签名直传模式标识
     */
    public static final String MODE_PRESIGNED_SINGLE = "PRESIGNED_SINGLE";

    /**
     * 分片预签名直传模式标识
     */
    public static final String MODE_PRESIGNED_MULTIPART = "PRESIGNED_MULTIPART";

    /**
     * 服务端原始流分片代理模式标识
     */
    public static final String MODE_SERVER_PROXY = "SERVER_PROXY";

    private static final DateTimeFormatter DATE_DIR_FORMATTER = DateTimeFormatter.ofPattern("yyyy/MM/dd");
    private static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");

    private ExtFileUploadSupport() {
    }

    /**
     * 解析当前管理端操作人主键与账号快照。
     *
     * @return 当前操作人信息
     */
    public static OperatorSnapshot resolveCurrentOperator() {
        if (SaManager.getSaTokenContext().isValid()) {
            LoginUser loginUser = LoginHelper.getLoginUser(SolidConstants.ADMIN_LOGIN_TYPE);
            if (loginUser != null && StringUtils.hasText(loginUser.getUserId())) {
                long userId = parsePositiveUserId(loginUser.getUserId());
                String username = StringUtils.hasText(loginUser.getUserAccount())
                        ? loginUser.getUserAccount().trim()
                        : (StringUtils.hasText(loginUser.getUserName())
                        ? loginUser.getUserName().trim()
                        : loginUser.getUserId().trim());
                return new OperatorSnapshot(userId, username);
            }
        }
        Long contextUserId = UserContextHolder.getUserIdAsLong();
        if (contextUserId != null && contextUserId > 0L) {
            return new OperatorSnapshot(contextUserId, String.valueOf(contextUserId));
        }
        throw new BusinessException(CommonResultCode.UNAUTHORIZED, "未识别当前登录操作人");
    }

    /**
     * 校验并规范化访问级别（默认 {@code PRIVATE}，仅允许 {@code PRIVATE} 或 {@code PUBLIC}）。
     *
     * @param rawAccessLevel 原始访问级别
     * @return 规范化大写访问级别
     */
    public static String normalizeAccessLevel(String rawAccessLevel) {
        if (!StringUtils.hasText(rawAccessLevel)) {
            return FileAccessLevelEnum.PRIVATE.getCode();
        }
        String upper = rawAccessLevel.trim().toUpperCase(Locale.ROOT);
        if (!FileAccessLevelEnum.PRIVATE.getCode().equals(upper)
                && !FileAccessLevelEnum.PUBLIC.getCode().equals(upper)) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "访问级别仅支持 PRIVATE 或 PUBLIC");
        }
        return upper;
    }

    /**
     * 生成公私前缀隔离的标准对象键：{@code {private|public}/{tenantId}/{yyyy}/{MM}/{dd}/{uuid32}.{ext}}。
     *
     * @param accessLevel 规范化访问级别
     * @param tenantId    工作租户主键
     * @param fileExt     小写扩展名
     * @return 规范对象相对键
     */
    public static String generateObjectKey(String accessLevel, Long tenantId, String fileExt) {
        String prefix = FileAccessLevelEnum.PUBLIC.getCode().equalsIgnoreCase(accessLevel) ? "public" : "private";
        String dateDir = LocalDate.now(SHANGHAI_ZONE).format(DATE_DIR_FORMATTER);
        String uuid32 = UUID.randomUUID().toString().replace("-", "");
        return String.format("%s/%d/%s/%s.%s", prefix, tenantId, dateDir, uuid32, fileExt);
    }

    /**
     * 裁决本次上传实际使用的传输协议模式。
     *
     * @param properties  扩展配置
     * @param storageType 底层存储驱动类型
     * @param fileSize    文件总字节数
     * @return 三态模式之一
     */
    public static String resolveEffectiveUploadMode(
            SolidExtFileProperties properties,
            String storageType,
            long fileSize
    ) {
        if (properties.getUploadMode() == ExtFileUploadMode.SERVER_PROXY
                || "local".equalsIgnoreCase(storageType)) {
            return MODE_SERVER_PROXY;
        }
        if (fileSize < properties.getPresignedSingleThreshold().toBytes()) {
            return MODE_PRESIGNED_SINGLE;
        }
        return MODE_PRESIGNED_MULTIPART;
    }

    /**
     * 剔除浏览器禁止由 JS 手工覆写的标头（如 {@code Content-Length}、{@code Host}），保留安全直传自定义头。
     *
     * @param rawHeaders 底座签名返回的原始请求头映射
     * @return 安全透传给浏览器的不可变请求头映射
     */
    public static Map<String, String> sanitizePresignedHeaders(Map<String, String> rawHeaders) {
        if (rawHeaders == null || rawHeaders.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> filtered = new LinkedHashMap<>(rawHeaders.size());
        for (Map.Entry<String, String> entry : rawHeaders.entrySet()) {
            String key = entry.getKey();
            if (!StringUtils.hasText(key)) {
                continue;
            }
            String lower = key.trim().toLowerCase(Locale.ROOT);
            if ("content-length".equals(lower) || "host".equals(lower) || "connection".equals(lower)) {
                continue;
            }
            filtered.put(key, entry.getValue());
        }
        return Collections.unmodifiableMap(filtered);
    }

    private static long parsePositiveUserId(String rawUserId) {
        try {
            long value = Long.parseLong(rawUserId.trim());
            if (value > 0L) {
                return value;
            }
        } catch (NumberFormatException ignored) {
            // 统一由下方异常提示
        }
        throw new BusinessException(CommonResultCode.UNAUTHORIZED, "当前登录操作人主键格式无效");
    }

    /**
     * 当前操作人快照。
     *
     * @param userId   用户主键
     * @param userName 用户账号
     */
    public record OperatorSnapshot(Long userId, String userName) {
    }
}
