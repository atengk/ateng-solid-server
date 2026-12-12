package io.github.atengk.solid.ext.open.platform.request;

import io.github.atengk.boot.core.model.PageQuery;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.format.annotation.DateTimeFormat;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * 入站开放 API 调用审计日志分页查询请求。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class OpenCallLogPageQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 开放应用主键筛选
     */
    private Long appId;

    /**
     * 应用 AppKey 关键字（模糊匹配）
     */
    @Size(max = 64, message = "AppKey 关键字长度不能超过 64 个字符")
    private String appKey;

    /**
     * HTTP 方法筛选（GET / POST 等）
     */
    @Size(max = 16, message = "HTTP 方法长度不能超过 16 个字符")
    private String httpMethod;

    /**
     * HTTP 状态码筛选
     */
    private Integer httpStatus;

    /**
     * 业务结果/错误码筛选
     */
    private Integer bizCode;

    /**
     * 调用起始时间（含）
     */
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime beginTime;

    /**
     * 调用截止时间（含）
     */
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime endTime;
}
