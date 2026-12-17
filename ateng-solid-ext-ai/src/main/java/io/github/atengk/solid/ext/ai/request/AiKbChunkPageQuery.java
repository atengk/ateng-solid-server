package io.github.atengk.solid.ext.ai.request;

import io.github.atengk.boot.core.model.PageQuery;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;

/**
 * 知识库文档切片检视分页查询参数。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class AiKbChunkPageQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 切片正文模糊搜索关键字
     */
    private String keyword;

    /**
     * 启用状态精确筛选（1 启用，0 禁用）
     */
    private Integer enabled;
}
