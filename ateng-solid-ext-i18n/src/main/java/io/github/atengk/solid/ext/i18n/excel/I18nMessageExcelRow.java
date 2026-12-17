package io.github.atengk.solid.ext.i18n.excel;

import io.github.atengk.boot.excel.annotation.ExcelDropdown;
import io.github.atengk.boot.excel.annotation.ExcelPrompt;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.apache.fesod.sheet.annotation.ExcelProperty;
import org.apache.fesod.sheet.annotation.write.style.ColumnWidth;

/**
 * 动态多语言词条双向 Excel 导入导出行映射模型（共 7 列，兼容全量导出与缺失待补译模板导出）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class I18nMessageExcelRow {

    /**
     * 语种编码（如 zh-CN、en-US；上传时为空则回退表单指定语种）
     */
    @ExcelProperty("语种编码")
    @ExcelPrompt(title = "必填/选填", value = "标准 BCP-47 语种编码，如 zh-CN、en-US；留空时采用请求参数指定语种")
    @ColumnWidth(16)
    private String localeCode;

    /**
     * 词条分类（UI / ERROR / MENU / DICT / ENUM）
     */
    @ExcelProperty("分类")
    @ExcelPrompt(title = "必填", value = "固定 5 类：UI / ERROR / MENU / DICT / ENUM；须与键名前缀严格匹配")
    @ExcelDropdown(value = {"UI", "ERROR", "MENU", "DICT", "ENUM"})
    @ColumnWidth(14)
    private String category;

    /**
     * 扁平唯一词条键名
     */
    @ExcelProperty("词条键名")
    @ExcelPrompt(title = "必填", value = "长度不超过 191；禁止含 __proto__/constructor/prototype 等高危段")
    @ColumnWidth(38)
    private String messageKey;

    /**
     * 基准语种对照原文（导出预填，仅作翻译参考，导入时忽略）
     */
    @ExcelProperty("基准原文")
    @ExcelPrompt(title = "参考列", value = "基准语种原文参考，导入时自动忽略本列")
    @ColumnWidth(36)
    private String baselineValue;

    /**
     * 目标语种译文内容（缺失模板中留空待译文员补填；导入时必填）
     */
    @ExcelProperty("译文内容")
    @ExcelPrompt(title = "必填", value = "目标语种译文内容，非空白且长度不超过 4000 字符")
    @ColumnWidth(42)
    private String messageValue;

    /**
     * 启停状态（正常 / 停用）
     */
    @ExcelProperty("状态")
    @ExcelPrompt(title = "选填", value = "正常 / 停用（留空默认：正常）")
    @ExcelDropdown(value = {"正常", "停用"})
    @ColumnWidth(12)
    private String statusLabel;

    /**
     * 备注
     */
    @ExcelProperty("备注")
    @ExcelPrompt(title = "选填", value = "不超过 255 个字符")
    @ColumnWidth(26)
    private String remark;
}
