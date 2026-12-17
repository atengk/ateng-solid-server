package io.github.atengk.solid.ext.document.support;

import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.spi.document.DocumentRetentionPolicy;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.UUID;

/**
 * 文档中心 6 分层对象键前缀生成器（严格保留真实小写扩展名，严禁使用 {@code .tmp} 伪后缀或混用清理前缀）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public final class DocumentObjectKeySupport {

    /**
     * 文档模板源对象前缀（仅替换/删除模板时清理，永久排除定时清扫）
     */
    public static final String PREFIX_TEMPLATE = "doc/template/";

    /**
     * 视觉印章图片对象前缀（仅删印章/删人时清理，永久排除定时清扫）
     */
    public static final String PREFIX_SEAL = "doc/seal/";

    /**
     * 大 PDF 上传临时源对象前缀（治理消费后即刻清理，兜底 24h）
     */
    public static final String PREFIX_TMP_INPUT = "doc/tmp-input/";

    /**
     * 试渲染临时产物对象前缀（到期清产物置 cleaned=1，兜底 48h）
     */
    public static final String PREFIX_ARTIFACT_TRIAL = "doc/artifact/trial/";

    /**
     * 常规标准产物对象前缀（到期清产物置 cleaned=1）
     */
    public static final String PREFIX_ARTIFACT_STANDARD = "doc/artifact/standard/";

    /**
     * 永久归档产物对象前缀（严禁传入任何自动清扫接口）
     */
    public static final String PREFIX_ARTIFACT_PERMANENT = "doc/artifact/permanent/";

    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.BASIC_ISO_DATE;

    private DocumentObjectKeySupport() {
    }

    /**
     * 生成文档模板对象存储键：{@code doc/template/{tenantId}/{yyyyMMdd}/{uuid}.{docx|pdf}}。
     *
     * @param tenantId  所属租户主键
     * @param date      日期分区
     * @param extension 真实小写扩展名
     * @return 对象存储键
     */
    public static String templateKey(Long tenantId, LocalDate date, String extension) {
        return buildKey(PREFIX_TEMPLATE, tenantId, date, extension);
    }

    /**
     * 生成视觉印章图片对象存储键：{@code doc/seal/{tenantId}/{yyyyMMdd}/{uuid}.{png|webp}}。
     *
     * @param tenantId  所属租户主键
     * @param date      日期分区
     * @param extension 真实小写扩展名（png / webp）
     * @return 对象存储键
     */
    public static String sealKey(Long tenantId, LocalDate date, String extension) {
        return buildKey(PREFIX_SEAL, tenantId, date, extension);
    }

    /**
     * 生成待治理大 PDF 临时源对象存储键：{@code doc/tmp-input/{tenantId}/{yyyyMMdd}/{uuid}.pdf}。
     *
     * @param tenantId 所属租户主键
     * @param date     日期分区
     * @return 对象存储键
     */
    public static String tmpInputKey(Long tenantId, LocalDate date) {
        return buildKey(PREFIX_TMP_INPUT, tenantId, date, "pdf");
    }

    /**
     * 按保留策略生成文档产物对象存储键：{@code doc/artifact/{trial|standard|permanent}/{tenantId}/{yyyyMMdd}/{uuid}.{ext}}。
     *
     * @param policy    保留策略
     * @param tenantId  所属租户主键
     * @param date      日期分区
     * @param extension 真实小写扩展名
     * @return 对象存储键
     */
    public static String artifactKey(
            DocumentRetentionPolicy policy,
            Long tenantId,
            LocalDate date,
            String extension
    ) {
        String prefix = switch (policy != null ? policy : DocumentRetentionPolicy.STANDARD) {
            case TRIAL_TEMP -> PREFIX_ARTIFACT_TRIAL;
            case STANDARD -> PREFIX_ARTIFACT_STANDARD;
            case PERMANENT -> PREFIX_ARTIFACT_PERMANENT;
        };
        return buildKey(prefix, tenantId, date, extension);
    }

    private static String buildKey(String prefix, Long tenantId, LocalDate date, String extension) {
        long safeTenant = tenantId != null && tenantId >= 0L ? tenantId : SolidConstants.PLATFORM_TENANT_ID;
        LocalDate safeDate = date != null ? date : LocalDate.now();
        String safeExt = normalizeExtension(extension);
        String uuid = UUID.randomUUID().toString().replace("-", "");
        return prefix + safeTenant + "/" + DATE_FORMATTER.format(safeDate) + "/" + uuid + "." + safeExt;
    }

    private static String normalizeExtension(String extension) {
        if (extension == null) {
            throw new IllegalArgumentException("文件扩展名不能为空");
        }
        String clean = extension.trim().toLowerCase(Locale.ROOT);
        if (clean.startsWith(".")) {
            clean = clean.substring(1);
        }
        if (clean.isEmpty() || "tmp".equals(clean)) {
            throw new IllegalArgumentException("禁止使用空白或 .tmp 伪扩展名: " + extension);
        }
        return clean;
    }
}
