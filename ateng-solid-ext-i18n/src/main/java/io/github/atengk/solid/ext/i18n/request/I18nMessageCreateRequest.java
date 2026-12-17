package io.github.atengk.solid.ext.i18n.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 新增多语言词条请求载荷。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class I18nMessageCreateRequest {

    /**
     * 语种标签（如 {@code en-US}）
     */
    @NotBlank(message = "语种编码不能为空")
    @Size(max = 32, message = "语种编码长度不能超过 32 个字符")
    private String localeCode;

    /**
     * 词条分类（UI / ERROR / MENU / DICT / ENUM）
     */
    @NotBlank(message = "词条分类不能为空")
    @Size(max = 16, message = "词条分类长度不能超过 16 个字符")
    private String category;

    /**
     * 词条键名（最长 191，需满足分类命名空间前缀与防原型污染规则）
     */
    @NotBlank(message = "词条键名不能为空")
    @Size(max = 191, message = "词条键名长度不能超过 191 个字符")
    private String messageKey;

    /**
     * 译文内容（最大 4000 字符）
     */
    @NotBlank(message = "译文内容不能为空")
    @Size(max = 4000, message = "译文内容长度不能超过 4000 个字符")
    private String messageValue;

    /**
     * 启停状态（0=启用，1=停用，缺省 0）
     */
    @Min(value = 0, message = "状态仅允许 0（启用）或 1（停用）")
    @Max(value = 1, message = "状态仅允许 0（启用）或 1（停用）")
    private Integer status = 0;

    /**
     * 备注
     */
    @Size(max = 255, message = "备注长度不能超过 255 个字符")
    private String remark;
}
