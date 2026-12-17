package io.github.atengk.solid.ext.ai.support;

import io.github.atengk.solid.ext.ai.enums.AiKbFileFormat;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/**
 * 知识库对象存储前缀物理隔离工具（严格区分 24h 孤儿清扫暂存前缀与永久归档前缀，严禁使用 {@code .tmp} 伪扩展名）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public final class AiKbObjectKeySupport {

    /**
     * 三模上传暂存对象键前缀（纳入 {@code B67} 24 小时孤儿清扫）
     */
    public static final String TMP_PREFIX = "ext-ai/tmp/";

    /**
     * 知识库正式归档源文件对象键前缀（永久排除于定时孤儿清扫）
     */
    public static final String KB_PREFIX = "ext-ai/kb/";

    private static final DateTimeFormatter YYYY_MM = DateTimeFormatter.ofPattern("yyyyMM");
    private static final ZoneId DEFAULT_ZONE = ZoneId.of("Asia/Shanghai");

    private AiKbObjectKeySupport() {
    }

    /**
     * 签发三模上传暂存对象键：{@code ext-ai/tmp/{tenantId}/{yyyyMM}/{uuid}.{pdf|docx|xlsx|txt|md}}。
     *
     * @param tenantId 工作租户主键
     * @param format   白名单文档格式
     * @return 暂存对象键
     */
    public static String buildTmpObjectKey(Long tenantId, AiKbFileFormat format) {
        return buildTmpObjectKey(tenantId, format, LocalDate.now(DEFAULT_ZONE));
    }

    /**
     * 签发指定日期分区的三模上传暂存对象键。
     *
     * @param tenantId 工作租户主键
     * @param format   白名单文档格式
     * @param date     分区日期
     * @return 暂存对象键
     */
    public static String buildTmpObjectKey(Long tenantId, AiKbFileFormat format, LocalDate date) {
        long safeTenant = tenantId != null && tenantId >= 0L ? tenantId : 0L;
        AiKbFileFormat safeFormat = format != null ? format : AiKbFileFormat.TXT;
        String month = (date != null ? date : LocalDate.now(DEFAULT_ZONE)).format(YYYY_MM);
        String uuid = UUID.randomUUID().toString().replace("-", "");
        return TMP_PREFIX + safeTenant + "/" + month + "/" + uuid + "." + safeFormat.getExtension();
    }

    /**
     * 签发知识库正式归档源文件对象键：{@code ext-ai/kb/{tenantId}/{kbId}/{uuid}.{pdf|docx|xlsx|txt|md}}。
     *
     * @param tenantId 工作租户主键
     * @param kbId     知识库主键
     * @param format   白名单文档格式
     * @return 正式归档对象键
     */
    public static String buildFormalObjectKey(Long tenantId, Long kbId, AiKbFileFormat format) {
        long safeTenant = tenantId != null && tenantId >= 0L ? tenantId : 0L;
        long safeKbId = kbId != null && kbId > 0L ? kbId : 0L;
        AiKbFileFormat safeFormat = format != null ? format : AiKbFileFormat.TXT;
        String uuid = UUID.randomUUID().toString().replace("-", "");
        return KB_PREFIX + safeTenant + "/" + safeKbId + "/" + uuid + "." + safeFormat.getExtension();
    }

    /**
     * 构建知识库维度存储目录前缀（删除整个知识库时批量回收源文件）。
     *
     * @param tenantId 工作租户主键
     * @param kbId     知识库主键
     * @return 正式目录前缀
     */
    public static String buildKbPrefix(Long tenantId, Long kbId) {
        long safeTenant = tenantId != null && tenantId >= 0L ? tenantId : 0L;
        long safeKbId = kbId != null && kbId > 0L ? kbId : 0L;
        return KB_PREFIX + safeTenant + "/" + safeKbId + "/";
    }
}
