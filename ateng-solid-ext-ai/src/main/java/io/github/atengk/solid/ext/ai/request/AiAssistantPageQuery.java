package io.github.atengk.solid.ext.ai.request;

import io.github.atengk.boot.core.model.PageQuery;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;

/**
 * 企业 AI 助手分页查询参数。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class AiAssistantPageQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 助手编码关键字（模糊筛选）
     */
    private String assistantCode;

    /**
     * 助手名称关键字（模糊筛选）
     */
    private String assistantName;

    /**
     * 状态筛选（0 启用，1 停用）
     */
    private Integer status;
}
