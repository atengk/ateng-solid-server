package io.github.atengk.solid.ext.i18n.request;

import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * Excel 词条导出与待补译缺失模板下载筛选请求参数。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class I18nMessageExportQuery {

    /**
     * 目标导出语种标签（为空时取平台默认语种）
     */
    @Size(max = 32, message = "目标语种标签长度不能超过 32 个字符")
    private String targetLocale;

    /**
     * 基准对照语种标签（为空时取平台默认语种）
     */
    @Size(max = 32, message = "基准语种标签长度不能超过 32 个字符")
    private String baseLocale;

    /**
     * 词条分类筛选
     */
    @Size(max = 16, message = "分类标识长度不能超过 16 个字符")
    private String category;

    /**
     * 关键词筛选
     */
    @Size(max = 191, message = "检索关键词长度不能超过 191 个字符")
    private String keyword;

    /**
     * 来源筛选（PLATFORM / OVERRIDE / TENANT_ONLY）
     */
    @Size(max = 32, message = "来源标识长度不能超过 32 个字符")
    private String source;

    /**
     * 导出模式（{@code ALL} 全量 | {@code MISSING_TEMPLATE} 缺失待补译模板）
     */
    @Size(max = 32, message = "导出模式长度不能超过 32 个字符")
    private String mode = "ALL";
}
