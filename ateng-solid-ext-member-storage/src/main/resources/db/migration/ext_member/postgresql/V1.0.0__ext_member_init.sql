-- ============================================================================
-- ext-member C 端会员底座 PostgreSQL 初始化脚本 (V1.0.0)
-- 独占 3 张租户隔离表与 66000 ~ 66205 确定性菜单权限种子（platform_only=0）
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_member_user (
    id               BIGINT       NOT NULL,
    tenant_id        BIGINT       NOT NULL DEFAULT 0,
    member_no        VARCHAR(64)  NOT NULL,
    phone            VARCHAR(128) NULL,
    nickname         VARCHAR(64)  NOT NULL,
    avatar_url       VARCHAR(512) NULL,
    gender           SMALLINT     NOT NULL DEFAULT 2,
    status           SMALLINT     NOT NULL DEFAULT 0,
    register_channel VARCHAR(32)  NOT NULL,
    last_login_time  TIMESTAMP    NULL,
    last_login_ip    VARCHAR(64)  NULL,
    remark           VARCHAR(500) NULL,
    create_by        VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    create_time      TIMESTAMP    NOT NULL,
    update_by        VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    update_time      TIMESTAMP    NOT NULL,
    deleted          BIGINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_mem_user_no ON ext_member_user (member_no);
CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_mem_user_phone_del ON ext_member_user (tenant_id, phone, deleted);
CREATE INDEX IF NOT EXISTS idx_ext_mem_user_tenant_status ON ext_member_user (tenant_id, status, create_time);

COMMENT ON TABLE ext_member_user IS 'C端会员主表（与sys_user物理隔离）';
COMMENT ON COLUMN ext_member_user.id IS '主键ID（雪花ID）';
COMMENT ON COLUMN ext_member_user.tenant_id IS '所属租户ID';
COMMENT ON COLUMN ext_member_user.member_no IS '会员编号（M+雪花ID，全局唯一）';
COMMENT ON COLUMN ext_member_user.phone IS '手机号（DeterministicEncryptTypeHandler 确定性密文，允许多行NULL）';
COMMENT ON COLUMN ext_member_user.nickname IS '会员昵称';
COMMENT ON COLUMN ext_member_user.avatar_url IS '头像相对对象键或外部HTTPS直链';
COMMENT ON COLUMN ext_member_user.gender IS '性别（0男 1女 2未知）';
COMMENT ON COLUMN ext_member_user.status IS '状态（0正常 1停用）';
COMMENT ON COLUMN ext_member_user.register_channel IS '注册渠道（WECHAT_MP / SMS / MOCK）';
COMMENT ON COLUMN ext_member_user.last_login_time IS '最近登录时间';
COMMENT ON COLUMN ext_member_user.last_login_ip IS '最近登录IP';
COMMENT ON COLUMN ext_member_user.remark IS '后台客服备注';
COMMENT ON COLUMN ext_member_user.deleted IS '逻辑删除标识';

CREATE TABLE IF NOT EXISTS ext_member_identity (
    id              BIGINT       NOT NULL,
    tenant_id       BIGINT       NOT NULL DEFAULT 0,
    member_id       BIGINT       NOT NULL,
    channel_type    VARCHAR(32)  NOT NULL,
    app_id          VARCHAR(64)  NOT NULL,
    open_id         VARCHAR(128) NOT NULL,
    union_id        VARCHAR(128) NULL,
    bound_time      TIMESTAMP    NOT NULL,
    last_login_time TIMESTAMP    NULL,
    create_by       VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    create_time     TIMESTAMP    NOT NULL,
    update_by       VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    update_time     TIMESTAMP    NOT NULL,
    PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_mem_id_open ON ext_member_identity (tenant_id, channel_type, app_id, open_id);
CREATE INDEX IF NOT EXISTS idx_ext_mem_id_member ON ext_member_identity (tenant_id, member_id);
CREATE INDEX IF NOT EXISTS idx_ext_mem_id_union ON ext_member_identity (tenant_id, union_id);

COMMENT ON TABLE ext_member_identity IS 'C端会员渠道身份绑定表（无软删物理表，禁存session_key）';
COMMENT ON COLUMN ext_member_identity.member_id IS '关联ext_member_user.id';
COMMENT ON COLUMN ext_member_identity.channel_type IS '渠道类型（WECHAT_MP / WECHAT_APP / APPLE / ALIPAY_MP）';
COMMENT ON COLUMN ext_member_identity.app_id IS '外部客户端AppID';
COMMENT ON COLUMN ext_member_identity.open_id IS '渠道应用下唯一OpenID';
COMMENT ON COLUMN ext_member_identity.union_id IS '跨应用联合UnionID';
COMMENT ON COLUMN ext_member_identity.bound_time IS '首次绑定时间';
COMMENT ON COLUMN ext_member_identity.last_login_time IS '最近经该身份登录时间';

CREATE TABLE IF NOT EXISTS ext_member_client (
    id                 BIGINT       NOT NULL,
    tenant_id          BIGINT       NOT NULL DEFAULT 0,
    channel_type       VARCHAR(32)  NOT NULL,
    client_name        VARCHAR(120) NOT NULL,
    app_id             VARCHAR(64)  NOT NULL,
    public_config_json TEXT         NOT NULL,
    secret_config_json TEXT         NOT NULL,
    secret_masked      VARCHAR(64)  NULL,
    platform_shared    SMALLINT     NOT NULL DEFAULT 0,
    is_default         SMALLINT     NOT NULL DEFAULT 0,
    status             SMALLINT     NOT NULL DEFAULT 0,
    remark             VARCHAR(500) NULL,
    version            INT          NOT NULL DEFAULT 0,
    create_by          VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    create_time        TIMESTAMP    NOT NULL,
    update_by          VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    update_time        TIMESTAMP    NOT NULL,
    deleted            BIGINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_mem_cli_ch_app_del ON ext_member_client (channel_type, app_id, deleted);
CREATE INDEX IF NOT EXISTS idx_ext_mem_cli_tenant_ch ON ext_member_client (tenant_id, channel_type, status, is_default);

COMMENT ON TABLE ext_member_client IS 'C端外部终端应用配置表';
COMMENT ON COLUMN ext_member_client.channel_type IS '渠道类型（首期 WECHAT_MP，创建后不可变）';
COMMENT ON COLUMN ext_member_client.client_name IS '终端应用显示名称';
COMMENT ON COLUMN ext_member_client.app_id IS '外部应用AppID（创建后不可变，全局未删唯一）';
COMMENT ON COLUMN ext_member_client.public_config_json IS '非敏感公开配置JSON';
COMMENT ON COLUMN ext_member_client.secret_config_json IS '严格加密密钥配置JSON（含appSecret，永不明文出网）';
COMMENT ON COLUMN ext_member_client.secret_masked IS '不可逆脱敏密钥快照';
COMMENT ON COLUMN ext_member_client.platform_shared IS '是否平台聚合共享（0否 1是，仅tenant_id=0允许设为1）';
COMMENT ON COLUMN ext_member_client.is_default IS '是否租户内同渠道默认应用（0否 1是）';
COMMENT ON COLUMN ext_member_client.status IS '状态（0启用 1停用）';
COMMENT ON COLUMN ext_member_client.version IS '乐观锁版本号';
COMMENT ON COLUMN ext_member_client.deleted IS '逻辑删除标识';

-- ----------------------------------------------------------------------------
-- ext-member 确定性菜单与按钮权限种子（66000 ~ 66205，全量 platform_only=0）
-- ----------------------------------------------------------------------------

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 66000, 0, 'M', '会员中心', 'ExtMember', '/ext/member', NULL, '/ext/member/users', NULL, 'UserRound',
       60, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 66000);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 66100, 66000, 'C', '会员管理', 'ExtMemberUsers', '/ext/member/users', 'ext/member/users/index', NULL, 'ext:member:user:list', 'Users',
       1, 0, 0, 1, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 66100);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 66101, 66100, 'F', '会员详情查询', NULL, NULL, NULL, NULL, 'ext:member:user:query', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 66101);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 66102, 66100, 'F', '会员编辑与启停', NULL, NULL, NULL, NULL, 'ext:member:user:update', NULL,
       2, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 66102);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 66103, 66100, 'F', '会员强退离线', NULL, NULL, NULL, NULL, 'ext:member:user:kickout', NULL,
       3, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 66103);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 66200, 66000, 'C', '终端应用配置', 'ExtMemberClients', '/ext/member/clients', 'ext/member/clients/index', NULL, 'ext:member:client:list', 'Smartphone',
       2, 0, 0, 1, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 66200);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 66201, 66200, 'F', '新增终端应用', NULL, NULL, NULL, NULL, 'ext:member:client:create', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 66201);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 66202, 66200, 'F', '编辑与启停应用', NULL, NULL, NULL, NULL, 'ext:member:client:update', NULL,
       2, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 66202);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 66203, 66200, 'F', '删除终端应用', NULL, NULL, NULL, NULL, 'ext:member:client:delete', NULL,
       3, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 66203);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 66204, 66200, 'F', '连通性探活', NULL, NULL, NULL, NULL, 'ext:member:client:probe', NULL,
       4, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 66204);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 66205, 66200, 'F', '生成小程序码', NULL, NULL, NULL, NULL, 'ext:member:client:qrcode', NULL,
       5, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 66205);
