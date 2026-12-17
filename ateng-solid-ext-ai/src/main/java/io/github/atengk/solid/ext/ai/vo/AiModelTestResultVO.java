package io.github.atengk.solid.ext.ai.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 已保存模型连通性探活结果视图。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AiModelTestResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long modelId;
    private String modelCode;
    private String modelType;
    private Boolean reachable;
    private Long latencyMs;
    private Integer detectedDimension;
    private String message;
}
