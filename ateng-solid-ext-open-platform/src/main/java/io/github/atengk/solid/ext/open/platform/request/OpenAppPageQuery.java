package io.github.atengk.solid.ext.open.platform.request;

import io.github.atengk.boot.core.model.PageQuery;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;

/**
 * 开放平台应用分页检索查询参数。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class OpenAppPageQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 应用名称关键字（模糊匹配）
     */
    @Size(max = 120, message = "应用名称关键字长度不能超过 120 个字符")
    private String appName;

    /**
     * 应用 AppKey 关键字（模糊匹配）
     */
    @Size(max = 64, message = "AppKey 关键字长度不能超过 64 个字符")
    private String appKey;

    /**
     * 应用启停状态筛选（0 正常，1 停用）
     */
    private Integer status;
}
