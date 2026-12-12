package io.github.atengk.solid.ext.open.platform.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 切换出站 Webhook 订阅端点启停状态请求。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
public class OpenWebhookStatusRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 目标运行状态（仅支持 {@code ACTIVE} 或 {@code DISABLED}）
     */
    @NotBlank(message = "目标状态不能为空")
    @Size(max = 32, message = "目标状态编码长度不能超过 32 个字符")
    private String status;
}
