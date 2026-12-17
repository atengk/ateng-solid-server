package io.github.atengk.solid.ext.ai.vo;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * AI 模型详情视图（严格仅返脱敏掩码 {@code apiKeyMasked} 与 {@code customHeaderKeys}，绝不回传明文凭据）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AiModelDetailVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private Long tenantId;
    private String modelCode;
    private String modelName;
    private String modelType;
    private String providerCode;
    private String baseUrl;
    private String modelIdentifier;
    private String apiKeyMasked;
    private Boolean hasApiKey;
    private List<String> customHeaderKeys;
    private Integer embeddingDimension;
    private String rerankProtocol;
    private Integer maxContextTokens;
    private Boolean supportsReasoning;
    private BigDecimal inputPricePerMillion;
    private BigDecimal outputPricePerMillion;
    private Integer timeoutSeconds;
    private Boolean platformShared;

    @JsonProperty("isShared")
    private Boolean shared;

    private Boolean canManage;
    private Integer status;
    private Boolean enabled;
    private String remark;
    private Integer version;
    private String createBy;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
