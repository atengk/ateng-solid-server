package io.github.atengk.solid.ext.open.platform.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;
import java.util.Map;

/**
 * 新增出站 Webhook 订阅端点请求。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
public class OpenWebhookCreateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 可选弱关联开放应用主键（允许为空作为独立订阅）
     */
    private Long appId;

    /**
     * 订阅端点名称
     */
    @NotBlank(message = "订阅名称不能为空")
    @Size(max = 120, message = "订阅名称长度不能超过 120 个字符")
    private String webhookName;

    /**
     * 出站回调目标 URL（生产环境强制 HTTPS 且禁止内网/保留地址）
     */
    @NotBlank(message = "目标回调 URL 不能为空")
    @Size(max = 512, message = "目标回调 URL 长度不能超过 512 个字符")
    private String targetUrl;

    /**
     * 订阅的事件类型编码列表
     */
    @NotEmpty(message = "至少需要订阅一个事件类型")
    private List<String> subscribedEvents;

    /**
     * 可选自定义非保留出站请求头键值对
     */
    private Map<String, String> customHeaders;

    /**
     * 单次读取超时毫秒数（范围 1000 ~ 30000，空值默认 5000）
     */
    @Min(value = 1000, message = "读取超时不能小于 1000 毫秒")
    @Max(value = 30000, message = "读取超时不能超过 30000 毫秒")
    private Integer timeoutMs;

    /**
     * 最大自动退避重试次数（范围 0 ~ 5，空值回落全局默认）
     */
    @Min(value = 0, message = "最大重试次数不能小于 0")
    @Max(value = 5, message = "最大重试次数不能超过 5")
    private Integer maxRetries;

    /**
     * 备注说明
     */
    @Size(max = 500, message = "备注长度不能超过 500 个字符")
    private String remark;
}
