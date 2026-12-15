package io.github.atengk.solid.ext.taskcenter.request;

import io.github.atengk.boot.core.model.PageQuery;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDateTime;

/**
 * 全租户任务治理分页检索查询参数。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class ManageTaskPageQuery extends PageQuery {

    /**
     * 任务处理器编码筛选
     */
    @Size(max = 64, message = "任务编码长度不能超过 64 个字符")
    private String taskCode;

    /**
     * 任务类型筛选（IMPORT / EXPORT / BATCH）
     */
    @Size(max = 16, message = "任务类型长度不能超过 16 个字符")
    private String taskType;

    /**
     * 任务执行状态筛选
     */
    @Size(max = 32, message = "任务状态长度不能超过 32 个字符")
    private String status;

    /**
     * 提交操作人账号模糊关键字
     */
    @Size(max = 64, message = "操作人账号关键字长度不能超过 64 个字符")
    private String operatorUsername;

    /**
     * 创建起始时间（含）
     */
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime beginTime;

    /**
     * 创建截止时间（含）
     */
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime endTime;
}
