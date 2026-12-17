package io.github.atengk.solid.ext.i18n.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 新增平台全局语种请求载荷。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class I18nLanguageCreateRequest {

    /**
     * 语种标签（写入前经 BCP-47 严格归一化，创建后不可修改）
     */
    @NotBlank(message = "语种标签不能为空")
    @Size(max = 32, message = "语种标签长度不能超过 32 个字符")
    private String localeCode;

    /**
     * 母语展示名称
     */
    @NotBlank(message = "母语展示名称不能为空")
    @Size(max = 64, message = "母语展示名称长度不能超过 64 个字符")
    private String displayName;

    /**
     * 英文辅助名称
     */
    @Size(max = 64, message = "英文辅助名称长度不能超过 64 个字符")
    private String englishName;

    /**
     * 是否设为系统默认语种（默认否）
     */
    private Boolean isDefault = Boolean.FALSE;

    /**
     * 排序号（升序，默认 0）
     */
    @Min(value = 0, message = "排序号不能为负数")
    @Max(value = 99999, message = "排序号不能超过 99999")
    private Integer sort = 0;

    /**
     * 启停状态（0=启用，1=停用；缺省 0）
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
