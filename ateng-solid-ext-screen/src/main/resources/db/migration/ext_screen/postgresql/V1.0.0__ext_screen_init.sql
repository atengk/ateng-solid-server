-- ============================================================================
-- ateng-solid-ext-screen 初始化建表与确定性菜单种子（PostgreSQL 15+/18 & H2 PG 模式）
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_screen (
    id                    BIGINT        NOT NULL,
    tenant_id             BIGINT        NOT NULL DEFAULT 0,
    screen_name           VARCHAR(120)  NOT NULL,
    screen_code           VARCHAR(64)   NOT NULL,
    description           VARCHAR(500)  NULL,
    status                VARCHAR(32)   NOT NULL DEFAULT 'DRAFT',
    canvas_width          INT           NOT NULL DEFAULT 1920,
    canvas_height         INT           NOT NULL DEFAULT 1080,
    theme_code            VARCHAR(64)   NOT NULL DEFAULT 'ateng-screen-dark',
    draft_schema_json     TEXT          NOT NULL,
    published_schema_json TEXT          NULL,
    draft_version         INT           NOT NULL DEFAULT 1,
    published_version     INT           NOT NULL DEFAULT 0,
    published_time        TIMESTAMP     NULL,
    version               INT           NOT NULL DEFAULT 0,
    create_by             VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM',
    create_time           TIMESTAMP     NOT NULL,
    update_by             VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM',
    update_time           TIMESTAMP     NOT NULL,
    deleted               BIGINT        NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_screen_code_deleted ON ext_screen (tenant_id, screen_code, deleted);
CREATE INDEX IF NOT EXISTS idx_ext_screen_tenant_status ON ext_screen (tenant_id, status);

COMMENT ON TABLE ext_screen IS '实时数据大屏主表';
COMMENT ON COLUMN ext_screen.id IS '主键ID（雪花ID）';
COMMENT ON COLUMN ext_screen.tenant_id IS '所属租户ID（0为平台默认租户）';
COMMENT ON COLUMN ext_screen.screen_name IS '大屏名称';
COMMENT ON COLUMN ext_screen.screen_code IS '大屏编码（租户内唯一）';
COMMENT ON COLUMN ext_screen.description IS '大屏描述';
COMMENT ON COLUMN ext_screen.status IS '生命周期状态（DRAFT草稿 / PUBLISHED已发布 / OFFLINE已下线）';
COMMENT ON COLUMN ext_screen.canvas_width IS '基准设计宽度（px）';
COMMENT ON COLUMN ext_screen.canvas_height IS '基准设计高度（px）';
COMMENT ON COLUMN ext_screen.theme_code IS '画布主题标识';
COMMENT ON COLUMN ext_screen.draft_schema_json IS '草稿画布结构JSON（<=512KB）';
COMMENT ON COLUMN ext_screen.published_schema_json IS '已发布快照画布JSON（与草稿物理隔离）';
COMMENT ON COLUMN ext_screen.draft_version IS '草稿递增版本号';
COMMENT ON COLUMN ext_screen.published_version IS '已发布版本号（0表示尚未发布）';
COMMENT ON COLUMN ext_screen.published_time IS '最近一次发布时间';
COMMENT ON COLUMN ext_screen.version IS '乐观锁版本号';
COMMENT ON COLUMN ext_screen.create_by IS '创建人';
COMMENT ON COLUMN ext_screen.create_time IS '创建时间';
COMMENT ON COLUMN ext_screen.update_by IS '更新人';
COMMENT ON COLUMN ext_screen.update_time IS '更新时间';
COMMENT ON COLUMN ext_screen.deleted IS '逻辑删除标识（0未删除，删除后回填主键ID）';

CREATE TABLE IF NOT EXISTS ext_screen_share (
    id                BIGINT       NOT NULL,
    tenant_id         BIGINT       NOT NULL DEFAULT 0,
    screen_id         BIGINT       NOT NULL,
    share_name        VARCHAR(120) NOT NULL,
    token_hash        CHAR(64)     NOT NULL,
    token_prefix      VARCHAR(24)  NOT NULL,
    passcode_required SMALLINT     NOT NULL DEFAULT 0,
    passcode_hash     VARCHAR(128) NULL,
    expire_time       TIMESTAMP    NULL,
    revoked           SMALLINT     NOT NULL DEFAULT 0,
    last_access_time  TIMESTAMP    NULL,
    create_by         VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    create_time       TIMESTAMP    NOT NULL,
    update_by         VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    update_time       TIMESTAMP    NOT NULL,
    deleted           BIGINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_screen_share_hash_deleted ON ext_screen_share (token_hash, deleted);
CREATE INDEX IF NOT EXISTS idx_ext_screen_share_screen ON ext_screen_share (tenant_id, screen_id, revoked);

COMMENT ON TABLE ext_screen_share IS '大屏免登录受控投屏分享表';
COMMENT ON COLUMN ext_screen_share.id IS '主键ID（雪花ID）';
COMMENT ON COLUMN ext_screen_share.tenant_id IS '所属租户ID';
COMMENT ON COLUMN ext_screen_share.screen_id IS '关联大屏ID';
COMMENT ON COLUMN ext_screen_share.share_name IS '投屏分享名称';
COMMENT ON COLUMN ext_screen_share.token_hash IS '投屏令牌SHA-256单向哈希（十六进制64位）';
COMMENT ON COLUMN ext_screen_share.token_prefix IS '脱敏展示前缀（如scr_ab12****）';
COMMENT ON COLUMN ext_screen_share.passcode_required IS '是否需要查看口令（0否 1是）';
COMMENT ON COLUMN ext_screen_share.passcode_hash IS '加盐口令单向哈希（PasswordEncoder加密）';
COMMENT ON COLUMN ext_screen_share.expire_time IS '过期时间（NULL表示永不过期）';
COMMENT ON COLUMN ext_screen_share.revoked IS '是否已手动撤销（0正常 1已撤销）';
COMMENT ON COLUMN ext_screen_share.last_access_time IS '最近一次解锁访问时间（仅unlock阶段更新）';
COMMENT ON COLUMN ext_screen_share.create_by IS '创建人';
COMMENT ON COLUMN ext_screen_share.create_time IS '创建时间';
COMMENT ON COLUMN ext_screen_share.update_by IS '更新人';
COMMENT ON COLUMN ext_screen_share.update_time IS '更新时间';
COMMENT ON COLUMN ext_screen_share.deleted IS '逻辑删除标识（0未删除，删除后回填主键ID）';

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
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 56000);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 56001, 56000, 'F', '大屏查询', NULL, NULL, NULL, NULL, 'ext:screen:list', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 56001);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 56002, 56000, 'F', '大屏新建', NULL, NULL, NULL, NULL, 'ext:screen:create', NULL,
       2, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 56002);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 56003, 56000, 'F', '大屏编辑', NULL, NULL, NULL, NULL, 'ext:screen:update', NULL,
       3, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 56003);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 56004, 56000, 'F', '画布编排设计', NULL, NULL, NULL, NULL, 'ext:screen:design', NULL,
       4, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 56004);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 56005, 56000, 'F', '发布与下线', NULL, NULL, NULL, NULL, 'ext:screen:publish', NULL,
       5, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 56005);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 56006, 56000, 'F', '大屏删除', NULL, NULL, NULL, NULL, 'ext:screen:delete', NULL,
       6, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 56006);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 56007, 56000, 'F', '投屏分享治理', NULL, NULL, NULL, NULL, 'ext:screen:share', NULL,
       7, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 56007);
