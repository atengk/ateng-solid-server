-- ============================================================================
-- ateng-solid-ext-auth-mfa 初始化建表与确定性菜单种子脚本（PostgreSQL 15+/18 & H2 PG 模式）
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_user_mfa (
    id                        BIGINT       NOT NULL,
    tenant_id                 BIGINT       NOT NULL DEFAULT 0,
    user_id                   BIGINT       NOT NULL,
    totp_secret               VARCHAR(255) NOT NULL,
    totp_algorithm            VARCHAR(16)  NOT NULL DEFAULT 'SHA1',
    totp_digits               INT          NOT NULL DEFAULT 6,
    totp_period               INT          NOT NULL DEFAULT 30,
    bound_time                TIMESTAMP    NOT NULL,
    last_verified_time        TIMESTAMP    NULL,
    recovery_regenerated_time TIMESTAMP    NULL,
    create_by                 VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    create_time               TIMESTAMP    NOT NULL,
    update_by                 VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    update_time               TIMESTAMP    NOT NULL,
    deleted                   BIGINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_user_mfa_user_deleted
    ON ext_user_mfa (tenant_id, user_id, deleted);

COMMENT ON TABLE ext_user_mfa IS '管理端用户TOTP多因素认证凭据表';
COMMENT ON COLUMN ext_user_mfa.id IS '主键ID（雪花ID）';
COMMENT ON COLUMN ext_user_mfa.tenant_id IS '所属租户ID（0为平台默认租户）';
COMMENT ON COLUMN ext_user_mfa.user_id IS '关联 sys_user 主键ID';
COMMENT ON COLUMN ext_user_mfa.totp_secret IS 'Base32 TOTP 密钥（随机IV AES密文，StrictEncrypt）';
COMMENT ON COLUMN ext_user_mfa.totp_algorithm IS '固化TOTP摘要算法（SHA1/SHA256/SHA512）';
COMMENT ON COLUMN ext_user_mfa.totp_digits IS '固化动态口令位数（6~8）';
COMMENT ON COLUMN ext_user_mfa.totp_period IS '固化时间步长周期（秒）';
COMMENT ON COLUMN ext_user_mfa.bound_time IS '激活绑定时间';
COMMENT ON COLUMN ext_user_mfa.last_verified_time IS '最近一次二阶段MFA验证通过时间';
COMMENT ON COLUMN ext_user_mfa.recovery_regenerated_time IS '最近一次重新生成恢复码时间';
COMMENT ON COLUMN ext_user_mfa.create_by IS '创建人';
COMMENT ON COLUMN ext_user_mfa.create_time IS '创建时间';
COMMENT ON COLUMN ext_user_mfa.update_by IS '更新人';
COMMENT ON COLUMN ext_user_mfa.update_time IS '更新时间';
COMMENT ON COLUMN ext_user_mfa.deleted IS '逻辑删除标识（0未删除，删除后回填主键ID）';

CREATE TABLE IF NOT EXISTS ext_user_mfa_recovery (
    id          BIGINT       NOT NULL,
    tenant_id   BIGINT       NOT NULL DEFAULT 0,
    user_id     BIGINT       NOT NULL,
    code_hash   VARCHAR(255) NOT NULL,
    used        SMALLINT     NOT NULL DEFAULT 0,
    used_time   TIMESTAMP    NULL,
    create_time TIMESTAMP    NOT NULL,
    PRIMARY KEY (id)
);

CREATE INDEX IF NOT EXISTS idx_ext_mfa_rec_user_used
    ON ext_user_mfa_recovery (tenant_id, user_id, used);

COMMENT ON TABLE ext_user_mfa_recovery IS '管理端用户MFA一次性紧急恢复码表';
COMMENT ON COLUMN ext_user_mfa_recovery.id IS '主键ID（雪花ID）';
COMMENT ON COLUMN ext_user_mfa_recovery.tenant_id IS '所属租户ID';
COMMENT ON COLUMN ext_user_mfa_recovery.user_id IS '关联 sys_user 主键ID';
COMMENT ON COLUMN ext_user_mfa_recovery.code_hash IS '一次性恢复码PBKDF2-HMAC-SHA256加盐慢哈希';
COMMENT ON COLUMN ext_user_mfa_recovery.used IS '核销状态（0未使用 1已核销）';
COMMENT ON COLUMN ext_user_mfa_recovery.used_time IS '核销时间';
COMMENT ON COLUMN ext_user_mfa_recovery.create_time IS '生成时间';

-- ----------------------------------------------------------------------------
-- ext-auth-mfa 确定性菜单与按钮权限种子（54000 ~ 54002，挂于 1000 组织权限目录）
-- ----------------------------------------------------------------------------

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 54000, 1000, 'C', '多因素认证', 'ExtAuthMfa', '/ext/auth-mfa', 'ext/auth-mfa/index', NULL, NULL, 'Lock',
       6, 0, 0, 1, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 54000);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 54001, 54000, 'F', 'MFA台账查询', NULL, NULL, NULL, NULL, 'ext:auth-mfa:list', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 54001);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 54002, 54000, 'F', '重置用户MFA', NULL, NULL, NULL, NULL, 'ext:auth-mfa:reset', NULL,
       2, 0, 0, 0, 0, 0,
       'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 54002);
