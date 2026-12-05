-- ============================================================================
-- ateng-solid-ext-notice 扩展独立迁移脚本（PostgreSQL）
-- 兼容 PostgreSQL 15+/18 与 H2 2.2.224 (MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE)
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_notice (
    id                       BIGINT       NOT NULL,
    tenant_id                BIGINT       NOT NULL DEFAULT 0,
    title                    VARCHAR(200) NOT NULL,
    content                  TEXT         NOT NULL,
    notice_type              VARCHAR(32)  NOT NULL,
    level                    VARCHAR(32)  NOT NULL,
    status                   VARCHAR(32)  NOT NULL,
    target_type              VARCHAR(32)  NOT NULL,
    target_ids               TEXT         NULL,
    biz_url                  VARCHAR(255) NULL,
    publish_time             TIMESTAMP    NULL,
    revoke_time              TIMESTAMP    NULL,
    snapshot_recipient_count INT          NOT NULL DEFAULT 0,
    fail_reason              VARCHAR(500) NULL,
    publish_user_id          BIGINT       NULL,
    publish_user_name        VARCHAR(64)  NULL,
    create_by                VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    create_time              TIMESTAMP    NOT NULL,
    update_by                VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    update_time              TIMESTAMP    NOT NULL,
    deleted                  BIGINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);
CREATE INDEX IF NOT EXISTS idx_ext_notice_tenant_status_time ON ext_notice (tenant_id, status, publish_time);
CREATE INDEX IF NOT EXISTS idx_ext_notice_schedule_scan ON ext_notice (deleted, status, publish_time);
CREATE INDEX IF NOT EXISTS idx_ext_notice_tenant_type_level ON ext_notice (tenant_id, notice_type, level);
COMMENT ON TABLE ext_notice IS '通知公告与站内信主表';
COMMENT ON COLUMN ext_notice.id IS '主键ID（雪花ID）';
COMMENT ON COLUMN ext_notice.tenant_id IS '所属租户ID';
COMMENT ON COLUMN ext_notice.title IS '通知标题';
COMMENT ON COLUMN ext_notice.content IS '通知纯文本正文';
COMMENT ON COLUMN ext_notice.notice_type IS '通知体裁（ANNOUNCEMENT公告 / MESSAGE站内信）';
COMMENT ON COLUMN ext_notice.level IS '重要程度（NORMAL普通 / IMPORTANT重要 / URGENT紧急）';
COMMENT ON COLUMN ext_notice.status IS '生命周期状态（DRAFT草稿 / SCHEDULED待发布 / PUBLISHED已发布 / REVOKED已撤回）';
COMMENT ON COLUMN ext_notice.target_type IS '投递范围（ALL全员 / DEPT部门 / ROLE角色 / USER指定人员）';
COMMENT ON COLUMN ext_notice.target_ids IS '有序序列化目标ID集合JSON数组';
COMMENT ON COLUMN ext_notice.biz_url IS '可选站内跳转相对路径';
COMMENT ON COLUMN ext_notice.publish_time IS '计划/实际发布时间';
COMMENT ON COLUMN ext_notice.revoke_time IS '撤回时间（不可逆终态）';
COMMENT ON COLUMN ext_notice.snapshot_recipient_count IS '发布瞬间目标基数快照';
COMMENT ON COLUMN ext_notice.fail_reason IS '定时发布触发异常或超限退回草稿原因';
COMMENT ON COLUMN ext_notice.publish_user_id IS '发布人用户ID快照';
COMMENT ON COLUMN ext_notice.publish_user_name IS '发布人账号/名称冗余快照';
COMMENT ON COLUMN ext_notice.deleted IS '逻辑删除标识（0未删除，删除后回填主键ID）';

CREATE TABLE IF NOT EXISTS ext_notice_receipt (
    id          BIGINT    NOT NULL,
    tenant_id   BIGINT    NOT NULL DEFAULT 0,
    notice_id   BIGINT    NOT NULL,
    user_id     BIGINT    NOT NULL,
    is_read     SMALLINT  NOT NULL DEFAULT 0,
    read_time   TIMESTAMP NULL,
    is_hidden   SMALLINT  NOT NULL DEFAULT 0,
    hidden_time TIMESTAMP NULL,
    create_time TIMESTAMP NOT NULL,
    update_time TIMESTAMP NOT NULL,
    PRIMARY KEY (id)
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_notice_receipt_pair ON ext_notice_receipt (tenant_id, notice_id, user_id);
CREATE INDEX IF NOT EXISTS idx_ext_notice_receipt_user ON ext_notice_receipt (tenant_id, user_id, is_hidden, is_read);
CREATE INDEX IF NOT EXISTS idx_ext_notice_receipt_notice ON ext_notice_receipt (tenant_id, notice_id, is_read);
COMMENT ON TABLE ext_notice_receipt IS '通知阅读与个人隐藏回执表';
COMMENT ON COLUMN ext_notice_receipt.is_read IS '是否已读（0未读 1已读）';
COMMENT ON COLUMN ext_notice_receipt.is_hidden IS '个人收件箱是否隐藏（0显示 1隐藏，不伪造已读）';

-- ----------------------------------------------------------------------------
-- ext-notice 确定性菜单与按钮权限种子（52000 ~ 52006，允许进入租户套餐）
-- ----------------------------------------------------------------------------

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 52000, 2000, 'C', '通知公告', 'ExtNotice', '/ext/notice', 'ext/notice/index', NULL, NULL, 'Bell',
       4, 0, 0, 1, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 52000);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 52001, 52000, 'F', '通知查询', NULL, NULL, NULL, NULL, 'ext:notice:list', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 52001);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 52002, 52000, 'F', '通知新增', NULL, NULL, NULL, NULL, 'ext:notice:create', NULL,
       2, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 52002);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 52003, 52000, 'F', '通知编辑', NULL, NULL, NULL, NULL, 'ext:notice:update', NULL,
       3, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 52003);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 52004, 52000, 'F', '通知发布', NULL, NULL, NULL, NULL, 'ext:notice:publish', NULL,
       4, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 52004);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 52005, 52000, 'F', '通知撤回', NULL, NULL, NULL, NULL, 'ext:notice:revoke', NULL,
       5, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 52005);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 52006, 52000, 'F', '通知删除', NULL, NULL, NULL, NULL, 'ext:notice:delete', NULL,
       6, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 52006);
