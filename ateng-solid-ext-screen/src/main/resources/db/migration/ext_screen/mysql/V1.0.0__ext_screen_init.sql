-- ============================================================================
-- ateng-solid-ext-screen 初始化建表与确定性菜单种子（MySQL 8.x & H2 MySQL 模式）
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_screen (
    id                    BIGINT        NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id             BIGINT        NOT NULL DEFAULT 0 COMMENT '所属租户ID（0为平台默认租户）',
    screen_name           VARCHAR(120)  NOT NULL COMMENT '大屏名称',
    screen_code           VARCHAR(64)   NOT NULL COMMENT '大屏编码（租户内唯一）',
    description           VARCHAR(500)  NULL COMMENT '大屏描述',
    status                VARCHAR(32)   NOT NULL DEFAULT 'DRAFT' COMMENT '生命周期状态（DRAFT草稿 / PUBLISHED已发布 / OFFLINE已下线）',
    canvas_width          INT           NOT NULL DEFAULT 1920 COMMENT '基准设计宽度（px）',
    canvas_height         INT           NOT NULL DEFAULT 1080 COMMENT '基准设计高度（px）',
    theme_code            VARCHAR(64)   NOT NULL DEFAULT 'ateng-screen-dark' COMMENT '画布主题标识',
    draft_schema_json     MEDIUMTEXT    NOT NULL COMMENT '草稿画布结构JSON（<=512KB）',
    published_schema_json MEDIUMTEXT    NULL COMMENT '已发布快照画布JSON（与草稿物理隔离）',
    draft_version         INT           NOT NULL DEFAULT 1 COMMENT '草稿递增版本号',
    published_version     INT           NOT NULL DEFAULT 0 COMMENT '已发布版本号（0表示尚未发布）',
    published_time        DATETIME      NULL COMMENT '最近一次发布时间',
    version               INT           NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    create_by             VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time           DATETIME      NOT NULL COMMENT '创建时间',
    update_by             VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time           DATETIME      NOT NULL COMMENT '更新时间',
    deleted               BIGINT        NOT NULL DEFAULT 0 COMMENT '逻辑删除标识（0未删除，删除后回填主键ID）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_screen_code_deleted (tenant_id, screen_code, deleted),
    KEY idx_ext_screen_tenant_status (tenant_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='实时数据大屏主表';

CREATE TABLE IF NOT EXISTS ext_screen_share (
    id                BIGINT       NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id         BIGINT       NOT NULL DEFAULT 0 COMMENT '所属租户ID',
    screen_id         BIGINT       NOT NULL COMMENT '关联大屏ID',
    share_name        VARCHAR(120) NOT NULL COMMENT '投屏分享名称',
    token_hash        CHAR(64)     NOT NULL COMMENT '投屏令牌SHA-256单向哈希（十六进制64位）',
    token_prefix      VARCHAR(24)  NOT NULL COMMENT '脱敏展示前缀（如scr_ab12****）',
    passcode_required TINYINT      NOT NULL DEFAULT 0 COMMENT '是否需要查看口令（0否 1是）',
    passcode_hash     VARCHAR(128) NULL COMMENT '加盐口令单向哈希（PasswordEncoder加密）',
    expire_time       DATETIME     NULL COMMENT '过期时间（NULL表示永不过期）',
    revoked           TINYINT      NOT NULL DEFAULT 0 COMMENT '是否已手动撤销（0正常 1已撤销）',
    last_access_time  DATETIME     NULL COMMENT '最近一次解锁访问时间（仅unlock阶段更新）',
    create_by         VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time       DATETIME     NOT NULL COMMENT '创建时间',
    update_by         VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time       DATETIME     NOT NULL COMMENT '更新时间',
    deleted           BIGINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除标识（0未删除，删除后回填主键ID）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_screen_share_hash_deleted (token_hash, deleted),
    KEY idx_ext_screen_share_screen (tenant_id, screen_id, revoked)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='大屏免登录受控投屏分享表';

-- ----------------------------------------------------------------------------
-- ext-screen 确定性菜单与按钮权限种子（56000 ~ 56007，挂于 2000 基础配置目录，platform_only=0）
-- ----------------------------------------------------------------------------

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 56000, 2000, 'C', '实时大屏', 'ExtScreen', '/ext/screen', 'ext/screen/index', NULL, NULL, 'Monitor',
       7, 0, 0, 1, 0, 0,
       'SYSTEM', NOW(), 'SYSTEM', NOW(), 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 56000);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 56001, 56000, 'F', '大屏查询', NULL, NULL, NULL, NULL, 'ext:screen:list', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', NOW(), 'SYSTEM', NOW(), 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 56001);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 56002, 56000, 'F', '大屏新建', NULL, NULL, NULL, NULL, 'ext:screen:create', NULL,
       2, 0, 0, 0, 0, 0,
       'SYSTEM', NOW(), 'SYSTEM', NOW(), 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 56002);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 56003, 56000, 'F', '大屏编辑', NULL, NULL, NULL, NULL, 'ext:screen:update', NULL,
       3, 0, 0, 0, 0, 0,
       'SYSTEM', NOW(), 'SYSTEM', NOW(), 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 56003);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 56004, 56000, 'F', '画布编排设计', NULL, NULL, NULL, NULL, 'ext:screen:design', NULL,
       4, 0, 0, 0, 0, 0,
       'SYSTEM', NOW(), 'SYSTEM', NOW(), 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 56004);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 56005, 56000, 'F', '发布与下线', NULL, NULL, NULL, NULL, 'ext:screen:publish', NULL,
       5, 0, 0, 0, 0, 0,
       'SYSTEM', NOW(), 'SYSTEM', NOW(), 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 56005);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 56006, 56000, 'F', '大屏删除', NULL, NULL, NULL, NULL, 'ext:screen:delete', NULL,
       6, 0, 0, 0, 0, 0,
       'SYSTEM', NOW(), 'SYSTEM', NOW(), 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 56006);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 56007, 56000, 'F', '投屏分享治理', NULL, NULL, NULL, NULL, 'ext:screen:share', NULL,
       7, 0, 0, 0, 0, 0,
       'SYSTEM', NOW(), 'SYSTEM', NOW(), 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 56007);
