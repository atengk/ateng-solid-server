package io.github.atengk.solid.ext.document.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 模板级本机原生 PDF 直打预设强类型模型（映射 {@code ext_doc_template.print_preset_json}）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DocPrintPresetDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 纸张规格白名单（{@code A4} / {@code A5} / {@code LETTER} / {@code THERMAL_80MM}，默认 {@code A4}）
     */
    private String paperSize;

    /**
     * 打印方向白名单（{@code PORTRAIT} / {@code LANDSCAPE}，默认 {@code PORTRAIT}）
     */
    private String orientation;

    /**
     * 上边距（毫米，取值范围 {@code 0 ~ 100}，默认 {@code 10}）
     */
    private Integer marginTopMm;

    /**
     * 右边距（毫米，取值范围 {@code 0 ~ 100}，默认 {@code 10}）
     */
    private Integer marginRightMm;

    /**
     * 下边距（毫米，取值范围 {@code 0 ~ 100}，默认 {@code 10}）
     */
    private Integer marginBottomMm;

    /**
     * 左边距（毫米，取值范围 {@code 0 ~ 100}，默认 {@code 10}）
     */
    private Integer marginLeftMm;

    /**
     * 默认打印份数（取值范围 {@code 1 ~ 99}，默认 {@code 1}）
     */
    private Integer defaultCopies;

    /**
     * 可选单据打印份数硬上限（取值范围 {@code 1 ~ 10000}，{@code null} 表示不限次数）
     */
    private Integer maxPrintCount;
}
