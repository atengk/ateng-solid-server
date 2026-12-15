-- ============================================================================
-- ext-workflow 轻量审批工作流单轨 MySQL 初始化脚本 (V1.0.0)
-- 包含：7 张 ext_wf_* 引擎物理表（ADR-0002 VARCHAR(64) 授权例外）
--     + 第 8 表 ext_wf_attachment（严格遵守 tenant_id BIGINT）
--     + 59000 ~ 59401 确定性一级目录审批中心与 6 项权限种子
-- ============================================================================

-- 1. 流程定义主模板与草稿表
CREATE TABLE IF NOT EXISTS ext_wf_process_def (
    id                         BIGINT       NOT NULL COMMENT '主键ID',
    tenant_id                  VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '租户标识（由上层工作流提供者严格注入）',
    process_key                VARCHAR(128) NOT NULL COMMENT '流程唯一编码',
    name                       VARCHAR(255) NOT NULL COMMENT '流程名称',
    category                   VARCHAR(128) NULL COMMENT '静态分类编码（WorkflowCategoryEnum）',
    status                     VARCHAR(32)  NOT NULL COMMENT '状态（DRAFT / PUBLISHED / SUSPENDED）',
    latest_version             INT          NOT NULL DEFAULT 0 COMMENT '最新版本号',
    published_version          INT          NULL COMMENT '当前对外生效发布版本号',
    draft_graph_json           MEDIUMTEXT   NULL COMMENT '草稿流程图定义JSON',
    draft_form_schema_json     MEDIUMTEXT   NULL COMMENT '草稿表单Schema定义JSON',
    draft_field_permissions_json MEDIUMTEXT NULL COMMENT '草稿节点字段权限矩阵JSON',
    draft_policy_json          MEDIUMTEXT   NULL COMMENT '草稿全局策略JSON',
    create_by                  VARCHAR(64)  NULL COMMENT '创建人',
    update_by                  VARCHAR(64)  NULL COMMENT '更新人',
    create_time                DATETIME     NULL COMMENT '创建时间',
    update_time                DATETIME     NULL COMMENT '更新时间',
    deleted                    BIGINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
    version                    INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_wf_def_key (tenant_id, process_key, deleted),
    KEY idx_ext_wf_def_status (tenant_id, status),
    KEY idx_ext_wf_def_cat (tenant_id, category)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='审批工作流流程定义主模板表';

-- 2. 不可变流程发布版本快照表
CREATE TABLE IF NOT EXISTS ext_wf_process_def_version (
    id                     BIGINT       NOT NULL COMMENT '主键ID',
    tenant_id              VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '租户标识',
    process_def_id         BIGINT       NOT NULL COMMENT '流程定义主表ID',
    process_key            VARCHAR(128) NOT NULL COMMENT '流程唯一编码',
    version_no             INT          NOT NULL COMMENT '不可变发布版本号',
    name                   VARCHAR(255) NOT NULL COMMENT '发布时流程名称快照',
    category               VARCHAR(128) NULL COMMENT '发布时分类快照',
    graph_json             MEDIUMTEXT   NULL COMMENT '发布流程图定义快照JSON',
    form_schema_json       MEDIUMTEXT   NULL COMMENT '发布表单Schema快照JSON',
    field_permissions_json MEDIUMTEXT   NULL COMMENT '发布字段权限矩阵快照JSON',
    policy_json            MEDIUMTEXT   NULL COMMENT '发布全局策略快照JSON',
    create_by              VARCHAR(64)  NULL COMMENT '创建人',
    update_by              VARCHAR(64)  NULL COMMENT '更新人',
    create_time            DATETIME     NULL COMMENT '创建时间',
    update_time            DATETIME     NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_wf_ver_key (tenant_id, process_key, version_no),
    KEY idx_ext_wf_ver_def (tenant_id, process_def_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='审批工作流不可变发布版本快照表';

-- 3. 流程运行实例表
CREATE TABLE IF NOT EXISTS ext_wf_instance (
    id                               BIGINT       NOT NULL COMMENT '主键ID',
    tenant_id                        VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '租户标识',
    process_def_id                   BIGINT       NOT NULL COMMENT '流程定义主表ID',
    process_key                      VARCHAR(128) NOT NULL COMMENT '流程编码',
    version_no                       INT          NOT NULL COMMENT '绑定不可变发布版本号',
    business_key                     VARCHAR(128) NULL COMMENT '业务单据键（bizType:bizKey）',
    title                            VARCHAR(255) NULL COMMENT '实例标题',
    starter_id                       VARCHAR(64)  NOT NULL COMMENT '发起人用户标识',
    status                           VARCHAR(32)  NOT NULL COMMENT '实例状态',
    form_data_json                   MEDIUMTEXT   NULL COMMENT '表单提交数据JSON',
    variables_json                   MEDIUMTEXT   NULL COMMENT '服务端流程控制变量JSON',
    starter_selected_assignees_json  MEDIUMTEXT   NULL COMMENT '发起人自选审批人映射JSON',
    start_time                       DATETIME     NULL COMMENT '发起时间',
    end_time                         DATETIME     NULL COMMENT '完结时间',
    create_by                        VARCHAR(64)  NULL COMMENT '创建人',
    update_by                        VARCHAR(64)  NULL COMMENT '更新人',
    create_time                      DATETIME     NULL COMMENT '创建时间',
    update_time                      DATETIME     NULL COMMENT '更新时间',
    deleted                          BIGINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
    version                          INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    PRIMARY KEY (id),
    KEY idx_ext_wf_inst_status (tenant_id, status),
    KEY idx_ext_wf_inst_biz (tenant_id, process_key, business_key),
    KEY idx_ext_wf_inst_starter (tenant_id, starter_id),
    KEY idx_ext_wf_inst_def (tenant_id, process_def_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='审批工作流运行实例表';

-- 4. 执行令牌树表（Fork-Join 并行分支与嵌套汇聚协同）
CREATE TABLE IF NOT EXISTS ext_wf_execution_token (
    id              BIGINT       NOT NULL COMMENT '主键ID',
    tenant_id       VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '租户标识',
    instance_id     BIGINT       NOT NULL COMMENT '所属实例ID',
    parent_token_id BIGINT       NULL COMMENT '父令牌ID',
    fork_node_id    VARCHAR(128) NULL COMMENT '分叉网关节点ID',
    join_node_id    VARCHAR(128) NULL COMMENT '汇聚网关节点ID',
    current_node_id VARCHAR(128) NOT NULL COMMENT '当前停留节点ID',
    status          VARCHAR(32)  NOT NULL COMMENT '令牌状态',
    create_by       VARCHAR(64)  NULL COMMENT '创建人',
    update_by       VARCHAR(64)  NULL COMMENT '更新人',
    create_time     DATETIME     NULL COMMENT '创建时间',
    update_time     DATETIME     NULL COMMENT '更新时间',
    deleted         BIGINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
    version         INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    PRIMARY KEY (id),
    KEY idx_ext_wf_tok_inst (tenant_id, instance_id, status),
    KEY idx_ext_wf_tok_parent (tenant_id, instance_id, parent_token_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='审批工作流执行令牌树表';

-- 5. 人工审批待办/已办任务表
CREATE TABLE IF NOT EXISTS ext_wf_task (
    id          BIGINT        NOT NULL COMMENT '主键ID',
    tenant_id   VARCHAR(64)   NOT NULL DEFAULT '' COMMENT '租户标识',
    instance_id BIGINT        NOT NULL COMMENT '所属实例ID',
    token_id    BIGINT        NULL COMMENT '所属执行令牌ID',
    node_id     VARCHAR(128)  NOT NULL COMMENT '节点ID',
    node_name   VARCHAR(255)  NULL COMMENT '节点名称',
    assignee_id VARCHAR(64)   NOT NULL COMMENT '当前受派人用户标识',
    sign_type   VARCHAR(32)   NOT NULL COMMENT '协同签署类型（SINGLE / OR_SIGN / AND_SIGN）',
    status      VARCHAR(32)   NOT NULL COMMENT '任务状态',
    comment     VARCHAR(1000) NULL COMMENT '审批意见',
    due_time    DATETIME      NULL COMMENT '截止时间',
    finish_time DATETIME      NULL COMMENT '完成时间',
    create_by   VARCHAR(64)   NULL COMMENT '创建人',
    update_by   VARCHAR(64)   NULL COMMENT '更新人',
    create_time DATETIME      NULL COMMENT '创建时间',
    update_time DATETIME      NULL COMMENT '更新时间',
    deleted     BIGINT        NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
    version     INT           NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    PRIMARY KEY (id),
    KEY idx_ext_wf_task_assignee (tenant_id, assignee_id, status),
    KEY idx_ext_wf_task_inst (tenant_id, instance_id, status),
    KEY idx_ext_wf_task_tok (tenant_id, instance_id, token_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='审批工作流人工任务表';

-- 6. 不可变审批流转审计流水表
CREATE TABLE IF NOT EXISTS ext_wf_task_history (
    id             BIGINT        NOT NULL COMMENT '主键ID',
    tenant_id      VARCHAR(64)   NOT NULL DEFAULT '' COMMENT '租户标识',
    instance_id    BIGINT        NOT NULL COMMENT '所属实例ID',
    task_id        BIGINT        NULL COMMENT '关联任务ID',
    node_id        VARCHAR(128)  NULL COMMENT '节点ID',
    node_name      VARCHAR(255)  NULL COMMENT '节点名称',
    action_type    VARCHAR(32)   NOT NULL COMMENT '动作类型',
    operator_id    VARCHAR(64)   NOT NULL COMMENT '操作人用户标识',
    target_user_id VARCHAR(64)   NULL COMMENT '目标处理人或被抄送人标识',
    target_node_id VARCHAR(128)  NULL COMMENT '目标退回节点ID',
    comment        VARCHAR(1000) NULL COMMENT '意见或干预原因',
    operate_time   DATETIME      NOT NULL COMMENT '操作时间',
    create_by      VARCHAR(64)   NULL COMMENT '创建人',
    update_by      VARCHAR(64)   NULL COMMENT '更新人',
    create_time    DATETIME      NULL COMMENT '创建时间',
    update_time    DATETIME      NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_ext_wf_hist_inst (tenant_id, instance_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='审批工作流不可变流转审计流水表';

-- 7. 抄送收件箱记录表
CREATE TABLE IF NOT EXISTS ext_wf_cc_record (
    id          BIGINT        NOT NULL COMMENT '主键ID',
    tenant_id   VARCHAR(64)   NOT NULL DEFAULT '' COMMENT '租户标识',
    instance_id BIGINT        NOT NULL COMMENT '所属实例ID',
    task_id     BIGINT        NULL COMMENT '来源任务ID',
    node_id     VARCHAR(128)  NULL COMMENT '抄送节点ID（人工抄送通常为空）',
    node_name   VARCHAR(255)  NULL COMMENT '抄送节点名称',
    receiver_id VARCHAR(64)   NOT NULL COMMENT '接收人用户标识',
    sender_id   VARCHAR(64)   NOT NULL COMMENT '发送人用户标识',
    comment     VARCHAR(1000) NULL COMMENT '抄送说明',
    read_status VARCHAR(32)   NOT NULL COMMENT '阅读状态（UNREAD / READ）',
    read_time   DATETIME      NULL COMMENT '阅读时间',
    create_by   VARCHAR(64)   NULL COMMENT '创建人',
    update_by   VARCHAR(64)   NULL COMMENT '更新人',
    create_time DATETIME      NULL COMMENT '创建时间',
    update_time DATETIME      NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_ext_wf_cc_recv (tenant_id, receiver_id, read_status),
    KEY idx_ext_wf_cc_inst (tenant_id, instance_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='审批工作流抄送收件箱表';

-- 8. 审批附件防越权台账表（严格遵守 ADR-0002 tenant_id BIGINT 行级多租户隔离）
CREATE TABLE IF NOT EXISTS ext_wf_attachment (
    id           BIGINT       NOT NULL COMMENT '主键ID（雪花ID，即接口出参 fileId）',
    tenant_id    BIGINT       NOT NULL DEFAULT 0 COMMENT '所属工作租户ID（ADR-0002）',
    instance_id  BIGINT       NULL COMMENT '绑定流程实例ID（DRAFT草稿阶段为NULL）',
    field_key    VARCHAR(128) NULL COMMENT '绑定表单字段路径（顶层 fieldKey 或 subformKey.childKey）',
    uploader_id  BIGINT       NOT NULL COMMENT '上传人用户ID',
    object_key   VARCHAR(512) NOT NULL COMMENT 'StorageOperations 对象存储相对键',
    file_name    VARCHAR(255) NOT NULL COMMENT '净化后的安全原始文件名',
    file_ext     VARCHAR(16)  NOT NULL COMMENT '小写安全扩展名',
    content_type VARCHAR(128) NOT NULL COMMENT '核验魔数后的安全MIME类型',
    file_size    BIGINT       NOT NULL COMMENT '真实落盘字节大小',
    status       VARCHAR(16)  NOT NULL COMMENT '附件状态（DRAFT / BOUND）',
    create_time  DATETIME     NOT NULL COMMENT '创建时间',
    update_time  DATETIME     NOT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_wf_att_obj (object_key),
    KEY idx_ext_wf_att_inst (tenant_id, instance_id, field_key),
    KEY idx_ext_wf_att_draft (status, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='审批工作流附件台账表（防嫁接与隐藏字段保护）';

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
