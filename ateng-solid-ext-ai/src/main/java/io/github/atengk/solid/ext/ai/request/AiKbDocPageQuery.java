package io.github.atengk.solid.ext.ai.request;

import io.github.atengk.boot.core.model.PageQuery;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;

/**
 * 知识库文档分页查询参数。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class AiKbDocPageQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 文档名称模糊关键字
     */
    private String docName;

    /**
     * 来源类型筛选（FILE / MANUAL_TEXT）
     */
    private String sourceType;

    /**
     * 解析状态筛选（PENDING / INDEXING / READY / FAILED）
     */
    private String parseStatus;
}
