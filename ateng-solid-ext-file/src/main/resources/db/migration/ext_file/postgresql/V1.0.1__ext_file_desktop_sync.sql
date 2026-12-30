-- ============================================================================
-- ateng-solid-ext-file V1.0.1 桌面端同步演进：内容摘要、个人快传域、受控外链与分享管理权限（PostgreSQL 15+/18 & H2 PG 模式）
-- ============================================================================

ALTER TABLE ext_file ADD COLUMN IF NOT EXISTS content_sha256 VARCHAR(64) NULL;
ALTER TABLE ext_file ADD COLUMN IF NOT EXISTS biz_scope VARCHAR(32) NOT NULL DEFAULT 'LEDGER';

COMMENT ON COLUMN ext_file.content_sha256 IS '文件内容 SHA-256 摘要（小写 64 位十六进制）';
COMMENT ON COLUMN ext_file.biz_scope IS '业务空间域（LEDGER=后台台账，PERSONAL_DROP=个人快传）';

CREATE INDEX IF NOT EXISTS idx_ext_file_tenant_uploader ON ext_file (tenant_id, upload_user_id, create_time);
CREATE INDEX IF NOT EXISTS idx_ext_file_tenant_sha256 ON ext_file (tenant_id, content_sha256, file_size);
CREATE INDEX IF NOT EXISTS idx_ext_file_tenant_scope ON ext_file (tenant_id, biz_scope, create_time);

CREATE TABLE IF NOT EXISTS ext_file_share (
    id                BIGINT       NOT NULL,
    tenant_id         BIGINT       NOT NULL DEFAULT 0,
    file_id           BIGINT       NOT NULL,
    share_code        VARCHAR(32)  NOT NULL,
    extract_code_enc  VARCHAR(255) NULL,
    has_extract_code  SMALLINT     NOT NULL DEFAULT 0,
    expire_time       TIMESTAMP    NULL,
    max_downloads     INT          NULL,
    download_count    INT          NOT NULL DEFAULT 0,
    status            SMALLINT     NOT NULL DEFAULT 0,
    revoked_time      TIMESTAMP    NULL,
    creator_user_id   BIGINT       NOT NULL,
    creator_user_name VARCHAR(64)  NOT NULL DEFAULT '',
    create_by         VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    create_time       TIMESTAMP    NOT NULL,
    update_by         VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    update_time       TIMESTAMP    NOT NULL,
    PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_file_share_code ON ext_file_share (share_code);
CREATE INDEX IF NOT EXISTS idx_ext_file_share_tenant_file ON ext_file_share (tenant_id, file_id, status);
CREATE INDEX IF NOT EXISTS idx_ext_file_share_tenant_creator ON ext_file_share (tenant_id, creator_user_id, create_time);

COMMENT ON TABLE ext_file_share IS '受控文件外链分享台账表（无软删审计表）';
COMMENT ON COLUMN ext_file_share.id IS '主键ID';
COMMENT ON COLUMN ext_file_share.tenant_id IS '租户ID';
COMMENT ON COLUMN ext_file_share.file_id IS '关联附件台账主键（ext_file.id）';
COMMENT ON COLUMN ext_file_share.share_code IS '12位随机防枚举公开分享短码';
COMMENT ON COLUMN ext_file_share.extract_code_enc IS '可选提取码加密密文（StrictEncryptTypeHandler 随机IV加密）';
COMMENT ON COLUMN ext_file_share.has_extract_code IS '是否启用提取码（0=否，1=是）';
COMMENT ON COLUMN ext_file_share.expire_time IS '外链过期时间（为空表示永不过期，受服务端策略开关约束）';
COMMENT ON COLUMN ext_file_share.max_downloads IS '可选最大下载次数上限（为空表示不限次数）';
COMMENT ON COLUMN ext_file_share.download_count IS '已成功签发下载次数';
COMMENT ON COLUMN ext_file_share.status IS '外链状态（0=ACTIVE生效中，1=REVOKED已撤销）';
COMMENT ON COLUMN ext_file_share.revoked_time IS '撤销时间';
COMMENT ON COLUMN ext_file_share.creator_user_id IS '分享创建人用户ID';
COMMENT ON COLUMN ext_file_share.creator_user_name IS '分享创建人账号冗余快照';
COMMENT ON COLUMN ext_file_share.create_by IS '创建人';
COMMENT ON COLUMN ext_file_share.create_time IS '创建时间';
COMMENT ON COLUMN ext_file_share.update_by IS '更新人';
COMMENT ON COLUMN ext_file_share.update_time IS '更新时间';

-- 幂等写入外链分享管理按钮权限种子（51005，归属 51000 文件管理菜单，允许租户套餐分配）
INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 51005, 51000, 'F', '外链分享管理', NULL, NULL, NULL, NULL, 'ext:file:share:manage', NULL,
       5, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 51005);
