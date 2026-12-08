-- ============================================================================
-- ateng-solid-ext-job-local 扩展独立迁移脚本（MySQL）
-- 兼容 MySQL 8.4 LTS 与 H2 2.2.224 (MODE=MySQL;DATABASE_TO_LOWER=TRUE)
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_job (
    id                       BIGINT       NOT NULL COMMENT '主键ID（雪花ID）',
    job_name                 VARCHAR(120) NOT NULL COMMENT '任务唯一名称（创建后不可改）',
    job_source               VARCHAR(16)  NOT NULL COMMENT '任务来源（STATIC静态注解 / DYNAMIC白名单动态）',
    handler_code             VARCHAR(100) NULL COMMENT '白名单处理器编码（DYNAMIC必填，STATIC为空）',
    trigger_type             VARCHAR(32)  NOT NULL COMMENT '触发类型（CRON / FIXED_RATE / FIXED_DELAY）',
    cron_expression          VARCHAR(100) NULL COMMENT '标准Spring 6位Cron表达式',
    fixed_rate_ms            BIGINT       NULL COMMENT '固定频率间隔（毫秒）',
    fixed_delay_ms           BIGINT       NULL COMMENT '固定延迟间隔（毫秒）',
    initial_delay_ms         BIGINT       NULL COMMENT '首次启动延迟（毫秒）',
    strategy                 VARCHAR(32)  NOT NULL DEFAULT 'DISCARD' COMMENT '并发重叠防卫策略',
    timeout_ms               BIGINT       NULL COMMENT '单次执行硬超时阈值（毫秒）',
    max_retries              INT          NOT NULL DEFAULT 0 COMMENT '最大重试次数',
    retry_interval_ms        BIGINT       NOT NULL DEFAULT 1000 COMMENT '重试退避间隔（毫秒）',
    cluster_lock             TINYINT      NOT NULL DEFAULT 0 COMMENT '是否开启集群互斥锁（0关 1开）',
    cluster_lock_lease_ms    BIGINT       NOT NULL DEFAULT 300000 COMMENT '集群互斥锁租约时长（毫秒）',
    cluster_lock_min_hold_ms BIGINT       NULL COMMENT '集群互斥锁最小持有时长（毫秒）',
    fallback_method          VARCHAR(100) NULL COMMENT '静态注解声明的超时降级方法名（只读）',
    tenant_mode              VARCHAR(32)  NOT NULL DEFAULT 'IGNORE' COMMENT '多租户调度模态（IGNORE / PARAM / ITERATE）',
    tenant_concurrency       INT          NOT NULL DEFAULT 1 COMMENT '全租户轮询并发度',
    status                   VARCHAR(32)  NOT NULL DEFAULT 'RUNNING' COMMENT '运行生命周期状态（RUNNING / PAUSED）',
    description              VARCHAR(500) NULL COMMENT '任务业务描述',
    default_params           TEXT         NULL COMMENT '动态任务持久化默认JSON参数（对象字符串，<=16KB）',
    remark                   VARCHAR(500) NULL COMMENT '运维备注',
    last_fire_time           DATETIME     NULL COMMENT '集群最近触发时间（单调回写）',
    last_finish_time         DATETIME     NULL COMMENT '集群最近完成时间',
    last_duration_ms         BIGINT       NULL COMMENT '集群最近执行耗时（毫秒）',
    last_status              VARCHAR(32)  NULL COMMENT '集群最近执行终态',
    last_trace_id            VARCHAR(64)  NULL COMMENT '集群最近执行链路追踪ID',
    last_result_msg          VARCHAR(500) NULL COMMENT '集群最近执行结果摘要',
    create_by                VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time              DATETIME     NOT NULL COMMENT '创建时间',
    update_by                VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time              DATETIME     NOT NULL COMMENT '更新时间',
    deleted                  BIGINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除标识（0未删除，删除后回填主键ID）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_job_name_deleted (job_name, deleted),
    KEY idx_ext_job_source (job_source)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='平台轻量定时任务台账表';

CREATE TABLE IF NOT EXISTS ext_job_log (
    id            BIGINT        NOT NULL COMMENT '主键ID（雪花ID）',
    job_name      VARCHAR(120)  NOT NULL COMMENT '关联任务唯一名称',
    trace_id      VARCHAR(64)   NOT NULL COMMENT 'MDC链路追踪ID',
    trigger_type  VARCHAR(32)   NOT NULL COMMENT '触发来源（CRON / FIXED_RATE / FIXED_DELAY / MANUAL）',
    fire_time     DATETIME      NOT NULL COMMENT '调度触发时间',
    finish_time   DATETIME      NULL COMMENT '执行完成时间',
    duration_ms   BIGINT        NULL COMMENT '执行耗时（毫秒）',
    status        VARCHAR(32)   NOT NULL COMMENT '执行终态',
    retry_count   INT           NOT NULL DEFAULT 0 COMMENT '实际重试次数',
    result_msg    VARCHAR(1000) NULL COMMENT '有界截断结果摘要（最长1000字符）',
    error_message VARCHAR(1000) NULL COMMENT '有界截断异常摘要（最长1000字符）',
    error_stack   MEDIUMTEXT    NULL COMMENT '有界截断异常堆栈（上限64KB）',
    logs_text     MEDIUMTEXT    NULL COMMENT '换行拼接实时执行日志（上限64KB）',
    create_time   DATETIME      NOT NULL COMMENT '日志入库时间',
    PRIMARY KEY (id),
    KEY idx_ext_job_log_job_fire (job_name, fire_time DESC),
    KEY idx_ext_job_log_fire_time (fire_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='平台轻量定时任务执行日志表';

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
       'SYSTEM', NOW(), 'SYSTEM', NOW(), 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 53000);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 53001, 53000, 'F', '任务查询', NULL, NULL, NULL, NULL, 'ext:job-local:list', NULL,
       1, 0, 0, 0, 0, 1,
       'SYSTEM', NOW(), 'SYSTEM', NOW(), 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 53001);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 53002, 53000, 'F', '任务新增', NULL, NULL, NULL, NULL, 'ext:job-local:create', NULL,
       2, 0, 0, 0, 0, 1,
       'SYSTEM', NOW(), 'SYSTEM', NOW(), 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 53002);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 53003, 53000, 'F', '任务修改', NULL, NULL, NULL, NULL, 'ext:job-local:update', NULL,
       3, 0, 0, 0, 0, 1,
       'SYSTEM', NOW(), 'SYSTEM', NOW(), 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 53003);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 53004, 53000, 'F', '任务删除', NULL, NULL, NULL, NULL, 'ext:job-local:delete', NULL,
       4, 0, 0, 0, 0, 1,
       'SYSTEM', NOW(), 'SYSTEM', NOW(), 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 53004);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 53005, 53000, 'F', '手动触发', NULL, NULL, NULL, NULL, 'ext:job-local:trigger', NULL,
       5, 0, 0, 0, 0, 1,
       'SYSTEM', NOW(), 'SYSTEM', NOW(), 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 53005);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 53006, 53000, 'F', '日志查询', NULL, NULL, NULL, NULL, 'ext:job-local:log', NULL,
       6, 0, 0, 0, 0, 1,
       'SYSTEM', NOW(), 'SYSTEM', NOW(), 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 53006);
