-- ============================================================================
-- ext-audit-diff 字段级数据变更 Diff 审计 PostgreSQL 初始化脚本 (V1.0.0)
-- 独占只读单表 ext_audit_diff（行级多租户隔离）与 60000 ~ 60001 确定性菜单权限种子
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_audit_diff (
    id                  BIGINT        NOT NULL,
    tenant_id           BIGINT        NOT NULL DEFAULT 0,
    trace_id            VARCHAR(64)   NULL,
    biz_type            VARCHAR(64)   NOT NULL,
    biz_name            VARCHAR(64)   NOT NULL,
    biz_id              VARCHAR(64)   NOT NULL,
    biz_label           VARCHAR(128)  NULL,
    operate_type        SMALLINT      NOT NULL DEFAULT 0,
    operator_user_id    BIGINT        NULL,
    operator_user_name  VARCHAR(64)   NULL,
    original_user_id    BIGINT        NULL,
    run_as              SMALLINT      NOT NULL DEFAULT 0,
    changed_count       INT           NOT NULL DEFAULT 0,
    total_changed_count INT           NOT NULL DEFAULT 0,
    truncated           SMALLINT      NOT NULL DEFAULT 0,
    change_summary      VARCHAR(512)  NOT NULL,
    diff_items_json     TEXT          NOT NULL,
    extra_json          TEXT          NULL,
    occurred_at         TIMESTAMP     NOT NULL,
    create_by           VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM',
    create_time         TIMESTAMP     NOT NULL,
    update_time         TIMESTAMP     NOT NULL,
    PRIMARY KEY (id)
);

CREATE INDEX IF NOT EXISTS idx_ext_diff_tenant_time ON ext_audit_diff (tenant_id, occurred_at);
CREATE INDEX IF NOT EXISTS idx_ext_diff_tenant_trace ON ext_audit_diff (tenant_id, trace_id);
CREATE INDEX IF NOT EXISTS idx_ext_diff_tenant_biz ON ext_audit_diff (tenant_id, biz_type, biz_id, occurred_at);
CREATE INDEX IF NOT EXISTS idx_ext_diff_tenant_operator ON ext_audit_diff (tenant_id, operator_user_name, occurred_at);
CREATE INDEX IF NOT EXISTS idx_ext_diff_occurred_at ON ext_audit_diff (occurred_at);

COMMENT ON TABLE ext_audit_diff IS '字段级数据变更Diff审计表';
COMMENT ON COLUMN ext_audit_diff.id IS '主键ID（雪花ID）';
COMMENT ON COLUMN ext_audit_diff.tenant_id IS '记录归属租户ID（平台共享表固定0，个人中心固定用户ownerTenantId，其余为工作租户ID）';
COMMENT ON COLUMN ext_audit_diff.trace_id IS '全链路追踪ID（允许为空；1:N共享同一trace_id，禁止建唯一键）';
COMMENT ON COLUMN ext_audit_diff.biz_type IS '业务对象类型编码（如 sys_user / sys_role / sys_config）';
COMMENT ON COLUMN ext_audit_diff.biz_name IS '业务对象中文名称（如 用户 / 角色 / 系统参数）';
COMMENT ON COLUMN ext_audit_diff.biz_id IS '业务主键字符串（如雪花ID字符串）';
COMMENT ON COLUMN ext_audit_diff.biz_label IS '变更瞬间目标对象可读名称（如 zhangsan (张三) / sys.user.initPassword）';
COMMENT ON COLUMN ext_audit_diff.operate_type IS '操作类型整型编码（严格对齐 OperateTypeEnum.code）';
COMMENT ON COLUMN ext_audit_diff.operator_user_id IS '操作人用户ID';
COMMENT ON COLUMN ext_audit_diff.operator_user_name IS '操作人账号/昵称快照';
COMMENT ON COLUMN ext_audit_diff.original_user_id IS 'RunAs/代理前原始用户ID';
COMMENT ON COLUMN ext_audit_diff.run_as IS '是否处于模拟/代理态（0否 1是）';
COMMENT ON COLUMN ext_audit_diff.changed_count IS '本次保留落盘的变更字段条目数';
COMMENT ON COLUMN ext_audit_diff.total_changed_count IS '截断前实际发生变更的总条目数';
COMMENT ON COLUMN ext_audit_diff.truncated IS '是否触发单值/条目/摘要截断（0否 1是）';
COMMENT ON COLUMN ext_audit_diff.change_summary IS '人类可读变更摘要';
COMMENT ON COLUMN ext_audit_diff.diff_items_json IS '标准 List<AuditDiffItem> 结构化对比明细 JSON（含三道安全防线与双存译文）';
COMMENT ON COLUMN ext_audit_diff.extra_json IS '脱敏扩展元数据 JSON';
COMMENT ON COLUMN ext_audit_diff.occurred_at IS '业务线程冻结的变更发生时间';
COMMENT ON COLUMN ext_audit_diff.create_by IS '创建人';
COMMENT ON COLUMN ext_audit_diff.create_time IS '创建时间';
COMMENT ON COLUMN ext_audit_diff.update_time IS '更新时间';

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
