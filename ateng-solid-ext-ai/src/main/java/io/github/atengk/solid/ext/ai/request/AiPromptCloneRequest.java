package io.github.atengk.solid.ext.ai.request;

import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 从平台共享提示词一键克隆至本租户请求体。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class AiPromptCloneRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 克隆后在本租户落地的提示词编码（留空则沿用源编码）
     */
    @Size(max = 64, message = "目标提示词编码长度不能超过 64")
    private String targetPromptCode;

    /**
     * 克隆后在本租户落地的展示名称（留空则沿用源名称）
     */
    @Size(max = 120, message = "目标提示词名称长度不能超过 120")
    private String targetPromptName;

    /**
     * 克隆后初始版本标签（DRAFT / PROD，默认 DRAFT）
     */
    @Size(max = 16, message = "目标标签长度不能超过 16")
    private String targetLabel;
}
