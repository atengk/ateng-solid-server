-- ============================================================================
-- ateng-solid-ext-notice 扩展独立迁移脚本（MySQL）
-- 兼容 MySQL 8.4 LTS 与 H2 2.2.224 (MODE=MySQL;DATABASE_TO_LOWER=TRUE)
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_notice (
    id                       BIGINT       NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id                BIGINT       NOT NULL DEFAULT 0 COMMENT '所属租户ID',
    title                    VARCHAR(200) NOT NULL COMMENT '通知标题',
    content                  TEXT         NOT NULL COMMENT '通知纯文本正文',
    notice_type              VARCHAR(32)  NOT NULL COMMENT '通知体裁（ANNOUNCEMENT公告 / MESSAGE站内信）',
    level                    VARCHAR(32)  NOT NULL COMMENT '重要程度（NORMAL普通 / IMPORTANT重要 / URGENT紧急）',
    status                   VARCHAR(32)  NOT NULL COMMENT '生命周期状态（DRAFT草稿 / SCHEDULED待发布 / PUBLISHED已发布 / REVOKED已撤回）',
    target_type              VARCHAR(32)  NOT NULL COMMENT '投递范围（ALL全员 / DEPT部门 / ROLE角色 / USER指定人员）',
    target_ids               TEXT         NULL COMMENT '有序序列化目标ID集合JSON数组',
    biz_url                  VARCHAR(255) NULL COMMENT '可选站内跳转相对路径',
    publish_time             DATETIME     NULL COMMENT '计划/实际发布时间',
    revoke_time              DATETIME     NULL COMMENT '撤回时间（不可逆终态）',
    snapshot_recipient_count INT          NOT NULL DEFAULT 0 COMMENT '发布瞬间目标基数快照',
    fail_reason              VARCHAR(500) NULL COMMENT '定时发布触发异常或超限退回草稿原因',
    publish_user_id          BIGINT       NULL COMMENT '发布人用户ID快照',
    publish_user_name        VARCHAR(64)  NULL COMMENT '发布人账号/名称冗余快照',
    create_by                VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time              DATETIME     NOT NULL COMMENT '创建时间',
    update_by                VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time              DATETIME     NOT NULL COMMENT '更新时间',
    deleted                  BIGINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除标识（0未删除，删除后回填主键ID）',
    PRIMARY KEY (id),
    KEY idx_ext_notice_tenant_status_time (tenant_id, status, publish_time),
    KEY idx_ext_notice_schedule_scan (deleted, status, publish_time),
    KEY idx_ext_notice_tenant_type_level (tenant_id, notice_type, level)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='通知公告与站内信主表';

CREATE TABLE IF NOT EXISTS ext_notice_receipt (
    id          BIGINT   NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id   BIGINT   NOT NULL DEFAULT 0 COMMENT '所属租户ID',
    notice_id   BIGINT   NOT NULL COMMENT '通知主键ID',
    user_id     BIGINT   NOT NULL COMMENT '接收人用户ID',
    is_read     TINYINT  NOT NULL DEFAULT 0 COMMENT '是否已读（0未读 1已读）',
    read_time   DATETIME NULL COMMENT '首次已读时间',
    is_hidden   TINYINT  NOT NULL DEFAULT 0 COMMENT '个人收件箱是否隐藏（0显示 1隐藏，不伪造已读）',
    hidden_time DATETIME NULL COMMENT '个人隐藏时间',
    create_time DATETIME NOT NULL COMMENT '创建时间',
    update_time DATETIME NOT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_notice_receipt_pair (tenant_id, notice_id, user_id),
    KEY idx_ext_notice_receipt_user (tenant_id, user_id, is_hidden, is_read),
    KEY idx_ext_notice_receipt_notice (tenant_id, notice_id, is_read)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='通知阅读与个人隐藏回执表';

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
       'SYSTEM', NOW(), 'SYSTEM', NOW(), 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 52000);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 52001, 52000, 'F', '通知查询', NULL, NULL, NULL, NULL, 'ext:notice:list', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', NOW(), 'SYSTEM', NOW(), 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 52001);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 52002, 52000, 'F', '通知新增', NULL, NULL, NULL, NULL, 'ext:notice:create', NULL,
       2, 0, 0, 0, 0, 0,
       'SYSTEM', NOW(), 'SYSTEM', NOW(), 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 52002);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 52003, 52000, 'F', '通知编辑', NULL, NULL, NULL, NULL, 'ext:notice:update', NULL,
       3, 0, 0, 0, 0, 0,
       'SYSTEM', NOW(), 'SYSTEM', NOW(), 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 52003);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 52004, 52000, 'F', '通知发布', NULL, NULL, NULL, NULL, 'ext:notice:publish', NULL,
       4, 0, 0, 0, 0, 0,
       'SYSTEM', NOW(), 'SYSTEM', NOW(), 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 52004);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 52005, 52000, 'F', '通知撤回', NULL, NULL, NULL, NULL, 'ext:notice:revoke', NULL,
       5, 0, 0, 0, 0, 0,
       'SYSTEM', NOW(), 'SYSTEM', NOW(), 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 52005);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 52006, 52000, 'F', '通知删除', NULL, NULL, NULL, NULL, 'ext:notice:delete', NULL,
       6, 0, 0, 0, 0, 0,
       'SYSTEM', NOW(), 'SYSTEM', NOW(), 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 52006);
