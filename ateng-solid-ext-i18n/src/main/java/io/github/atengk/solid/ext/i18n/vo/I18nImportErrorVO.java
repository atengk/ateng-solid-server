package io.github.atengk.solid.ext.i18n.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 批量 JSON/Excel 词条导入单条校验失败明细视图对象。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class I18nImportErrorVO {

    /**
     * Excel 物理行号（1-based；JSON 导入时为 {@code null}）
     */
    private Integer rowNum;

    /**
     * 出错词条键路径或键名
     */
    private String keyPath;

    /**
     * 出错列名或字段定位
     */
    private String columnName;

    /**
     * 语义化业务错码（如 {@code 125009}/{@code 125010}/{@code 125015}）
     */
    private Integer errorCode;

    /**
     * 可读中文错误说明
     */
    private String errorMessage;

    /**
     * 出错原始值快照
     */
    private String rawValue;
}
