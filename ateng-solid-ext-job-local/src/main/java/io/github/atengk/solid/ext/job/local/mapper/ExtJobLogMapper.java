package io.github.atengk.solid.ext.job.local.mapper;

import io.github.atengk.boot.mybatisplus.mapper.AtengBaseMapper;
import io.github.atengk.solid.ext.job.local.entity.ExtJobLog;

/**
 * 定时任务执行日志持久层 Mapper（仅在 {@code ateng.solid.ext.job-local.enabled=true} 时由自动装配注册）。
 *
 * @author Ateng
 * @since 2026-12-08
 */
public interface ExtJobLogMapper extends AtengBaseMapper<ExtJobLog> {
}
