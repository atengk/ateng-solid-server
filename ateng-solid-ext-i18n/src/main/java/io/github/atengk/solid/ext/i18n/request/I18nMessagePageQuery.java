package io.github.atengk.solid.ext.i18n.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 多语言词条双视角合并分页查询请求参数。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class I18nMessagePageQuery {

    /**
     * 当前页码（从 1 开始）
     */
    @Min(value = 1, message = "页码不能小于 1")
    private Integer current = 1;

    /**
     * 每页条数（最大 500）
     */
    @Min(value = 1, message = "每页条数不能小于 1")
    @Max(value = 500, message = "每页条数不能超过 500")
    private Integer size = 20;

    /**
     * 目标编辑语种标签（为空时取平台默认语种）
     */
    @Size(max = 32, message = "目标语种标签长度不能超过 32 个字符")
    private String targetLocale;

    /**
     * 基准对照语种标签（为空时取平台默认语种）
     */
    @Size(max = 32, message = "基准语种标签长度不能超过 32 个字符")
    private String baseLocale;

    /**
     * 词条分类筛选（UI / ERROR / MENU / DICT / ENUM）
     */
    @Size(max = 16, message = "分类标识长度不能超过 16 个字符")
    private String category;

    /**
     * 键名、基准原文、平台译文或租户译文模糊关键词
     */
    @Size(max = 191, message = "检索关键词长度不能超过 191 个字符")
    private String keyword;

    /**
     * 来源过滤（PLATFORM / OVERRIDE / TENANT_ONLY）
     */
    @Size(max = 32, message = "来源标识长度不能超过 32 个字符")
    private String source;

    /**
     * 是否仅查看目标语种缺失或空白译文项
     */
    private Boolean missingOnly = Boolean.FALSE;

    /**
     * 启停状态过滤（0=启用，1=停用）
     */
    @Min(value = 0, message = "状态仅允许 0 或 1")
    @Max(value = 1, message = "状态仅允许 0 或 1")
    private Integer status;
}
