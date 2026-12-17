package io.github.atengk.solid.ext.ai.request;

import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 单条知识切片在线微调请求体（支持编辑正文并自动重算向量，或开关启用态）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class AiKbChunkUpdateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 更新后的切片正文（可为空；非空时触发重算向量与索引刷新）
     */
    @Size(max = 20000, message = "单条切片正文长度不能超过 20,000 个字符")
    private String content;

    /**
     * 切片是否参与召回检索（可选）
     */
    private Boolean enabled;
}
