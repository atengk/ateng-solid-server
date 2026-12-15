-- ============================================================================
-- ext-task-center 异步任务中心 MySQL 初始化脚本 (V1.0.0)
-- 独占单表 ext_async_task（行级多租户隔离）与 58000 ~ 58002 确定性菜单权限种子
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_async_task (
    id                         BIGINT        NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id                  BIGINT        NOT NULL DEFAULT 0 COMMENT '任务所属工作租户ID',
    task_code                  VARCHAR(64)   NOT NULL COMMENT '业务处理器唯一编码（如 sys_user_export）',
    task_name                  VARCHAR(128)  NOT NULL COMMENT '面向用户的任务展示名称',
    task_type                  VARCHAR(16)   NOT NULL COMMENT '任务类型（IMPORT / EXPORT / BATCH）',
    commit_mode                VARCHAR(32)   NOT NULL COMMENT '提交模式（PARTIAL_COMMIT / VALIDATE_ALL_FIRST / READ_ONLY）',
    rerun_from_task_id         BIGINT        NULL COMMENT '重跑来源任务ID（仅不可变重跑新建时回填）',
    status                     VARCHAR(32)   NOT NULL COMMENT '6态执行状态（PENDING / RUNNING / SUCCESS / PARTIAL_SUCCESS / FAILED / CANCELLED）',
    progress                   INT           NOT NULL DEFAULT 0 COMMENT '执行进度百分比（0~100）',
    stage_message              VARCHAR(255)  NULL COMMENT '当前阶段可读提示文案',
    total_count                BIGINT        NOT NULL DEFAULT 0 COMMENT '总数据条数',
    processed_count            BIGINT        NOT NULL DEFAULT 0 COMMENT '已处理条数',
    success_count              BIGINT        NOT NULL DEFAULT 0 COMMENT '成功条数',
    fail_count                 BIGINT        NOT NULL DEFAULT 0 COMMENT '失败条数',
    error_code                 VARCHAR(32)   NULL COMMENT '终态失败错误码',
    error_message              VARCHAR(500)  NULL COMMENT '终态脱敏错误摘要',
    operator_user_id           BIGINT        NOT NULL COMMENT '提交操作人用户ID',
    operator_username          VARCHAR(64)   NOT NULL COMMENT '提交操作人账号快照',
    operator_owner_tenant_id   BIGINT        NOT NULL DEFAULT 0 COMMENT '提交操作人自身归属租户ID（用于开跑前安全复核）',
    operator_super_admin       TINYINT       NOT NULL DEFAULT 0 COMMENT '提交瞬间是否平台超级管理员（0否 1是，开跑前须实时复核）',
    params_json                MEDIUMTEXT    NULL COMMENT '严格加密的规范化业务参数JSON（v1:密文，仅执行与重跑反序列化，永不出库至VO）',
    params_display_json        TEXT          NULL COMMENT '脱敏后的可读参数摘要JSON（供个人与管理台查看）',
    result_summary_json        MEDIUMTEXT    NULL COMMENT '结构化执行结果摘要JSON（含前200条脱敏纠错预览）',
    source_object_key          VARCHAR(512)  NULL COMMENT '导入源文件对象存储键（task-center/input/...）',
    source_filename            VARCHAR(255)  NULL COMMENT '导入源文件原始文件名',
    source_file_size           BIGINT        NOT NULL DEFAULT 0 COMMENT '导入源文件字节大小',
    source_cleaned             TINYINT       NOT NULL DEFAULT 0 COMMENT '导入源文件是否已物理清理（0否 1是，无源文件记1或随终态置1）',
    artifact_object_key        VARCHAR(512)  NULL COMMENT '产物或纠错清单对象存储键（task-center/artifact/...）',
    artifact_filename          VARCHAR(255)  NULL COMMENT '产物下载显示文件名',
    artifact_content_type      VARCHAR(128)  NULL COMMENT '产物MIME类型',
    artifact_file_size         BIGINT        NOT NULL DEFAULT 0 COMMENT '产物文件字节大小',
    artifact_expire_time       DATETIME      NULL COMMENT '产物过期时间（与status正交，过期不改写status）',
    artifact_cleaned           TINYINT       NOT NULL DEFAULT 0 COMMENT '产物文件是否已物理清理（0未清理 1已清理/过期）',
    worker_node                VARCHAR(128)  NULL COMMENT '当前持有租约的执行节点标识',
    lease_expire_time          DATETIME      NULL COMMENT '运行中租约过期时间（5分钟续租，超期由2分钟扫描收敛为FAILED）',
    started_at                 DATETIME      NULL COMMENT '实际开始执行时间',
    finished_at                DATETIME      NULL COMMENT '进入终态时间',
    trace_id                   VARCHAR(64)   NULL COMMENT '提交请求链路追踪ID',
    create_by                  VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time                DATETIME      NOT NULL COMMENT '创建时间',
    update_time                DATETIME      NOT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_ext_task_my (tenant_id, operator_user_id, create_time),
    KEY idx_ext_task_manage (tenant_id, status, task_type, create_time),
    KEY idx_ext_task_lease (status, lease_expire_time),
    KEY idx_ext_task_status_create (status, create_time),
    KEY idx_ext_task_artifact_clean (artifact_cleaned, artifact_expire_time),
    KEY idx_ext_task_create_time (create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='异步任务中心任务台账表';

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
