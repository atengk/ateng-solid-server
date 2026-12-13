package io.github.atengk.solid.ext.message.request;

import io.github.atengk.boot.core.model.PageQuery;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;

/**
 * 消息渠道分页查询请求参数。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class MessageChannelPageQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 渠道名称模糊检索关键字
     */
    @Size(max = 120, message = "渠道名称长度不能超过 120")
    private String channelName;

    /**
     * 渠道编码模糊检索关键字
     */
    @Size(max = 64, message = "渠道编码长度不能超过 64")
    private String channelCode;

    /**
     * 通道类型精确筛选
     */
    @Size(max = 32, message = "通道类型长度不能超过 32")
    private String channelType;

    /**
     * 状态筛选（0 正常，1 停用）
     */
    @Min(value = 0, message = "状态值只能为 0 或 1")
    @Max(value = 1, message = "状态值只能为 0 或 1")
    private Integer status;
}
