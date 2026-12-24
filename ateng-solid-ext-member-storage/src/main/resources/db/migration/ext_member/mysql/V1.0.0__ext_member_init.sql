-- ============================================================================
-- ext-member C 端会员底座 MySQL 初始化脚本 (V1.0.0)
-- 独占 3 张租户隔离表与 66000 ~ 66205 确定性菜单权限种子（platform_only=0）
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_member_user (
    id               BIGINT       NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id        BIGINT       NOT NULL DEFAULT 0 COMMENT '所属租户ID',
    member_no        VARCHAR(64)  NOT NULL COMMENT '会员编号（M+雪花ID，全局唯一）',
    phone            VARCHAR(128) NULL COMMENT '手机号（DeterministicEncryptTypeHandler 确定性密文，允许多行NULL）',
    nickname         VARCHAR(64)  NOT NULL COMMENT '会员昵称',
    avatar_url       VARCHAR(512) NULL COMMENT '头像相对对象键或外部HTTPS直链',
    gender           TINYINT      NOT NULL DEFAULT 2 COMMENT '性别（0男 1女 2未知）',
    status           TINYINT      NOT NULL DEFAULT 0 COMMENT '状态（0正常 1停用）',
    register_channel VARCHAR(32)  NOT NULL COMMENT '注册渠道（WECHAT_MP / SMS / MOCK）',
    last_login_time  DATETIME     NULL COMMENT '最近登录时间',
    last_login_ip    VARCHAR(64)  NULL COMMENT '最近登录IP',
    remark           VARCHAR(500) NULL COMMENT '后台客服备注',
    create_by        VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time      DATETIME     NOT NULL COMMENT '创建时间',
    update_by        VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time      DATETIME     NOT NULL COMMENT '更新时间',
    deleted          BIGINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除标识',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_mem_user_no (member_no),
    UNIQUE KEY uk_ext_mem_user_phone_del (tenant_id, phone, deleted),
    KEY idx_ext_mem_user_tenant_status (tenant_id, status, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='C端会员主表（与sys_user物理隔离）';

CREATE TABLE IF NOT EXISTS ext_member_identity (
    id              BIGINT       NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id       BIGINT       NOT NULL DEFAULT 0 COMMENT '所属租户ID',
    member_id       BIGINT       NOT NULL COMMENT '关联ext_member_user.id',
    channel_type    VARCHAR(32)  NOT NULL COMMENT '渠道类型（WECHAT_MP / WECHAT_APP / APPLE / ALIPAY_MP）',
    app_id          VARCHAR(64)  NOT NULL COMMENT '外部客户端AppID',
    open_id         VARCHAR(128) NOT NULL COMMENT '渠道应用下唯一OpenID',
    union_id        VARCHAR(128) NULL COMMENT '跨应用联合UnionID',
    bound_time      DATETIME     NOT NULL COMMENT '首次绑定时间',
    last_login_time DATETIME     NULL COMMENT '最近经该身份登录时间',
    create_by       VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time     DATETIME     NOT NULL COMMENT '创建时间',
    update_by       VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time     DATETIME     NOT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_mem_id_open (tenant_id, channel_type, app_id, open_id),
    KEY idx_ext_mem_id_member (tenant_id, member_id),
    KEY idx_ext_mem_id_union (tenant_id, union_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='C端会员渠道身份绑定表（无软删物理表，禁存session_key）';

CREATE TABLE IF NOT EXISTS ext_member_client (
    id                 BIGINT       NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id          BIGINT       NOT NULL DEFAULT 0 COMMENT '所属租户ID',
    channel_type       VARCHAR(32)  NOT NULL COMMENT '渠道类型（首期 WECHAT_MP，创建后不可变）',
    client_name        VARCHAR(120) NOT NULL COMMENT '终端应用显示名称',
    app_id             VARCHAR(64)  NOT NULL COMMENT '外部应用AppID（创建后不可变，全局未删唯一）',
    public_config_json TEXT         NOT NULL COMMENT '非敏感公开配置JSON（预留扩展参数）',
    secret_config_json TEXT         NOT NULL COMMENT '严格加密密钥配置JSON（含appSecret，永不明文出网）',
    secret_masked      VARCHAR(64)  NULL COMMENT '不可逆脱敏密钥快照（如 ab12****ef89）',
    platform_shared    TINYINT      NOT NULL DEFAULT 0 COMMENT '是否平台聚合共享（0否 1是，仅tenant_id=0允许设为1）',
    is_default         TINYINT      NOT NULL DEFAULT 0 COMMENT '是否租户内同渠道默认应用（0否 1是）',
    status             TINYINT      NOT NULL DEFAULT 0 COMMENT '状态（0启用 1停用）',
    remark             VARCHAR(500) NULL COMMENT '备注说明',
    version            INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    create_by          VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time        DATETIME     NOT NULL COMMENT '创建时间',
    update_by          VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time        DATETIME     NOT NULL COMMENT '更新时间',
    deleted            BIGINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除标识（存在关联身份绑定禁止删除）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_mem_cli_ch_app_del (channel_type, app_id, deleted),
    KEY idx_ext_mem_cli_tenant_ch (tenant_id, channel_type, status, is_default)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='C端外部终端应用配置表';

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
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 66000);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 66100, 66000, 'C', '会员管理', 'ExtMemberUsers', '/ext/member/users', 'ext/member/users/index', NULL, 'ext:member:user:list', 'Users',
       1, 0, 0, 1, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 66100);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 66101, 66100, 'F', '会员详情查询', NULL, NULL, NULL, NULL, 'ext:member:user:query', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 66101);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 66102, 66100, 'F', '会员编辑与启停', NULL, NULL, NULL, NULL, 'ext:member:user:update', NULL,
       2, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 66102);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 66103, 66100, 'F', '会员强退离线', NULL, NULL, NULL, NULL, 'ext:member:user:kickout', NULL,
       3, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 66103);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 66200, 66000, 'C', '终端应用配置', 'ExtMemberClients', '/ext/member/clients', 'ext/member/clients/index', NULL, 'ext:member:client:list', 'Smartphone',
       2, 0, 0, 1, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 66200);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 66201, 66200, 'F', '新增终端应用', NULL, NULL, NULL, NULL, 'ext:member:client:create', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 66201);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 66202, 66200, 'F', '编辑与启停应用', NULL, NULL, NULL, NULL, 'ext:member:client:update', NULL,
       2, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 66202);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 66203, 66200, 'F', '删除终端应用', NULL, NULL, NULL, NULL, 'ext:member:client:delete', NULL,
       3, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 66203);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 66204, 66200, 'F', '连通性探活', NULL, NULL, NULL, NULL, 'ext:member:client:probe', NULL,
       4, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 66204);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 66205, 66200, 'F', '生成小程序码', NULL, NULL, NULL, NULL, 'ext:member:client:qrcode', NULL,
       5, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 66205);
