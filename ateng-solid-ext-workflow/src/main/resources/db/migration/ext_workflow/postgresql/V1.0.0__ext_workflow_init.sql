-- ============================================================================
-- ext-workflow 轻量审批工作流单轨 PostgreSQL 初始化脚本 (V1.0.0)
-- 包含：7 张 ext_wf_* 引擎物理表（ADR-0002 VARCHAR(64) 授权例外）
--     + 第 8 表 ext_wf_attachment（严格遵守 tenant_id BIGINT）
--     + 59000 ~ 59401 确定性一级目录审批中心与 6 项权限种子
-- ============================================================================

-- 1. 流程定义主模板与草稿表
CREATE TABLE IF NOT EXISTS ext_wf_process_def (
    id                           BIGINT       NOT NULL PRIMARY KEY,
    tenant_id                    VARCHAR(64)  NOT NULL DEFAULT '',
    process_key                  VARCHAR(128) NOT NULL,
    name                         VARCHAR(255) NOT NULL,
    category                     VARCHAR(128),
    status                       VARCHAR(32)  NOT NULL,
    latest_version               INTEGER      NOT NULL DEFAULT 0,
    published_version            INTEGER,
    draft_graph_json             TEXT,
    draft_form_schema_json       TEXT,
    draft_field_permissions_json TEXT,
    draft_policy_json            TEXT,
    create_by                    VARCHAR(64),
    update_by                    VARCHAR(64),
    create_time                  TIMESTAMP,
    update_time                  TIMESTAMP,
    deleted                      BIGINT       NOT NULL DEFAULT 0,
    version                      INTEGER      NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_wf_def_key ON ext_wf_process_def (tenant_id, process_key, deleted);
CREATE INDEX IF NOT EXISTS idx_ext_wf_def_status ON ext_wf_process_def (tenant_id, status);
CREATE INDEX IF NOT EXISTS idx_ext_wf_def_cat ON ext_wf_process_def (tenant_id, category);

-- 2. 不可变流程发布版本快照表
CREATE TABLE IF NOT EXISTS ext_wf_process_def_version (
    id                     BIGINT       NOT NULL PRIMARY KEY,
    tenant_id              VARCHAR(64)  NOT NULL DEFAULT '',
    process_def_id         BIGINT       NOT NULL,
    process_key            VARCHAR(128) NOT NULL,
    version_no             INTEGER      NOT NULL,
    name                   VARCHAR(255) NOT NULL,
    category               VARCHAR(128),
    graph_json             TEXT,
    form_schema_json       TEXT,
    field_permissions_json TEXT,
    policy_json            TEXT,
    create_by              VARCHAR(64),
    update_by              VARCHAR(64),
    create_time            TIMESTAMP,
    update_time            TIMESTAMP
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_wf_ver_key ON ext_wf_process_def_version (tenant_id, process_key, version_no);
CREATE INDEX IF NOT EXISTS idx_ext_wf_ver_def ON ext_wf_process_def_version (tenant_id, process_def_id);

-- 3. 流程运行实例表
CREATE TABLE IF NOT EXISTS ext_wf_instance (
    id                              BIGINT       NOT NULL PRIMARY KEY,
    tenant_id                       VARCHAR(64)  NOT NULL DEFAULT '',
    process_def_id                  BIGINT       NOT NULL,
    process_key                     VARCHAR(128) NOT NULL,
    version_no                      INTEGER      NOT NULL,
    business_key                    VARCHAR(128),
    title                           VARCHAR(255),
    starter_id                      VARCHAR(64)  NOT NULL,
    status                          VARCHAR(32)  NOT NULL,
    form_data_json                  TEXT,
    variables_json                  TEXT,
    starter_selected_assignees_json TEXT,
    start_time                      TIMESTAMP,
    end_time                        TIMESTAMP,
    create_by                       VARCHAR(64),
    update_by                       VARCHAR(64),
    create_time                     TIMESTAMP,
    update_time                     TIMESTAMP,
    deleted                         BIGINT       NOT NULL DEFAULT 0,
    version                         INTEGER      NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_ext_wf_inst_status ON ext_wf_instance (tenant_id, status);
CREATE INDEX IF NOT EXISTS idx_ext_wf_inst_biz ON ext_wf_instance (tenant_id, process_key, business_key);
CREATE INDEX IF NOT EXISTS idx_ext_wf_inst_starter ON ext_wf_instance (tenant_id, starter_id);
CREATE INDEX IF NOT EXISTS idx_ext_wf_inst_def ON ext_wf_instance (tenant_id, process_def_id);

-- 4. 执行令牌树表
CREATE TABLE IF NOT EXISTS ext_wf_execution_token (
    id              BIGINT       NOT NULL PRIMARY KEY,
    tenant_id       VARCHAR(64)  NOT NULL DEFAULT '',
    instance_id     BIGINT       NOT NULL,
    parent_token_id BIGINT,
    fork_node_id    VARCHAR(128),
    join_node_id    VARCHAR(128),
    current_node_id VARCHAR(128) NOT NULL,
    status          VARCHAR(32)  NOT NULL,
    create_by       VARCHAR(64),
    update_by       VARCHAR(64),
    create_time     TIMESTAMP,
    update_time     TIMESTAMP,
    deleted         BIGINT       NOT NULL DEFAULT 0,
    version         INTEGER      NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_ext_wf_tok_inst ON ext_wf_execution_token (tenant_id, instance_id, status);
CREATE INDEX IF NOT EXISTS idx_ext_wf_tok_parent ON ext_wf_execution_token (tenant_id, instance_id, parent_token_id);

-- 5. 人工审批待办/已办任务表
CREATE TABLE IF NOT EXISTS ext_wf_task (
    id          BIGINT        NOT NULL PRIMARY KEY,
    tenant_id   VARCHAR(64)   NOT NULL DEFAULT '',
    instance_id BIGINT        NOT NULL,
    token_id    BIGINT,
    node_id     VARCHAR(128)  NOT NULL,
    node_name   VARCHAR(255),
    assignee_id VARCHAR(64)   NOT NULL,
    sign_type   VARCHAR(32)   NOT NULL,
    status      VARCHAR(32)   NOT NULL,
    comment     VARCHAR(1000),
    due_time    TIMESTAMP,
    finish_time TIMESTAMP,
    create_by   VARCHAR(64),
    update_by   VARCHAR(64),
    create_time TIMESTAMP,
    update_time TIMESTAMP,
    deleted     BIGINT        NOT NULL DEFAULT 0,
    version     INTEGER       NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_ext_wf_task_assignee ON ext_wf_task (tenant_id, assignee_id, status);
CREATE INDEX IF NOT EXISTS idx_ext_wf_task_inst ON ext_wf_task (tenant_id, instance_id, status);
CREATE INDEX IF NOT EXISTS idx_ext_wf_task_tok ON ext_wf_task (tenant_id, instance_id, token_id);

-- 6. 不可变审批流转审计流水表
CREATE TABLE IF NOT EXISTS ext_wf_task_history (
    id             BIGINT        NOT NULL PRIMARY KEY,
    tenant_id      VARCHAR(64)   NOT NULL DEFAULT '',
    instance_id    BIGINT        NOT NULL,
    task_id        BIGINT,
    node_id        VARCHAR(128),
    node_name      VARCHAR(255),
    action_type    VARCHAR(32)   NOT NULL,
    operator_id    VARCHAR(64)   NOT NULL,
    target_user_id VARCHAR(64),
    target_node_id VARCHAR(128),
    comment        VARCHAR(1000),
    operate_time   TIMESTAMP     NOT NULL,
    create_by      VARCHAR(64),
    update_by      VARCHAR(64),
    create_time    TIMESTAMP,
    update_time    TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_ext_wf_hist_inst ON ext_wf_task_history (tenant_id, instance_id);

-- 7. 抄送收件箱记录表
CREATE TABLE IF NOT EXISTS ext_wf_cc_record (
    id          BIGINT        NOT NULL PRIMARY KEY,
    tenant_id   VARCHAR(64)   NOT NULL DEFAULT '',
    instance_id BIGINT        NOT NULL,
    task_id     BIGINT,
    node_id     VARCHAR(128),
    node_name   VARCHAR(255),
    receiver_id VARCHAR(64)   NOT NULL,
    sender_id   VARCHAR(64)   NOT NULL,
    comment     VARCHAR(1000),
    read_status VARCHAR(32)   NOT NULL,
    read_time   TIMESTAMP,
    create_by   VARCHAR(64),
    update_by   VARCHAR(64),
    create_time TIMESTAMP,
    update_time TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_ext_wf_cc_recv ON ext_wf_cc_record (tenant_id, receiver_id, read_status);
CREATE INDEX IF NOT EXISTS idx_ext_wf_cc_inst ON ext_wf_cc_record (tenant_id, instance_id);

-- 8. 审批附件防越权台账表（严格遵守 ADR-0002 tenant_id BIGINT 行级多租户隔离）
CREATE TABLE IF NOT EXISTS ext_wf_attachment (
    id           BIGINT       NOT NULL PRIMARY KEY,
    tenant_id    BIGINT       NOT NULL DEFAULT 0,
    instance_id  BIGINT,
    field_key    VARCHAR(128),
    uploader_id  BIGINT       NOT NULL,
    object_key   VARCHAR(512) NOT NULL,
    file_name    VARCHAR(255) NOT NULL,
    file_ext     VARCHAR(16)  NOT NULL,
    content_type VARCHAR(128) NOT NULL,
    file_size    BIGINT       NOT NULL,
    status       VARCHAR(16)  NOT NULL,
    create_time  TIMESTAMP    NOT NULL,
    update_time  TIMESTAMP    NOT NULL
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_wf_att_obj ON ext_wf_attachment (object_key);
CREATE INDEX IF NOT EXISTS idx_ext_wf_att_inst ON ext_wf_attachment (tenant_id, instance_id, field_key);
CREATE INDEX IF NOT EXISTS idx_ext_wf_att_draft ON ext_wf_attachment (status, create_time);

COMMENT ON TABLE ext_wf_attachment IS '审批工作流附件台账表（防嫁接与隐藏字段保护）';
COMMENT ON COLUMN ext_wf_attachment.id IS '主键ID（雪花ID，即接口出参 fileId）';
COMMENT ON COLUMN ext_wf_attachment.tenant_id IS '所属工作租户ID（ADR-0002）';
COMMENT ON COLUMN ext_wf_attachment.instance_id IS '绑定流程实例ID（DRAFT草稿阶段为NULL）';
COMMENT ON COLUMN ext_wf_attachment.field_key IS '绑定表单字段路径（顶层 fieldKey 或 subformKey.childKey）';
COMMENT ON COLUMN ext_wf_attachment.uploader_id IS '上传人用户ID';
COMMENT ON COLUMN ext_wf_attachment.object_key IS 'StorageOperations 对象存储相对键';
COMMENT ON COLUMN ext_wf_attachment.file_name IS '净化后的安全原始文件名';
COMMENT ON COLUMN ext_wf_attachment.file_ext IS '小写安全扩展名';
COMMENT ON COLUMN ext_wf_attachment.content_type IS '核验魔数后的安全MIME类型';
COMMENT ON COLUMN ext_wf_attachment.file_size IS '真实落盘字节大小';
COMMENT ON COLUMN ext_wf_attachment.status IS '附件状态（DRAFT / BOUND）';
COMMENT ON COLUMN ext_wf_attachment.create_time IS '创建时间';
COMMENT ON COLUMN ext_wf_attachment.update_time IS '更新时间';

-- ----------------------------------------------------------------------------
-- ext-workflow 确定性一级目录、子菜单与精简 6 权限种子（59000 ~ 59401，platform_only=0）
-- ----------------------------------------------------------------------------

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 59000, 0, 'M', '审批中心', 'ExtWorkflow', '/ext/workflow', NULL, '/ext/workflow/workbench', NULL, 'Stamp',
       5, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 59000);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 59100, 59000, 'C', '发起申请', 'ExtWorkflowStart', '/ext/workflow/start', 'ext/workflow/start/index', NULL, 'ext:workflow:start', 'EditPen',
       1, 0, 0, 1, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 59100);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 59200, 59000, 'C', '我的审批', 'ExtWorkflowWorkbench', '/ext/workflow/workbench', 'ext/workflow/workbench/index', NULL, 'ext:workflow:approve', 'Finished',
       2, 0, 0, 1, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 59200);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 59300, 59000, 'C', '流程定义', 'ExtWorkflowDefinition', '/ext/workflow/definition', 'ext/workflow/definition/index', NULL, 'ext:workflow:definition', 'Share',
       3, 0, 0, 1, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 59300);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 59301, 59300, 'F', '流程发布与启停', NULL, NULL, NULL, NULL, 'ext:workflow:publish', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 59301);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 59400, 59000, 'C', '实例监控', 'ExtWorkflowInstance', '/ext/workflow/instance', 'ext/workflow/instance/index', NULL, 'ext:workflow:monitor', 'DataAnalysis',
       4, 0, 0, 1, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 59400);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 59401, 59400, 'F', '实例强终与改派', NULL, NULL, NULL, NULL, 'ext:workflow:intervene', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 59401);
