package io.github.atengk.solid.ext.ai.request;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 知识库单库召回命中测试请求体（支持临时下拉指定可见精排模型做对比验证）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class AiKbSearchTestRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 测试检索文本
     */
    @NotBlank(message = "测试查询语句不能为空")
    @Size(max = 2000, message = "测试查询语句长度不能超过 2000 个字符")
    private String query;

    /**
     * 期望返回条数上限（1 ~ 20，默认 5）
     */
    @Min(value = 1, message = "TopK 不能小于 1")
    @Max(value = 20, message = "TopK 不能超过 20")
    private Integer topK;

    /**
     * 最低相关度分数阈值（0.0 ~ 1.0，默认 0.0）
     */
    @DecimalMin(value = "0.0", message = "最低相关度不能小于 0.0")
    @DecimalMax(value = "1.0", message = "最低相关度不能大于 1.0")
    private Double minScore;

    /**
     * 可选临时指定当前租户可见且启用的 RERANK 模型主键进行精排效果对比
     */
    private Long rerankModelId;

    /**
     * 重排后保留 TopN（可选，默认同 topK）
     */
    @Min(value = 1, message = "重排 TopN 不能小于 1")
    @Max(value = 20, message = "重排 TopN 不能超过 20")
    private Integer rerankTopN;
}
