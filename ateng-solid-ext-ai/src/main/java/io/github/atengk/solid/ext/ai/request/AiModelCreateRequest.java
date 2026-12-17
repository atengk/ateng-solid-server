package io.github.atengk.solid.ext.ai.request;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.Map;

/**
 * 新建 AI 模型请求体。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class AiModelCreateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 租户内唯一模型编码（创建后不可变）
     */
    @NotBlank(message = "模型编码不能为空")
    @Size(max = 64, message = "模型编码长度不能超过 64")
    private String modelCode;

    /**
     * 模型显示名称
     */
    @NotBlank(message = "模型名称不能为空")
    @Size(max = 120, message = "模型名称长度不能超过 120")
    private String modelName;

    /**
     * 模型类型（CHAT / EMBEDDING / RERANK）
     */
    @NotBlank(message = "模型类型不能为空")
    @Size(max = 32, message = "模型类型长度不能超过 32")
    private String modelType;

    /**
     * 供应协议标识（OPENAI_COMPATIBLE / DEEPSEEK / DASHSCOPE / OLLAMA / VLLM / MOCK）
     */
    @Size(max = 32, message = "供应协议长度不能超过 32")
    private String providerCode;

    /**
     * 上游服务 API 基址
     */
    @NotBlank(message = "模型服务地址不能为空")
    @Size(max = 255, message = "模型服务地址长度不能超过 255")
    private String baseUrl;

    /**
     * 上游实际模型标识名
     */
    @NotBlank(message = "模型标识不能为空")
    @Size(max = 128, message = "模型标识长度不能超过 128")
    private String modelIdentifier;

    /**
     * 模型访问密钥（明文写入后立即加密落库，响应永不回传）
     */
    @NotBlank(message = "模型访问密钥不能为空")
    @Size(max = 512, message = "模型访问密钥长度不能超过 512")
    private String apiKey;

    /**
     * 附加请求头键值对（明文写入后立即加密落库）
     */
    private Map<String, String> customHeaders;

    /**
     * 向量维度（EMBEDDING 模型必填）
     */
    @Min(value = 1, message = "向量维度必须为正整数")
    @Max(value = 16384, message = "向量维度不能超过 16384")
    private Integer embeddingDimension;

    /**
     * 重排协议（RERANK 模型：AUTO / OPENAI_COMPATIBLE / DASHSCOPE）
     */
    @Size(max = 32, message = "重排协议长度不能超过 32")
    private String rerankProtocol;

    /**
     * 上下文窗口参考上限
     */
    @Min(value = 256, message = "上下文窗口至少为 256")
    @Max(value = 2_000_000, message = "上下文窗口不能超过 2000000")
    private Integer maxContextTokens;

    /**
     * 是否支持思考链输出
     */
    private Boolean supportsReasoning;

    /**
     * 输入百万 Token 参考单价
     */
    @DecimalMin(value = "0.0", message = "输入单价不能为负数")
    private BigDecimal inputPricePerMillion;

    /**
     * 输出百万 Token 参考单价
     */
    @DecimalMin(value = "0.0", message = "输出单价不能为负数")
    private BigDecimal outputPricePerMillion;

    /**
     * 调用超时秒数
     */
    @Min(value = 1, message = "超时秒数至少为 1 秒")
    @Max(value = 600, message = "超时秒数不能超过 600 秒")
    private Integer timeoutSeconds;

    /**
     * 是否平台只读共享（仅平台零租户非观察态可设为 true）
     */
    private Boolean platformShared;

    /**
     * 状态（0 启用，1 停用）
     */
    @Min(value = 0, message = "状态值只能为 0 或 1")
    @Max(value = 1, message = "状态值只能为 0 或 1")
    private Integer status;

    /**
     * 布尔启用状态（可选，未传 status 时生效）
     */
    private Boolean enabled;

    /**
     * 备注说明
     */
    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
}
