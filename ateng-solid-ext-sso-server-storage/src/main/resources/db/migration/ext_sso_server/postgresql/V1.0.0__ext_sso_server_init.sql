-- ============================================================================
-- ext-sso-server 企业统一身份源（OAuth 2.0 / OIDC 1.0 Core IdP）PostgreSQL 初始化脚本 (V1.0.0)
-- 独占三表：ext_sso_client、ext_sso_jwk_key、ext_sso_user_consent 与 61000 ~ 61007 菜单权限种子
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_sso_client (
    id                               BIGINT       NOT NULL,
    tenant_id                        BIGINT       NOT NULL DEFAULT 0,
    client_id                        VARCHAR(64)  NOT NULL,
    client_name                      VARCHAR(120) NOT NULL,
    client_type                      VARCHAR(16)  NOT NULL,
    client_secret_hash               VARCHAR(255) NULL,
    secret_mask                      VARCHAR(64)  NULL,
    secondary_secret_hash            VARCHAR(255) NULL,
    secondary_secret_mask            VARCHAR(64)  NULL,
    secondary_secret_expire_time     TIMESTAMP    NULL,
    token_endpoint_auth_methods_json VARCHAR(255) NOT NULL,
    authorized_grant_types_json      VARCHAR(255) NOT NULL,
    redirect_uris_json               TEXT         NOT NULL,
    post_logout_redirect_uris_json   TEXT         NULL,
    allowed_origins_json             TEXT         NULL,
    allowed_scopes_json              TEXT         NOT NULL,
    require_pkce                     SMALLINT     NOT NULL DEFAULT 1,
    auto_approve                     SMALLINT     NOT NULL DEFAULT 0,
    allow_cross_tenant               SMALLINT     NOT NULL DEFAULT 0,
    access_token_ttl_seconds         INTEGER      NULL,
    id_token_ttl_seconds             INTEGER      NULL,
    refresh_token_ttl_seconds        INTEGER      NULL,
    status                           SMALLINT     NOT NULL DEFAULT 0,
    logo_url                         VARCHAR(512) NULL,
    description                      VARCHAR(512) NULL,
    version                          INTEGER      NOT NULL DEFAULT 0,
    create_by                        VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    create_time                      TIMESTAMP    NOT NULL,
    update_by                        VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    update_time                      TIMESTAMP    NOT NULL,
    deleted                          BIGINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_sso_client_client_id_deleted UNIQUE (client_id, deleted)
);

CREATE INDEX IF NOT EXISTS idx_sso_client_tenant_status ON ext_sso_client (tenant_id, status);

COMMENT ON TABLE ext_sso_client IS '企业统一身份源OAuth2/OIDC客户端应用表';
COMMENT ON COLUMN ext_sso_client.client_id IS '全局唯一客户端标识（自定义或 ssocli_ 自动生成，创建后只读）';
COMMENT ON COLUMN ext_sso_client.client_secret_hash IS '主密钥 PBKDF2-HMAC-SHA256 慢哈希（仅 CONFIDENTIAL）';
COMMENT ON COLUMN ext_sso_client.secondary_secret_hash IS '宽限期内副密钥 PBKDF2 慢哈希';
COMMENT ON COLUMN ext_sso_client.require_pkce IS '是否强制 PKCE S256（PUBLIC 强锁 1）';
COMMENT ON COLUMN ext_sso_client.allow_cross_tenant IS '是否允许跨租户登录（仅 tenant_id=0 可设 1）';
COMMENT ON COLUMN ext_sso_client.status IS '启停状态（0正常 1停用）';
COMMENT ON COLUMN ext_sso_client.deleted IS '逻辑删除标识（0未删除，删除回填主键ID）';

