package io.github.atengk.solid.ext.ai.vo;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * AI 模型轻量下拉选项视图（含维度与参考单价，零凭据）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AiModelOptionVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private String modelCode;
    private String modelName;
    private String modelType;
    private String providerCode;
    private Integer embeddingDimension;
    private Boolean supportsReasoning;
    private BigDecimal inputPricePerMillion;
    private BigDecimal outputPricePerMillion;
    private Boolean platformShared;

    @JsonProperty("isShared")
    private Boolean shared;
}
