-- ============================================================================
-- ext-task-center 异步任务中心 PostgreSQL 初始化脚本 (V1.0.0)
-- 独占单表 ext_async_task（行级多租户隔离）与 58000 ~ 58002 确定性菜单权限种子
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_async_task (
    id                       BIGINT        NOT NULL,
    tenant_id                BIGINT        NOT NULL DEFAULT 0,
    task_code                VARCHAR(64)   NOT NULL,
    task_name                VARCHAR(128)  NOT NULL,
    task_type                VARCHAR(16)   NOT NULL,
    commit_mode              VARCHAR(32)   NOT NULL,
    rerun_from_task_id       BIGINT        NULL,
    status                   VARCHAR(32)   NOT NULL,
    progress                 INT           NOT NULL DEFAULT 0,
    stage_message            VARCHAR(255)  NULL,
    total_count              BIGINT        NOT NULL DEFAULT 0,
    processed_count          BIGINT        NOT NULL DEFAULT 0,
    success_count            BIGINT        NOT NULL DEFAULT 0,
    fail_count               BIGINT        NOT NULL DEFAULT 0,
    error_code               VARCHAR(32)   NULL,
    error_message            VARCHAR(500)  NULL,
    operator_user_id         BIGINT        NOT NULL,
    operator_username        VARCHAR(64)   NOT NULL,
    operator_owner_tenant_id BIGINT        NOT NULL DEFAULT 0,
    operator_super_admin     SMALLINT      NOT NULL DEFAULT 0,
    params_json              TEXT          NULL,
    params_display_json      TEXT          NULL,
    result_summary_json      TEXT          NULL,
    source_object_key        VARCHAR(512)  NULL,
    source_filename          VARCHAR(255)  NULL,
    source_file_size         BIGINT        NOT NULL DEFAULT 0,
    source_cleaned           SMALLINT      NOT NULL DEFAULT 0,
    artifact_object_key      VARCHAR(512)  NULL,
    artifact_filename        VARCHAR(255)  NULL,
    artifact_content_type    VARCHAR(128)  NULL,
    artifact_file_size       BIGINT        NOT NULL DEFAULT 0,
    artifact_expire_time     TIMESTAMP     NULL,
    artifact_cleaned         SMALLINT      NOT NULL DEFAULT 0,
    worker_node              VARCHAR(128)  NULL,
    lease_expire_time        TIMESTAMP     NULL,
    started_at               TIMESTAMP     NULL,
    finished_at              TIMESTAMP     NULL,
    trace_id                 VARCHAR(64)   NULL,
    create_by                VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM',
    create_time              TIMESTAMP     NOT NULL,
    update_time              TIMESTAMP     NOT NULL,
    PRIMARY KEY (id)
);

CREATE INDEX IF NOT EXISTS idx_ext_task_my ON ext_async_task (tenant_id, operator_user_id, create_time);
CREATE INDEX IF NOT EXISTS idx_ext_task_manage ON ext_async_task (tenant_id, status, task_type, create_time);
CREATE INDEX IF NOT EXISTS idx_ext_task_lease ON ext_async_task (status, lease_expire_time);
CREATE INDEX IF NOT EXISTS idx_ext_task_status_create ON ext_async_task (status, create_time);
CREATE INDEX IF NOT EXISTS idx_ext_task_artifact_clean ON ext_async_task (artifact_cleaned, artifact_expire_time);
CREATE INDEX IF NOT EXISTS idx_ext_task_create_time ON ext_async_task (create_time);

