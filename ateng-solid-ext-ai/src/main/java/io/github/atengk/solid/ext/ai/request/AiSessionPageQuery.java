package io.github.atengk.solid.ext.ai.request;

import io.github.atengk.boot.core.model.PageQuery;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;

/**
 * 强隐私个人对话会话分页查询参数。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class AiSessionPageQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 按助手筛选（可空）
     */
    private Long assistantId;

    /**
     * 标题关键字模糊筛选
     */
    private String title;
}
