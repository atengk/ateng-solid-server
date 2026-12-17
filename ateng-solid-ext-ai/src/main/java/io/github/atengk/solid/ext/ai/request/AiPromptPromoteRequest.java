package io.github.atengk.solid.ext.ai.request;

import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 提示词版本发版切流或历史版本回滚请求体。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class AiPromptPromoteRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 目标生命周期标签（PROD / CANARY，默认 PROD）
     */
    @Size(max = 16, message = "目标标签长度不能超过 16")
    private String targetLabel;

    /**
     * 发布或回滚说明
     */
    @Size(max = 500, message = "说明长度不能超过 500")
    private String remark;
}
