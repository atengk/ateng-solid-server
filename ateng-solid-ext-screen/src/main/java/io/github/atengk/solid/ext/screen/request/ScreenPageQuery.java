package io.github.atengk.solid.ext.screen.request;

import io.github.atengk.boot.core.model.PageQuery;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;

/**
 * 实时数据大屏分页筛选请求模型。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class ScreenPageQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 大屏名称模糊匹配关键字
     */
    @Size(max = 120, message = "大屏名称筛选长度不能超过 120")
    private String screenName;

    /**
     * 大屏编码模糊匹配关键字
     */
    @Size(max = 64, message = "大屏编码筛选长度不能超过 64")
    private String screenCode;

    /**
     * 生命周期状态筛选（DRAFT / PUBLISHED / OFFLINE）
     */
    @Size(max = 32, message = "状态值长度不能超过 32")
    private String status;
}
