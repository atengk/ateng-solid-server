-- ============================================================================
-- ext-audit-diff 字段级数据变更 Diff 审计 MySQL 初始化脚本 (V1.0.0)
-- 独占只读单表 ext_audit_diff（行级多租户隔离）与 60000 ~ 60001 确定性菜单权限种子
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_audit_diff (
    id                  BIGINT        NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id           BIGINT        NOT NULL DEFAULT 0 COMMENT '记录归属租户ID（平台共享表固定0，个人中心固定用户ownerTenantId，其余为工作租户ID）',
    trace_id            VARCHAR(64)   NULL COMMENT '全链路追踪ID（允许为空；1:N共享同一trace_id，禁止建唯一键）',
    biz_type            VARCHAR(64)   NOT NULL COMMENT '业务对象类型编码（如 sys_user / sys_role / sys_config）',
    biz_name            VARCHAR(64)   NOT NULL COMMENT '业务对象中文名称（如 用户 / 角色 / 系统参数）',
    biz_id              VARCHAR(64)   NOT NULL COMMENT '业务主键字符串（如雪花ID字符串）',
    biz_label           VARCHAR(128)  NULL COMMENT '变更瞬间目标对象可读名称（如 zhangsan (张三) / sys.user.initPassword）',
    operate_type        SMALLINT      NOT NULL DEFAULT 0 COMMENT '操作类型整型编码（严格对齐 OperateTypeEnum.code）',
    operator_user_id    BIGINT        NULL COMMENT '操作人用户ID',
    operator_user_name  VARCHAR(64)   NULL COMMENT '操作人账号/昵称快照',
    original_user_id    BIGINT        NULL COMMENT 'RunAs/代理前原始用户ID',
    run_as              TINYINT       NOT NULL DEFAULT 0 COMMENT '是否处于模拟/代理态（0否 1是）',
    changed_count       INT           NOT NULL DEFAULT 0 COMMENT '本次保留落盘的变更字段条目数',
    total_changed_count INT           NOT NULL DEFAULT 0 COMMENT '截断前实际发生变更的总条目数',
    truncated           TINYINT       NOT NULL DEFAULT 0 COMMENT '是否触发单值/条目/摘要截断（0否 1是）',
    change_summary      VARCHAR(512)  NOT NULL COMMENT '人类可读变更摘要',
    diff_items_json     MEDIUMTEXT    NOT NULL COMMENT '标准 List<AuditDiffItem> 结构化对比明细 JSON（含三道安全防线与双存译文）',
    extra_json          TEXT          NULL COMMENT '脱敏扩展元数据 JSON',
    occurred_at         DATETIME      NOT NULL COMMENT '业务线程冻结的变更发生时间',
    create_by           VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time         DATETIME      NOT NULL COMMENT '创建时间',
    update_time         DATETIME      NOT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_ext_diff_tenant_time (tenant_id, occurred_at),
    KEY idx_ext_diff_tenant_trace (tenant_id, trace_id),
    KEY idx_ext_diff_tenant_biz (tenant_id, biz_type, biz_id, occurred_at),
    KEY idx_ext_diff_tenant_operator (tenant_id, operator_user_name, occurred_at),
    KEY idx_ext_diff_occurred_at (occurred_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='字段级数据变更Diff审计表';

-- ----------------------------------------------------------------------------
-- ext-audit-diff 确定性菜单与按钮权限种子（60000 ~ 60001，挂于 4000 审计安全目录，platform_only=0）
-- ----------------------------------------------------------------------------

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 60000, 4000, 'C', '数据变更审计', 'ExtAuditDiff', '/ext/audit-diff', 'ext/audit-diff/index', NULL, NULL, 'Document',
       4, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 60000);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 60001, 60000, 'F', '变更审计查询', NULL, NULL, NULL, NULL, 'ext:audit-diff:list', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 60001);
