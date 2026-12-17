package io.github.atengk.solid.ext.document.request;

import io.github.atengk.boot.core.model.PageQuery;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;

/**
 * 双域视觉印章分页查询参数。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class DocSealPageQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 印章编码模糊关键字
     */
    @Size(max = 64, message = "印章编码长度不能超过 64")
    private String sealCode;

    /**
     * 印章名称模糊关键字
     */
    @Size(max = 120, message = "印章名称长度不能超过 120")
    private String sealName;

    /**
     * 印章作用域筛选（TENANT_PUBLIC / PERSONAL）
     */
    @Size(max = 32, message = "印章作用域长度不能超过 32")
    private String sealScope;

    /**
     * 状态筛选（0 启用，1 停用）
     */
    @Min(value = 0, message = "状态值只能为 0 或 1")
    @Max(value = 1, message = "状态值只能为 0 或 1")
    private Integer status;
}
