package io.github.atengk.solid.ext.document.request;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 文档记录本机打印防重审计回执请求体。
 * <p>
 * 参数范围（{@code copies ∈ [1, 99]}，{@code printerName <= 128}）由服务层统一校验并在非法时返回
 * 业务错误码 {@code 124025}（{@code DOC_PRINT_AUDIT_INVALID}）。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
public class DocPrintAuditRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 本次实际提交打印份数（可选，缺省按 {@code 1} 份计，合法范围 {@code 1 ~ 99}）
     */
    private Integer copies;

    /**
     * 可选本机目标打印机名称（最大长度 {@code 128}，仅用于操作审计日志脱敏留痕）
     */
    private String printerName;
}
