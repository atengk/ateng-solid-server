package io.github.atengk.solid.ext.workflow.support;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.ext.workflow.api.result.ExtWorkflowResultCode;
import org.springframework.util.StringUtils;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.Objects;

/**
 * 审批工作流租户解析、跨租户观察态隔离、业务单据键编解码、异常解包与安全文件名辅助工具。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public final class WorkflowContextSupport {

    /**
     * 业务与调度时间展示统一锁定东八区
     */
    public static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");

    private static final int EXT_WORKFLOW_CODE_MIN = 120_001;
    private static final int EXT_WORKFLOW_CODE_MAX = 120_999;

    private WorkflowContextSupport() {
    }

    /**
     * 解析当前生效的工作租户主键；单租户关闭态未显式绑定上下文时安全回退平台默认租户 {@code 0L}。
     *
     * @param tenantProperties 多租户全局配置属性（可空）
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
     * 判断当前登录身份是否处于平台超级管理员跨租户观察态（账号归属 0 号平台租户，正在查看非 0 工作租户）。
     *
     * @param ownerTenantId     登录账号归属租户主键
     * @param effectiveTenantId 当前请求生效工作租户主键
     * @return true 表示处于跨租户观察态
     */
    public static boolean isCrossTenantObservation(Long ownerTenantId, Long effectiveTenantId) {
        return Objects.equals(ownerTenantId, SolidConstants.PLATFORM_TENANT_ID)
                && effectiveTenantId != null
                && !Objects.equals(effectiveTenantId, SolidConstants.PLATFORM_TENANT_ID);
    }

    /**
     * 拦截平台超级管理员在跨租户观察态执行个人发起、审批办理、重提、撤回、抄送或上传草稿附件操作。
     *
     * @param ownerTenantId     登录账号归属租户主键
     * @param effectiveTenantId 当前请求生效工作租户主键
     */
    public static void assertNotObservationForPersonalAction(Long ownerTenantId, Long effectiveTenantId) {
        if (isCrossTenantObservation(ownerTenantId, effectiveTenantId)) {
            throw new BusinessException(ExtWorkflowResultCode.OBSERVATION_PERSONAL_ACTION_FORBIDDEN);
        }
    }

    /**
     * 解析严格大于 0 的正整数主键（非法或非正整数返回 {@code null}）。
     *
     * @param raw 原始字符串
     * @return 正整数主键或 {@code null}
     */
    public static Long parsePositiveLong(String raw) {
        Long value = parseNonNegativeLong(raw);
        return value != null && value > 0L ? value : null;
    }

    /**
     * 解析大于等于 0 的非负整数主键（非法返回 {@code null}）。
     *
     * @param raw 原始字符串
     * @return 非负整数主键或 {@code null}
     */
    public static Long parseNonNegativeLong(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        try {
            long parsed = Long.parseLong(raw.trim());
            return parsed >= 0L ? parsed : null;
        } catch (NumberFormatException ex) {
            return null;
        }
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
     * 将业务单据类型 {@code bizType} 与业务主键 {@code bizKey} 组合为底座存储字段 {@code businessKey}。
     *
     * @param bizType 业务单据类型标识（可空）
     * @param bizKey  业务单据主键（可空）
     * @return 组合业务键（两者皆空返回 {@code null}）
     */
    public static String composeBusinessKey(String bizType, String bizKey) {
        String cleanType = trimToNull(bizType);
        String cleanKey = trimToNull(bizKey);
        if (cleanType == null && cleanKey == null) {
            return null;
        }
        if (cleanType == null) {
            return cleanKey;
        }
        if (cleanKey == null) {
            return cleanType;
        }
        return cleanType + ":" + cleanKey;
    }

    /**
     * 从组合存储键中拆解还原 {@code [bizType, bizKey]}（无冒号分隔时 {@code bizType} 为 {@code null}）。
     *
     * @param businessKey 底层存储业务键
     * @return 长度为 2 的字符串数组：{@code [0]=bizType, [1]=bizKey}
     */
    public static String[] splitBusinessKey(String businessKey) {
        String clean = trimToNull(businessKey);
        if (clean == null) {
            return new String[]{null, null};
        }
        int colonIdx = clean.indexOf(':');
        if (colonIdx <= 0 || colonIdx == clean.length() - 1) {
            return new String[]{null, clean};
        }
        return new String[]{
                trimToNull(clean.substring(0, colonIdx)),
                trimToNull(clean.substring(colonIdx + 1))
        };
    }

    /**
     * 过滤控制字符、引号与路径分隔符，产出可安全放入下载响应头的文件名。
     *
     * @param rawFilename 原始文件名
     * @param fallbackExt 默认扩展名（不含点）
     * @return 安全文件名
     */
    public static String sanitizeDownloadFilename(String rawFilename, String fallbackExt) {
        String trimmed = trimToNull(rawFilename);
        if (trimmed == null) {
            return "attachment." + (StringUtils.hasText(fallbackExt) ? fallbackExt : "bin");
        }
        int slashIdx = Math.max(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'));
        String baseName = slashIdx >= 0 ? trimmed.substring(slashIdx + 1) : trimmed;
        StringBuilder clean = new StringBuilder(baseName.length());
        for (int i = 0; i < baseName.length(); i++) {
            char ch = baseName.charAt(i);
            if (ch < 32 || ch == 127 || ch == '"' || ch == ';' || ch == '\\' || ch == '/') {
                continue;
            }
            clean.append(ch);
        }
        String result = clean.toString().trim();
        if (result.isEmpty()) {
            return "attachment." + (StringUtils.hasText(fallbackExt) ? fallbackExt : "bin");
        }
        return result.length() > 160 ? result.substring(0, 160) : result;
    }

    /**
     * 生成强制 {@code attachment} 处置方式且兼容 UTF-8 文件名的 {@code Content-Disposition} 响应头值。
     *
     * @param safeFilename 净化后的文件名
     * @return Content-Disposition 字符串
     */
    public static String buildAttachmentDisposition(String safeFilename) {
        String asciiFallback = sanitizeDownloadFilename(safeFilename, "bin").replaceAll("[^\\x20-\\x7E]", "_");
        if (!StringUtils.hasText(asciiFallback)) {
            asciiFallback = "attachment.bin";
        }
        String encoded = URLEncoder.encode(safeFilename, StandardCharsets.UTF_8).replace("+", "%20");
        return "attachment; filename=\"" + asciiFallback + "\"; filename*=UTF-8''" + encoded;
    }

    /**
     * 从底座异常因果链中提取 {@code ext-workflow}（120xxx）上层业务异常并原样解包抛出，
     * 避免选人守卫等 SPI 内部抛出的精确错误码被底座统一包装吞没。
     *
     * @param throwable 捕获到的异常
     * @return 原样透传或解包后的运行时异常
     */
    public static RuntimeException unwrapExtBusinessException(RuntimeException throwable) {
        Throwable cursor = throwable;
        while (cursor != null) {
            if (cursor instanceof BusinessException be
                    && be.getCode() != null
                    && be.getCode() >= EXT_WORKFLOW_CODE_MIN
                    && be.getCode() <= EXT_WORKFLOW_CODE_MAX) {
                return be;
            }
            cursor = cursor.getCause();
        }
        return throwable;
    }
}
