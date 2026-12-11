-- ============================================================================
-- ateng-solid-ext-auth-mfa 初始化建表与确定性菜单种子脚本（MySQL 8.x）
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_user_mfa (
    id                        BIGINT       NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id                 BIGINT       NOT NULL DEFAULT 0 COMMENT '所属租户ID（0为平台默认租户）',
    user_id                   BIGINT       NOT NULL COMMENT '关联 sys_user 主键ID',
    totp_secret               VARCHAR(255) NOT NULL COMMENT 'Base32 TOTP 密钥（随机IV AES密文，StrictEncrypt）',
    totp_algorithm            VARCHAR(16)  NOT NULL DEFAULT 'SHA1' COMMENT '固化TOTP摘要算法（SHA1/SHA256/SHA512）',
    totp_digits               INT          NOT NULL DEFAULT 6 COMMENT '固化动态口令位数（6~8）',
    totp_period               INT          NOT NULL DEFAULT 30 COMMENT '固化时间步长周期（秒）',
    bound_time                DATETIME     NOT NULL COMMENT '激活绑定时间',
    last_verified_time        DATETIME     NULL COMMENT '最近一次二阶段MFA验证通过时间',
    recovery_regenerated_time DATETIME     NULL COMMENT '最近一次重新生成恢复码时间',
    create_by                 VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time               DATETIME     NOT NULL COMMENT '创建时间',
    update_by                 VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time               DATETIME     NOT NULL COMMENT '更新时间',
    deleted                   BIGINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除标识（0未删除，删除后回填主键ID）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_user_mfa_user_deleted (tenant_id, user_id, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='管理端用户TOTP多因素认证凭据表';

CREATE TABLE IF NOT EXISTS ext_user_mfa_recovery (
    id          BIGINT       NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id   BIGINT       NOT NULL DEFAULT 0 COMMENT '所属租户ID',
    user_id     BIGINT       NOT NULL COMMENT '关联 sys_user 主键ID',
    code_hash   VARCHAR(255) NOT NULL COMMENT '一次性恢复码PBKDF2-HMAC-SHA256加盐慢哈希',
    used        TINYINT      NOT NULL DEFAULT 0 COMMENT '核销状态（0未使用 1已核销）',
    used_time   DATETIME     NULL COMMENT '核销时间',
    create_time DATETIME     NOT NULL COMMENT '生成时间',
    PRIMARY KEY (id),
    KEY idx_ext_mfa_rec_user_used (tenant_id, user_id, used)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='管理端用户MFA一次性紧急恢复码表';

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
       'SYSTEM', NOW(), 'SYSTEM', NOW(), 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 54000);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 54001, 54000, 'F', 'MFA台账查询', NULL, NULL, NULL, NULL, 'ext:auth-mfa:list', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', NOW(), 'SYSTEM', NOW(), 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 54001);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 54002, 54000, 'F', '重置用户MFA', NULL, NULL, NULL, NULL, 'ext:auth-mfa:reset', NULL,
       2, 0, 0, 0, 0, 0,
       'SYSTEM', NOW(), 'SYSTEM', NOW(), 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 54002);
