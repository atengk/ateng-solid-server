package io.github.atengk.solid.ext.document.request;

import io.github.atengk.boot.core.model.PageQuery;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;

/**
 * 文档模板分页查询参数。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class DocTemplatePageQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 模板编码模糊关键字
     */
    @Size(max = 64, message = "模板编码长度不能超过 64")
    private String templateCode;

    /**
     * 模板名称模糊关键字
     */
    @Size(max = 120, message = "模板名称长度不能超过 120")
    private String templateName;

    /**
     * 模板格式类型精确筛选（WORD_DOCX / PDF_FORM）
     */
    @Size(max = 32, message = "模板类型长度不能超过 32")
    private String templateType;

    /**
     * 业务分类标签模糊或精确筛选
     */
    @Size(max = 64, message = "业务分类长度不能超过 64")
    private String category;

    /**
     * 状态筛选（0 启用，1 停用）
     */
    @Min(value = 0, message = "状态值只能为 0 或 1")
    @Max(value = 1, message = "状态值只能为 0 或 1")
    private Integer status;

    /**
     * 来源范围筛选（ALL 全部，TENANT 仅本租户，PLATFORM_SHARED 仅平台共享）
     */
    @Size(max = 32, message = "来源范围长度不能超过 32")
    private String sourceScope;
}
