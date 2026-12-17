package io.github.atengk.solid.ext.i18n.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 修改平台全局语种基础信息请求载荷（{@code localeCode} 创建后不可修改）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class I18nLanguageUpdateRequest {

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
     * 排序号（升序）
     */
    @Min(value = 0, message = "排序号不能为负数")
    @Max(value = 99999, message = "排序号不能超过 99999")
    private Integer sort = 0;

    /**
     * 备注
     */
    @Size(max = 255, message = "备注长度不能超过 255 个字符")
    private String remark;
}
