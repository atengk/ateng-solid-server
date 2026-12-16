-- ============================================================================
-- ateng-solid-ext-job-local 企业级调度新契约与运行态观测增量迁移（PostgreSQL）
-- 兼容 PostgreSQL 15+/18 与 H2 2.2.224 (MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE)
-- ============================================================================

ALTER TABLE ext_job
    ADD COLUMN IF NOT EXISTS zone VARCHAR(64) NULL;

ALTER TABLE ext_job
    ADD COLUMN IF NOT EXISTS cluster_lock_auto_renew SMALLINT NULL;

ALTER TABLE ext_job_log
    ADD COLUMN IF NOT EXISTS node_id VARCHAR(128) NULL;

ALTER TABLE ext_job_log
    ADD COLUMN IF NOT EXISTS execution_tenant_id VARCHAR(64) NULL;

CREATE INDEX IF NOT EXISTS idx_ext_job_log_tenant_fire ON ext_job_log (execution_tenant_id, fire_time DESC);

COMMENT ON COLUMN ext_job.zone IS '任务显式调度时区标识（如 Asia/Shanghai，NULL 表示沿用全局或引擎默认时区）';
COMMENT ON COLUMN ext_job.cluster_lock_auto_renew IS '集群互斥锁自动续期覆盖：NULL 沿用全局，0 关闭，1 开启';
COMMENT ON COLUMN ext_job_log.node_id IS '实际执行该任务的调度实例节点标识';
COMMENT ON COLUMN ext_job_log.execution_tenant_id IS '本次执行关联的目标租户标识（IGNORE/ITERATE 模态为 NULL，仅 PARAM 模态记录）';
