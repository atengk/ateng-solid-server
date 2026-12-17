package io.github.atengk.solid.ext.ai.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.annotation.FieldEncrypt;
import io.github.atengk.boot.mybatisplus.entity.BaseFullEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import io.github.atengk.boot.mybatisplus.handler.StrictEncryptTypeHandler;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.math.BigDecimal;

/**
 * AI 模型加密托管实体（映射 {@code ext_ai_model}，主密钥与附加请求头启用严格解密报错加密）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true, exclude = {"apiKeyEncrypted", "customHeadersEncrypted"})
@TableName(value = "ext_ai_model", autoResultMap = true)
public class ExtAiModel extends BaseFullEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键（0 表示平台默认租户）
     */
    private Long tenantId;

    /**
     * 租户内唯一模型编码（创建后不可变）
     */
    private String modelCode;

    /**
     * 模型显示名称
     */
    private String modelName;

    /**
     * 模型类型（CHAT / EMBEDDING / RERANK，创建后不可变）
     */
    private String modelType;

    /**
     * 上游供应协议标识
     */
    private String providerCode;

    /**
     * 模型服务基址（保存与运行期均执行 SSRF 校验）
     */
    private String baseUrl;

    /**
     * 上游实际模型标识名
     */
    private String modelIdentifier;

    /**
     * 加密存储的 API Key
     */
    @FieldEncrypt(failOnDecryptError = true)
    @TableField(typeHandler = StrictEncryptTypeHandler.class, updateStrategy = FieldStrategy.ALWAYS)
    private String apiKeyEncrypted;

    /**
     * 不可逆脱敏密钥快照（列表/详情仅出此字段）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String apiKeyMasked;

    /**
     * 加密存储的附加请求头 JSON（StrictEncrypt）
     */
    @FieldEncrypt(failOnDecryptError = true)
    @TableField(typeHandler = StrictEncryptTypeHandler.class, updateStrategy = FieldStrategy.ALWAYS)
    private String customHeadersEncrypted;

    /**
     * 向量维度（EMBEDDING 类型必填）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer embeddingDimension;

    /**
     * 重排协议（RERANK 类型：AUTO / OPENAI_COMPATIBLE / DASHSCOPE）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String rerankProtocol;

    /**
     * 上下文窗口参考上限
     */
    private Integer maxContextTokens;

    /**
     * 是否支持思考链输出（0 否，1 是）
     */
    private Integer supportsReasoning;

    /**
     * 输入百万 Token 参考单价
     */
    private BigDecimal inputPricePerMillion;

    /**
     * 输出百万 Token 参考单价
     */
    private BigDecimal outputPricePerMillion;

    /**
     * 调用超时秒数
     */
    private Integer timeoutSeconds;

    /**
     * 是否平台只读共享（0 否，1 是；仅平台零租户非观察态可设）
     */
    private Integer platformShared;

    /**
     * 状态（0 启用，1 停用）
     */
    private Integer status;

    /**
     * 备注说明
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String remark;
}
