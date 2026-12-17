package io.github.atengk.solid.ext.i18n.request;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * JSON 语言包导入请求体（支持直接传递嵌套/平铺 JSON 对象 {@code payload} 或 {@code rawJson} 字符串）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class I18nJsonImportRequest {

    /**
     * 目标语种标签
     */
    @NotBlank(message = "目标语种编码不能为空")
    @Size(max = 32, message = "目标语种编码长度不能超过 32 个字符")
    private String localeCode;

    /**
     * 词条分类（默认 {@code UI}）
     */
    @Size(max = 16, message = "词条分类长度不能超过 16 个字符")
    private String category = "UI";

    /**
     * 冲突处理策略（{@code OVERWRITE} / {@code SKIP}，默认 {@code OVERWRITE}）
     */
    @Size(max = 16, message = "冲突策略长度不能超过 16 个字符")
    private String conflictStrategy = "OVERWRITE";

    /**
     * JSON 词条对象节点（平铺或嵌套对象）
     */
    private JsonNode payload;

    /**
     * 可选原始 JSON 字符串载荷
     */
    private String rawJson;
}
