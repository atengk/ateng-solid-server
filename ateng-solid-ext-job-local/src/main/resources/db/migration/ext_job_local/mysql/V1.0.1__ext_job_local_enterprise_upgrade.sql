-- ============================================================================
-- ateng-solid-ext-job-local 企业级调度新契约与运行态观测增量迁移（MySQL）
-- 兼容 MySQL 8.4 LTS 与 H2 2.2.224 (MODE=MySQL;DATABASE_TO_LOWER=TRUE)
-- ============================================================================

ALTER TABLE ext_job
    ADD COLUMN zone VARCHAR(64) NULL COMMENT '任务显式调度时区标识（如 Asia/Shanghai，NULL 表示沿用全局或引擎默认时区）';

ALTER TABLE ext_job
    ADD COLUMN cluster_lock_auto_renew TINYINT(1) NULL COMMENT '集群互斥锁自动续期覆盖：NULL 沿用全局，0 关闭，1 开启';

ALTER TABLE ext_job_log
    ADD COLUMN node_id VARCHAR(128) NULL COMMENT '实际执行该任务的调度实例节点标识';

ALTER TABLE ext_job_log
    ADD COLUMN execution_tenant_id VARCHAR(64) NULL COMMENT '本次执行关联的目标租户标识（IGNORE/ITERATE 模态为 NULL，仅 PARAM 模态记录）';

CREATE INDEX idx_ext_job_log_tenant_fire ON ext_job_log (execution_tenant_id, fire_time DESC);
