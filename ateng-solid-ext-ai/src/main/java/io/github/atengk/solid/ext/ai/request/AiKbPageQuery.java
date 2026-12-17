package io.github.atengk.solid.ext.ai.request;

import io.github.atengk.boot.core.model.PageQuery;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;

/**
 * 知识库分页检索请求参数。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class AiKbPageQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 知识库编码模糊关键字
     */
    private String kbCode;

    /**
     * 知识库名称模糊关键字
     */
    private String kbName;

    /**
     * 检索模式精确筛选（HYBRID / BM25_ONLY）
     */
    private String retrievalMode;

    /**
     * 重建状态精确筛选（IDLE / REBUILDING / FAILED）
     */
    private String rebuildStatus;

    /**
     * 状态筛选（0 启用，1 停用）
     */
    private Integer status;

    /**
     * 可见范围精确筛选（ALL_TENANT / SPECIFIED_DEPT_ROLE / PRIVATE）
     */
    private String visibilityScope;
}