CREATE TABLE IF NOT EXISTS ext_sso_jwk_key (
    id              BIGINT       NOT NULL,
    kid             VARCHAR(128) NOT NULL,
    alg             VARCHAR(16)  NOT NULL DEFAULT 'RS256',
    key_size        INTEGER      NOT NULL DEFAULT 2048,
    public_key_pem  TEXT         NOT NULL,
    private_key_pem TEXT         NOT NULL,
    status          VARCHAR(32)  NOT NULL,
    activated_time  TIMESTAMP    NOT NULL,
    retired_time    TIMESTAMP    NULL,
    expire_time     TIMESTAMP    NULL,
    create_by       VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    create_time     TIMESTAMP    NOT NULL,
    update_by       VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    update_time     TIMESTAMP    NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_sso_jwk_kid UNIQUE (kid)
);

CREATE INDEX IF NOT EXISTS idx_sso_jwk_status_expire ON ext_sso_jwk_key (status, expire_time);

COMMENT ON TABLE ext_sso_jwk_key IS '企业统一身份源平台托管JWK签名密钥表（无软删）';
COMMENT ON COLUMN ext_sso_jwk_key.kid IS 'RFC 7638 SHA-256 Thumbprint 密钥标识';
COMMENT ON COLUMN ext_sso_jwk_key.private_key_pem IS 'PKCS#8 私钥 PEM（StrictEncrypt 随机 IV AES 密文存储）';
COMMENT ON COLUMN ext_sso_jwk_key.status IS '生命周期状态（ACTIVE / RETIRED_VERIFY_ONLY / EXPIRED）';

CREATE TABLE IF NOT EXISTS ext_sso_user_consent (
    id                  BIGINT      NOT NULL,
    tenant_id           BIGINT      NOT NULL DEFAULT 0,
    user_id             BIGINT      NOT NULL,
    client_id           VARCHAR(64) NOT NULL,
    granted_scopes_json TEXT        NOT NULL,
    granted_time        TIMESTAMP   NOT NULL,
    create_time         TIMESTAMP   NOT NULL,
    update_time         TIMESTAMP   NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_sso_consent_tenant_user_client UNIQUE (tenant_id, user_id, client_id)
);

CREATE INDEX IF NOT EXISTS idx_sso_consent_tenant_client ON ext_sso_user_consent (tenant_id, client_id);
CREATE INDEX IF NOT EXISTS idx_sso_consent_user ON ext_sso_user_consent (user_id);

COMMENT ON TABLE ext_sso_user_consent IS '企业统一身份源用户授权同意记录表（无软删）';
COMMENT ON COLUMN ext_sso_user_consent.tenant_id IS '用户真实归属租户ID（强绑定 ownerTenantId）';
COMMENT ON COLUMN ext_sso_user_consent.granted_scopes_json IS '已同意 Scope JSON 数组（增量授权并集合并）';

-- ----------------------------------------------------------------------------
-- ext-sso-server 确定性菜单与三段式权限种子（61000 ~ 61007，挂于 1000 组织权限目录）
-- ----------------------------------------------------------------------------

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 61000, 1000, 'C', '统一身份源', 'ExtSsoServer', '/ext/sso-server', 'ext/sso-server/index', NULL, NULL, 'Key',
       9, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 61000);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 61001, 61000, 'F', '身份源查询', NULL, NULL, NULL, NULL, 'ext:sso-server:list', NULL,
       1, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 61001);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 61002, 61000, 'F', '客户端新增', NULL, NULL, NULL, NULL, 'ext:sso-server:create', NULL,
       2, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 61002);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 61003, 61000, 'F', '客户端编辑', NULL, NULL, NULL, NULL, 'ext:sso-server:update', NULL,
       3, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 61003);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 61004, 61000, 'F', '客户端删除', NULL, NULL, NULL, NULL, 'ext:sso-server:delete', NULL,
       4, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 61004);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 61005, 61000, 'F', '客户端密钥轮换', NULL, NULL, NULL, NULL, 'ext:sso-server:rotate-secret', NULL,
       5, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 61005);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 61006, 61000, 'F', '强制撤销授权', NULL, NULL, NULL, NULL, 'ext:sso-server:revoke-grant', NULL,
       6, 0, 0, 0, 0, 0,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 61006);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 61007, 61000, 'F', '签名密钥轮换', NULL, NULL, NULL, NULL, 'ext:sso-server:rotate-key', NULL,
       7, 0, 0, 0, 0, 1,
       'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 61007);
