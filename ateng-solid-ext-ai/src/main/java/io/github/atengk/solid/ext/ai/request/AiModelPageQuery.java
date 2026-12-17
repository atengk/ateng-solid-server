package io.github.atengk.solid.ext.ai.request;

import io.github.atengk.boot.core.model.PageQuery;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;

/**
 * AI 模型分页查询参数。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class AiModelPageQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 模型编码模糊关键字
     */
    @Size(max = 64, message = "模型编码长度不能超过 64")
    private String modelCode;

    /**
     * 模型名称模糊关键字
     */
    @Size(max = 120, message = "模型名称长度不能超过 120")
    private String modelName;

    /**
     * 模型类型精确筛选（CHAT / EMBEDDING / RERANK）
     */
    @Size(max = 32, message = "模型类型长度不能超过 32")
    private String modelType;

    /**
     * 上游供应协议精确筛选
     */
    @Size(max = 32, message = "供应协议长度不能超过 32")
    private String providerCode;

    /**
     * 状态筛选（0 启用，1 停用）
     */
    @Min(value = 0, message = "状态值只能为 0 或 1")
    @Max(value = 1, message = "状态值只能为 0 或 1")
    private Integer status;

    /**
     * 来源范围筛选（ALL 全部，TENANT 仅本租户，PLATFORM_SHARED 仅平台共享）
     */
    @Size(max = 32, message = "来源范围长度不能超过 32")
    private String sourceScope;
}
