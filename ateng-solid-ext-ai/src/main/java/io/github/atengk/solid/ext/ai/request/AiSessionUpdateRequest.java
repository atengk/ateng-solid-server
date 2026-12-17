package io.github.atengk.solid.ext.ai.request;

import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 更新本人对话会话请求体（重命名、置顶、临时切换会话模型）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class AiSessionUpdateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 新会话标题
     */
    @Size(max = 120, message = "会话标题不能超过 120 个字符")
    private String title;

    /**
     * 是否置顶
     */
    private Boolean pinned;

    /**
     * 临时覆盖对话模型主键
     */
    private Long overrideModelId;

    /**
     * 是否清空模型覆盖并恢复绑定助手默认模型
     */
    private Boolean clearOverrideModel;
}