COMMENT ON TABLE ext_async_task IS '异步任务中心任务台账表';
COMMENT ON COLUMN ext_async_task.id IS '主键ID（雪花ID）';
COMMENT ON COLUMN ext_async_task.tenant_id IS '任务所属工作租户ID';
COMMENT ON COLUMN ext_async_task.task_code IS '业务处理器唯一编码（如 sys_user_export）';
COMMENT ON COLUMN ext_async_task.task_name IS '面向用户的任务展示名称';
COMMENT ON COLUMN ext_async_task.task_type IS '任务类型（IMPORT / EXPORT / BATCH）';
COMMENT ON COLUMN ext_async_task.commit_mode IS '提交模式（PARTIAL_COMMIT / VALIDATE_ALL_FIRST / READ_ONLY）';
COMMENT ON COLUMN ext_async_task.rerun_from_task_id IS '重跑来源任务ID（仅不可变重跑新建时回填）';
COMMENT ON COLUMN ext_async_task.status IS '6态执行状态（PENDING / RUNNING / SUCCESS / PARTIAL_SUCCESS / FAILED / CANCELLED）';
COMMENT ON COLUMN ext_async_task.progress IS '执行进度百分比（0~100）';
COMMENT ON COLUMN ext_async_task.stage_message IS '当前阶段可读提示文案';
COMMENT ON COLUMN ext_async_task.total_count IS '总数据条数';
COMMENT ON COLUMN ext_async_task.processed_count IS '已处理条数';
COMMENT ON COLUMN ext_async_task.success_count IS '成功条数';
COMMENT ON COLUMN ext_async_task.fail_count IS '失败条数';
COMMENT ON COLUMN ext_async_task.error_code IS '终态失败错误码';
COMMENT ON COLUMN ext_async_task.error_message IS '终态脱敏错误摘要';
COMMENT ON COLUMN ext_async_task.operator_user_id IS '提交操作人用户ID';
COMMENT ON COLUMN ext_async_task.operator_username IS '提交操作人账号快照';
COMMENT ON COLUMN ext_async_task.operator_owner_tenant_id IS '提交操作人自身归属租户ID（用于开跑前安全复核）';
COMMENT ON COLUMN ext_async_task.operator_super_admin IS '提交瞬间是否平台超级管理员（0否 1是，开跑前须实时复核）';
COMMENT ON COLUMN ext_async_task.params_json IS '严格加密的规范化业务参数JSON（v1:密文，仅执行与重跑反序列化，永不出库至VO）';
COMMENT ON COLUMN ext_async_task.params_display_json IS '脱敏后的可读参数摘要JSON（供个人与管理台查看）';
COMMENT ON COLUMN ext_async_task.result_summary_json IS '结构化执行结果摘要JSON（含前200条脱敏纠错预览）';
COMMENT ON COLUMN ext_async_task.source_object_key IS '导入源文件对象存储键（task-center/input/...）';
COMMENT ON COLUMN ext_async_task.source_filename IS '导入源文件原始文件名';
COMMENT ON COLUMN ext_async_task.source_file_size IS '导入源文件字节大小';
COMMENT ON COLUMN ext_async_task.source_cleaned IS '导入源文件是否已物理清理（0否 1是，无源文件记1或随终态置1）';
COMMENT ON COLUMN ext_async_task.artifact_object_key IS '产物或纠错清单对象存储键（task-center/artifact/...）';
COMMENT ON COLUMN ext_async_task.artifact_filename IS '产物下载显示文件名';
COMMENT ON COLUMN ext_async_task.artifact_content_type IS '产物MIME类型';
COMMENT ON COLUMN ext_async_task.artifact_file_size IS '产物文件字节大小';
COMMENT ON COLUMN ext_async_task.artifact_expire_time IS '产物过期时间（与status正交，过期不改写status）';
COMMENT ON COLUMN ext_async_task.artifact_cleaned IS '产物文件是否已物理清理（0未清理 1已清理/过期）';
COMMENT ON COLUMN ext_async_task.worker_node IS '当前持有租约的执行节点标识';
COMMENT ON COLUMN ext_async_task.lease_expire_time IS '运行中租约过期时间（5分钟续租，超期由2分钟扫描收敛为FAILED）';
COMMENT ON COLUMN ext_async_task.started_at IS '实际开始执行时间';
COMMENT ON COLUMN ext_async_task.finished_at IS '进入终态时间';
COMMENT ON COLUMN ext_async_task.trace_id IS '提交请求链路追踪ID';
COMMENT ON COLUMN ext_async_task.create_by IS '创建人';
COMMENT ON COLUMN ext_async_task.create_time IS '创建时间';
COMMENT ON COLUMN ext_async_task.update_time IS '更新时间';

-- ----------------------------------------------------------------------------
-- ext-task-center 确定性菜单与按钮权限种子（58000 ~ 58002，挂于 2000 基础配置目录，platform_only=0）
-- ----------------------------------------------------------------------------

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 58000, 2000, 'C', '异步任务中心', 'ExtTaskCenter', '/ext/task-center', 'ext/task-center/index', NULL, NULL, 'List',
       9, 0, 0, 1, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 58000);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 58001, 58000, 'F', '任务中心查询', NULL, NULL, NULL, NULL, 'ext:task-center:list', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 58001);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 58002, 58000, 'F', '全租户任务治理', NULL, NULL, NULL, NULL, 'ext:task-center:manage', NULL,
       2, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 58002);
