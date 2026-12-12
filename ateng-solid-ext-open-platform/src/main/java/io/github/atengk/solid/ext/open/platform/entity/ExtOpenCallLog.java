package io.github.atengk.solid.ext.open.platform.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseIdEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * 开放平台入站 API 调用审计日志持久层实体，映射 {@code ext_open_call_log} 表并受行级多租户隔离保护。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_open_call_log")
public class ExtOpenCallLog extends BaseIdEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 归属租户主键
     */
    private Long tenantId;

    /**
     * 命中应用主键（未知 AppKey 开启记录时为 {@code 0L}）
     */
    private Long appId;

    /**
     * 请求携带 {@code AppKey}
     */
    private String appKey;

    /**
     * HTTP 请求方法
     */
    private String httpMethod;

    /**
     * 请求 URI 路径
     */
    private String requestPath;

    /**
     * 客户端真实来源 IP
     */
    private String clientIp;

    /**
     * HTTP 响应状态码
     */
    private Integer httpStatus;

    /**
     * 业务状态/错误码（200 或 116xxx 等）
     */
    private Integer bizCode;

    /**
     * 截断失败原因摘要（严禁包含签名串与正文明文）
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
