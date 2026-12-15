package io.github.atengk.solid.ext.taskcenter.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 异步任务提交与重跑回执视图对象（对接前端 {@code AsyncExportReceipt}，主键强制字符串序列化）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TaskCreateVO {

    /**
     * 新建异步任务台账主键
     */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long taskId;

    /**
     * 任务处理器编码
     */
    private String taskCode;

    /**
     * 初始入队状态（PENDING）
     */
    private String status;

    /**
     * 提示文案
     */
    private String message;
}
