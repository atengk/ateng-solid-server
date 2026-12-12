package io.github.atengk.solid.ext.open.platform.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 开放平台入站 API 调用审计日志只读视图（绝不包含请求正文与签名串）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OpenCallLogVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 日志主键
     */
    private Long id;

    /**
     * 归属租户主键
     */
    private Long tenantId;

    /**
     * 开放应用主键
     */
    private Long appId;

    /**
     * 请求携带 {@code AppKey}
     */
    private String appKey;

    /**
     * HTTP 方法
     */
    private String httpMethod;

    /**
     * 请求路径
     */
    private String requestPath;

    /**
     * 客户端来源 IP
     */
    private String clientIp;

    /**
     * HTTP 响应状态码
     */
    private Integer httpStatus;

    /**
     * 业务状态/错误码
     */
    private Integer bizCode;

    /**
     * 截断失败原因摘要
     */
    private String errorMsg;

    /**
     * 服务端处理耗时（毫秒）
     */
    private Long durationMs;

    /**
     * 链路追踪 ID
     */
    private String traceId;

    /**
     * 调用发生时间
     */
    private LocalDateTime createTime;
}
