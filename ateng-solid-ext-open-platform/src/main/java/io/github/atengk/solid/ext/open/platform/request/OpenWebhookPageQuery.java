package io.github.atengk.solid.ext.open.platform.request;

import io.github.atengk.boot.core.model.PageQuery;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;

/**
 * 出站 Webhook 订阅端点分页查询请求。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class OpenWebhookPageQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 订阅名称关键字（模糊匹配）
     */
    @Size(max = 120, message = "订阅名称关键字长度不能超过 120 个字符")
    private String webhookName;

    /**
     * 运行状态筛选（ACTIVE / DISABLED / CIRCUIT_OPEN）
     */
    @Size(max = 32, message = "状态筛选编码长度不能超过 32 个字符")
    private String status;

    /**
     * 可选关联开放应用主键筛选
     */
    private Long appId;
}
