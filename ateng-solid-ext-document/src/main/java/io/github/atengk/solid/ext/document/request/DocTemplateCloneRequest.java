package io.github.atengk.solid.ext.document.request;

import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 克隆文档模板至当前工作租户请求参数。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class DocTemplateCloneRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 目标新模板编码（为空时默认沿用源模板编码，若冲突提示修改）
     */
    @Size(max = 64, message = "模板编码长度不能超过 64")
    private String templateCode;

    /**
     * 目标新模板显示名称（为空时默认追加副本后缀）
     */
    @Size(max = 120, message = "模板名称长度不能超过 120")
    private String templateName;

    /**
     * 目标业务分类标签（为空时继承源模板分类）
     */
    @Size(max = 64, message = "业务分类长度不能超过 64")
    private String category;
}
