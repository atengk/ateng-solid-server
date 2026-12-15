package io.github.atengk.solid.common.spi.task;

import java.io.Serial;
import java.io.Serializable;

/**
 * 异步导入单条截断预览错误条目（联系敏感列原始值须由具体处理器在写入前完成掩码）。
 *
 * @param rowNum       1-based Excel 物理行号（全文件级拦截错误可为 {@code null}）
 * @param columnName   出错列名或规则维度
 * @param errorMessage 失败原因摘要
 * @param rawValue     脱敏后的错填原始输入值
 * @author Ateng
 * @since 2026-12-15
 */
public record AsyncTaskPreviewError(
        Integer rowNum,
        String columnName,
        String errorMessage,
        String rawValue
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
}
