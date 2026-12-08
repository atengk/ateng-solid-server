-- ============================================================================
-- ateng-solid-ext-job-local 扩展独立迁移脚本（PostgreSQL）
-- 兼容 PostgreSQL 15+/18 与 H2 2.2.224 (MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE)
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_job (
    id                       BIGINT       NOT NULL,
    job_name                 VARCHAR(120) NOT NULL,
    job_source               VARCHAR(16)  NOT NULL,
    handler_code             VARCHAR(100) NULL,
    trigger_type             VARCHAR(32)  NOT NULL,
    cron_expression          VARCHAR(100) NULL,
    fixed_rate_ms            BIGINT       NULL,
    fixed_delay_ms           BIGINT       NULL,
    initial_delay_ms         BIGINT       NULL,
    strategy                 VARCHAR(32)  NOT NULL DEFAULT 'DISCARD',
    timeout_ms               BIGINT       NULL,
    max_retries              INT          NOT NULL DEFAULT 0,
    retry_interval_ms        BIGINT       NOT NULL DEFAULT 1000,
    cluster_lock             SMALLINT     NOT NULL DEFAULT 0,
    cluster_lock_lease_ms    BIGINT       NOT NULL DEFAULT 300000,
    cluster_lock_min_hold_ms BIGINT       NULL,
    fallback_method          VARCHAR(100) NULL,
    tenant_mode              VARCHAR(32)  NOT NULL DEFAULT 'IGNORE',
    tenant_concurrency       INT          NOT NULL DEFAULT 1,
    status                   VARCHAR(32)  NOT NULL DEFAULT 'RUNNING',
    description              VARCHAR(500) NULL,
    default_params           TEXT         NULL,
    remark                   VARCHAR(500) NULL,
    last_fire_time           TIMESTAMP    NULL,
    last_finish_time         TIMESTAMP    NULL,
    last_duration_ms         BIGINT       NULL,
    last_status              VARCHAR(32)  NULL,
    last_trace_id            VARCHAR(64)  NULL,
    last_result_msg          VARCHAR(500) NULL,
    create_by                VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    create_time              TIMESTAMP    NOT NULL,
    update_by                VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    update_time              TIMESTAMP    NOT NULL,
    deleted                  BIGINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_job_name_deleted ON ext_job (job_name, deleted);
CREATE INDEX IF NOT EXISTS idx_ext_job_source ON ext_job (job_source);

COMMENT ON TABLE ext_job IS '平台轻量定时任务台账表';
COMMENT ON COLUMN ext_job.id IS '主键ID（雪花ID）';
COMMENT ON COLUMN ext_job.job_name IS '任务唯一名称（创建后不可改）';
COMMENT ON COLUMN ext_job.job_source IS '任务来源（STATIC静态注解 / DYNAMIC白名单动态）';
COMMENT ON COLUMN ext_job.handler_code IS '白名单处理器编码（DYNAMIC必填，STATIC为空）';
COMMENT ON COLUMN ext_job.trigger_type IS '触发类型（CRON / FIXED_RATE / FIXED_DELAY）';
COMMENT ON COLUMN ext_job.cron_expression IS '标准Spring 6位Cron表达式';
COMMENT ON COLUMN ext_job.fixed_rate_ms IS '固定频率间隔（毫秒）';
COMMENT ON COLUMN ext_job.fixed_delay_ms IS '固定延迟间隔（毫秒）';
COMMENT ON COLUMN ext_job.initial_delay_ms IS '首次启动延迟（毫秒）';
COMMENT ON COLUMN ext_job.strategy IS '并发重叠防卫策略';
COMMENT ON COLUMN ext_job.timeout_ms IS '单次执行硬超时阈值（毫秒）';
COMMENT ON COLUMN ext_job.max_retries IS '最大重试次数';
COMMENT ON COLUMN ext_job.retry_interval_ms IS '重试退避间隔（毫秒）';
COMMENT ON COLUMN ext_job.cluster_lock IS '是否开启集群互斥锁（0关 1开）';
COMMENT ON COLUMN ext_job.cluster_lock_lease_ms IS '集群互斥锁租约时长（毫秒）';
COMMENT ON COLUMN ext_job.cluster_lock_min_hold_ms IS '集群互斥锁最小持有时长（毫秒）';
COMMENT ON COLUMN ext_job.fallback_method IS '静态注解声明的超时降级方法名（只读）';
COMMENT ON COLUMN ext_job.tenant_mode IS '多租户调度模态（IGNORE / PARAM / ITERATE）';
COMMENT ON COLUMN ext_job.tenant_concurrency IS '全租户轮询并发度';
COMMENT ON COLUMN ext_job.status IS '运行生命周期状态（RUNNING / PAUSED）';
COMMENT ON COLUMN ext_job.description IS '任务业务描述';
COMMENT ON COLUMN ext_job.default_params IS '动态任务持久化默认JSON参数（对象字符串，<=16KB）';
COMMENT ON COLUMN ext_job.remark IS '运维备注';
COMMENT ON COLUMN ext_job.last_fire_time IS '集群最近触发时间（单调回写）';
COMMENT ON COLUMN ext_job.last_finish_time IS '集群最近完成时间';
COMMENT ON COLUMN ext_job.last_duration_ms IS '集群最近执行耗时（毫秒）';
COMMENT ON COLUMN ext_job.last_status IS '集群最近执行终态';
COMMENT ON COLUMN ext_job.last_trace_id IS '集群最近执行链路追踪ID';
COMMENT ON COLUMN ext_job.last_result_msg IS '集群最近执行结果摘要';
COMMENT ON COLUMN ext_job.create_by IS '创建人';
COMMENT ON COLUMN ext_job.create_time IS '创建时间';
COMMENT ON COLUMN ext_job.update_by IS '更新人';
COMMENT ON COLUMN ext_job.update_time IS '更新时间';
COMMENT ON COLUMN ext_job.deleted IS '逻辑删除标识（0未删除，删除后回填主键ID）';

CREATE TABLE IF NOT EXISTS ext_job_log (
    id            BIGINT        NOT NULL,
    job_name      VARCHAR(120)  NOT NULL,
    trace_id      VARCHAR(64)   NOT NULL,
    trigger_type  VARCHAR(32)   NOT NULL,
    fire_time     TIMESTAMP     NOT NULL,
    finish_time   TIMESTAMP     NULL,
    duration_ms   BIGINT        NULL,
    status        VARCHAR(32)   NOT NULL,
    retry_count   INT           NOT NULL DEFAULT 0,
    result_msg    VARCHAR(1000) NULL,
    error_message VARCHAR(1000) NULL,
    error_stack   TEXT          NULL,
    logs_text     TEXT          NULL,
    create_time   TIMESTAMP     NOT NULL,
    PRIMARY KEY (id)
);

CREATE INDEX IF NOT EXISTS idx_ext_job_log_job_fire ON ext_job_log (job_name, fire_time DESC);
CREATE INDEX IF NOT EXISTS idx_ext_job_log_fire_time ON ext_job_log (fire_time);

COMMENT ON TABLE ext_job_log IS '平台轻量定时任务执行日志表';
COMMENT ON COLUMN ext_job_log.id IS '主键ID（雪花ID）';
COMMENT ON COLUMN ext_job_log.job_name IS '关联任务唯一名称';
COMMENT ON COLUMN ext_job_log.trace_id IS 'MDC链路追踪ID';
COMMENT ON COLUMN ext_job_log.trigger_type IS '触发来源（CRON / FIXED_RATE / FIXED_DELAY / MANUAL）';
COMMENT ON COLUMN ext_job_log.fire_time IS '调度触发时间';
COMMENT ON COLUMN ext_job_log.finish_time IS '执行完成时间';
COMMENT ON COLUMN ext_job_log.duration_ms IS '执行耗时（毫秒）';
COMMENT ON COLUMN ext_job_log.status IS '执行终态';
COMMENT ON COLUMN ext_job_log.retry_count IS '实际重试次数';
COMMENT ON COLUMN ext_job_log.result_msg IS '有界截断结果摘要（最长1000字符）';
COMMENT ON COLUMN ext_job_log.error_message IS '有界截断异常摘要（最长1000字符）';
COMMENT ON COLUMN ext_job_log.error_stack IS '有界截断异常堆栈（上限64KB）';
COMMENT ON COLUMN ext_job_log.logs_text IS '换行拼接实时执行日志（上限64KB）';
COMMENT ON COLUMN ext_job_log.create_time IS '日志入库时间';

-- ----------------------------------------------------------------------------
-- ext-job-local 确定性平台专属菜单与按钮权限种子（53000 ~ 53006，全量标记 platform_only = 1）
-- ----------------------------------------------------------------------------

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 53000, 2000, 'C', '定时任务', 'ExtJobLocal', '/ext/job-local', 'ext/job-local/index', NULL, NULL, 'Timer',
       5, 0, 0, 1, 0, 1,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 53000);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 53001, 53000, 'F', '任务查询', NULL, NULL, NULL, NULL, 'ext:job-local:list', NULL,
       1, 0, 0, 0, 0, 1,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 53001);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 53002, 53000, 'F', '任务新增', NULL, NULL, NULL, NULL, 'ext:job-local:create', NULL,
       2, 0, 0, 0, 0, 1,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 53002);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 53003, 53000, 'F', '任务修改', NULL, NULL, NULL, NULL, 'ext:job-local:update', NULL,
       3, 0, 0, 0, 0, 1,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 53003);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 53004, 53000, 'F', '任务删除', NULL, NULL, NULL, NULL, 'ext:job-local:delete', NULL,
       4, 0, 0, 0, 0, 1,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 53004);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 53005, 53000, 'F', '手动触发', NULL, NULL, NULL, NULL, 'ext:job-local:trigger', NULL,
       5, 0, 0, 0, 0, 1,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 53005);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 53006, 53000, 'F', '日志查询', NULL, NULL, NULL, NULL, 'ext:job-local:log', NULL,
       6, 0, 0, 0, 0, 1,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 53006);
