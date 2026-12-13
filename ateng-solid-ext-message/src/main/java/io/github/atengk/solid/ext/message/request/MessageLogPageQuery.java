package io.github.atengk.solid.ext.message.request;

import io.github.atengk.boot.core.model.PageQuery;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.format.annotation.DateTimeFormat;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * 消息发送台账分页查询请求参数。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class MessageLogPageQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 发送批次号模糊或精确匹配
     */
    @Size(max = 64, message = "批次号长度不能超过 64")
    private String batchId;

    /**
     * 通道类型精确筛选
     */
    @Size(max = 32, message = "通道类型长度不能超过 32")
    private String channelType;

    /**
     * 渠道编码模糊筛选
     */
    @Size(max = 64, message = "渠道编码长度不能超过 64")
    private String channelCode;

    /**
     * 模板编码模糊筛选
     */
    @Size(max = 64, message = "模板编码长度不能超过 64")
    private String templateCode;

    /**
     * 发送状态筛选（SUCCESS / FAILED）
     */
    @Size(max = 32, message = "状态筛选长度不能超过 32")
    private String status;

    /**
     * 是否测试发送筛选（0 正式，1 测试）
     */
    @Min(value = 0, message = "isTest 取值只能为 0 或 1")
    @Max(value = 1, message = "isTest 取值只能为 0 或 1")
    private Integer isTest;

    /**
     * 上游业务类型筛选
     */
    @Size(max = 64, message = "业务类型长度不能超过 64")
    private String bizType;

    /**
     * 查询起始时间（含）
     */
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    private LocalDateTime beginTime;

    /**
     * 查询截止时间（含）
     */
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    private LocalDateTime endTime;
}
