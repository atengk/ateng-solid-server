-- ============================================================================
-- ext-sso-server 企业统一身份源（OAuth 2.0 / OIDC 1.0 Core IdP）MySQL 初始化脚本 (V1.0.0)
-- 独占三表：ext_sso_client、ext_sso_jwk_key、ext_sso_user_consent 与 61000 ~ 61007 菜单权限种子
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_sso_client (
    id                               BIGINT       NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id                        BIGINT       NOT NULL DEFAULT 0 COMMENT '归属租户ID（0为平台默认租户）',
    client_id                        VARCHAR(64)  NOT NULL COMMENT '全局唯一客户端标识（自定义或 ssocli_ 自动生成，创建后只读）',
    client_name                      VARCHAR(120) NOT NULL COMMENT '客户端展示名称',
    client_type                      VARCHAR(16)  NOT NULL COMMENT '客户端类型（CONFIDENTIAL / PUBLIC）',
    client_secret_hash               VARCHAR(255) NULL COMMENT '主密钥 PBKDF2-HMAC-SHA256 慢哈希（仅 CONFIDENTIAL）',
    secret_mask                      VARCHAR(64)  NULL COMMENT '主密钥脱敏掩码（如 ssosec_ab****xy）',
    secondary_secret_hash            VARCHAR(255) NULL COMMENT '宽限期内副密钥 PBKDF2 慢哈希',
    secondary_secret_mask            VARCHAR(64)  NULL COMMENT '副密钥脱敏掩码',
    secondary_secret_expire_time     DATETIME     NULL COMMENT '副密钥宽限过期时刻（空或过期视为无效）',
    token_endpoint_auth_methods_json VARCHAR(255) NOT NULL COMMENT '允许的令牌端点认证方式 JSON 数组',
    authorized_grant_types_json      VARCHAR(255) NOT NULL COMMENT '允许的授权模式 JSON 数组',
    redirect_uris_json               TEXT         NOT NULL COMMENT '精确回调 URI JSON 数组（最多20条，禁通配与片段）',
    post_logout_redirect_uris_json   TEXT         NULL COMMENT '精确登出回调 URI JSON 数组（最多20条）',
    allowed_origins_json             TEXT         NULL COMMENT '规范化 CORS Origin JSON 数组（最多20条，禁通配与路径）',
    allowed_scopes_json              TEXT         NOT NULL COMMENT '允许 Scope JSON 数组（最多30个，单个<=64字符）',
    require_pkce                     TINYINT      NOT NULL DEFAULT 1 COMMENT '是否强制 PKCE S256（PUBLIC 强锁 1）',
    auto_approve                     TINYINT      NOT NULL DEFAULT 0 COMMENT '是否跳过同意确认页（0否 1是）',
    allow_cross_tenant               TINYINT      NOT NULL DEFAULT 0 COMMENT '是否允许跨租户登录（仅 tenant_id=0 可设 1）',
    access_token_ttl_seconds         INT          NULL COMMENT 'Access Token 覆写有效期（60~86400秒，为空继承全局）',
    id_token_ttl_seconds             INT          NULL COMMENT 'ID Token 覆写有效期（60~86400秒，为空继承全局）',
    refresh_token_ttl_seconds        INT          NULL COMMENT 'Refresh Token 覆写有效期（300~7776000秒，为空继承全局）',
    status                           TINYINT      NOT NULL DEFAULT 0 COMMENT '启停状态（0正常 1停用）',
    logo_url                         VARCHAR(512) NULL COMMENT '同意页可选图标地址（仅 http(s):// 或 / 相对路径）',
    description                      VARCHAR(512) NULL COMMENT '应用简介',
    version                          INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    create_by                        VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time                      DATETIME     NOT NULL COMMENT '创建时间',
    update_by                        VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time                      DATETIME     NOT NULL COMMENT '更新时间',
    deleted                          BIGINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除标识（0未删除，删除回填主键ID）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_sso_client_client_id_deleted (client_id, deleted),
    KEY idx_sso_client_tenant_status (tenant_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='企业统一身份源OAuth2/OIDC客户端应用表';

CREATE TABLE IF NOT EXISTS ext_sso_jwk_key (
    id              BIGINT       NOT NULL COMMENT '主键ID（雪花ID）',
    kid             VARCHAR(128) NOT NULL COMMENT 'RFC 7638 SHA-256 Thumbprint 密钥标识',
    alg             VARCHAR(16)  NOT NULL DEFAULT 'RS256' COMMENT 'JWS 签名算法（固定 RS256）',
    key_size        INT          NOT NULL DEFAULT 2048 COMMENT 'RSA 密钥位长',
    public_key_pem  TEXT         NOT NULL COMMENT 'X.509 公钥 PEM',
    private_key_pem TEXT         NOT NULL COMMENT 'PKCS#8 私钥 PEM（StrictEncrypt 随机 IV AES 密文存储）',
    status          VARCHAR(32)  NOT NULL COMMENT '生命周期状态（ACTIVE / RETIRED_VERIFY_ONLY / EXPIRED）',
    activated_time  DATETIME     NOT NULL COMMENT '激活时间',
    retired_time    DATETIME     NULL COMMENT '转入宽限验签态时间',
    expire_time     DATETIME     NULL COMMENT '宽限到期或提前退役时间',
    create_by       VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time     DATETIME     NOT NULL COMMENT '创建时间',
    update_by       VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time     DATETIME     NOT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_sso_jwk_kid (kid),
    KEY idx_sso_jwk_status_expire (status, expire_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='企业统一身份源平台托管JWK签名密钥表（无软删）';

CREATE TABLE IF NOT EXISTS ext_sso_user_consent (
    id                  BIGINT      NOT NULL COMMENT '主键ID（雪花ID）',
    tenant_id           BIGINT      NOT NULL DEFAULT 0 COMMENT '用户真实归属租户ID（强绑定 ownerTenantId）',
    user_id             BIGINT      NOT NULL COMMENT '授权用户主键ID',
    client_id           VARCHAR(64) NOT NULL COMMENT '客户端标识',
    granted_scopes_json TEXT        NOT NULL COMMENT '已同意 Scope JSON 数组（增量授权并集合并）',
    granted_time        DATETIME    NOT NULL COMMENT '最近一次确认同意时间',
    create_time         DATETIME    NOT NULL COMMENT '创建时间',
    update_time         DATETIME    NOT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_sso_consent_tenant_user_client (tenant_id, user_id, client_id),
    KEY idx_sso_consent_tenant_client (tenant_id, client_id),
    KEY idx_sso_consent_user (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='企业统一身份源用户授权同意记录表（无软删）';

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
