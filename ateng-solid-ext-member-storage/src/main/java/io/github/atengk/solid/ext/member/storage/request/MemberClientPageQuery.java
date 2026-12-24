package io.github.atengk.solid.ext.member.storage.request;

import io.github.atengk.boot.core.model.PageQuery;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;

/**
 * 后台终端应用配置分页查询参数。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class MemberClientPageQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 应用名称模糊关键词
     */
    @Size(max = 120, message = "应用名称长度不能超过 120")
    private String clientName;

    /**
     * 外部 AppID 精确或模糊筛选
     */
    @Size(max = 64, message = "AppID 长度不能超过 64")
    private String appId;

    /**
     * 渠道类型精确筛选
     */
    @Size(max = 32, message = "渠道类型长度不能超过 32")
    private String channelType;

    /**
     * 状态筛选（0启用 1停用）
     */
    @Min(value = 0, message = "状态值只能为 0 或 1")
    @Max(value = 1, message = "状态值只能为 0 或 1")
    private Integer status;
}
