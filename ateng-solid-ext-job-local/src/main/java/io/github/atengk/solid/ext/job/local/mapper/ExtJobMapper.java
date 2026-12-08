package io.github.atengk.solid.ext.job.local.mapper;

import io.github.atengk.boot.mybatisplus.mapper.AtengBaseMapper;
import io.github.atengk.solid.ext.job.local.entity.ExtJob;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * 定时任务台账持久层 Mapper（仅在 {@code ateng.solid.ext.job-local.enabled=true} 时由自动装配注册）。
 *
 * @author Ateng
 * @since 2026-12-08
 */
public interface ExtJobMapper extends AtengBaseMapper<ExtJob> {

    /**
     * 条件单调更新任务最近一次集群执行快照（仅当 {@code last_fire_time} 为空或小于等于本次触发时间时更新，严禁修改 {@code update_by} 与 {@code update_time}）。
     *
     * @param jobName        任务唯一名称
     * @param lastFireTime   本次触发时间
     * @param lastFinishTime 本次完成时间（可空）
     * @param lastDurationMs 本次执行耗时（毫秒，可空）
     * @param lastStatus     本次执行终态
     * @param lastTraceId    本次链路追踪 ID
     * @param lastResultMsg  本次结果摘要（可空，已截断至 500 字符内）
     * @return 受影响行数
     */
    @Update("""
            UPDATE ext_job
            SET last_fire_time = #{lastFireTime},
                last_finish_time = #{lastFinishTime},
                last_duration_ms = #{lastDurationMs},
                last_status = #{lastStatus},
                last_trace_id = #{lastTraceId},
                last_result_msg = #{lastResultMsg}
            WHERE job_name = #{jobName}
              AND deleted = 0
              AND (last_fire_time IS NULL OR last_fire_time <= #{lastFireTime})
            """)
    int updateLastExecutionSnapshot(
            @Param("jobName") String jobName,
            @Param("lastFireTime") LocalDateTime lastFireTime,
            @Param("lastFinishTime") LocalDateTime lastFinishTime,
            @Param("lastDurationMs") Long lastDurationMs,
            @Param("lastStatus") String lastStatus,
            @Param("lastTraceId") String lastTraceId,
            @Param("lastResultMsg") String lastResultMsg
    );
}
