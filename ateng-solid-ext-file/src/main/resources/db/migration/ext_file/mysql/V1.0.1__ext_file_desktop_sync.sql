-- ============================================================================
-- ateng-solid-ext-file V1.0.1 桌面端同步演进：内容摘要、个人快传域、受控外链与分享管理权限（MySQL 8.x & H2 MySQL 模式）
-- ============================================================================

ALTER TABLE ext_file ADD COLUMN content_sha256 VARCHAR(64) NULL COMMENT '文件内容 SHA-256 摘要（小写 64 位十六进制）';
ALTER TABLE ext_file ADD COLUMN biz_scope VARCHAR(32) NOT NULL DEFAULT 'LEDGER' COMMENT '业务空间域（LEDGER=后台台账，PERSONAL_DROP=个人快传）';

CREATE INDEX idx_ext_file_tenant_uploader ON ext_file (tenant_id, upload_user_id, create_time);
CREATE INDEX idx_ext_file_tenant_sha256 ON ext_file (tenant_id, content_sha256, file_size);
CREATE INDEX idx_ext_file_tenant_scope ON ext_file (tenant_id, biz_scope, create_time);

CREATE TABLE IF NOT EXISTS ext_file_share (
    id                BIGINT       NOT NULL COMMENT '主键ID',
    tenant_id         BIGINT       NOT NULL DEFAULT 0 COMMENT '租户ID',
    file_id           BIGINT       NOT NULL COMMENT '关联附件台账主键（ext_file.id）',
    share_code        VARCHAR(32)  NOT NULL COMMENT '12位随机防枚举公开分享短码',
    extract_code_enc  VARCHAR(255) NULL COMMENT '可选提取码加密密文（StrictEncryptTypeHandler 随机IV加密）',
    has_extract_code  TINYINT      NOT NULL DEFAULT 0 COMMENT '是否启用提取码（0=否，1=是）',
    expire_time       DATETIME     NULL COMMENT '外链过期时间（为空表示永不过期，受服务端策略开关约束）',
    max_downloads     INT          NULL COMMENT '可选最大下载次数上限（为空表示不限次数）',
    download_count    INT          NOT NULL DEFAULT 0 COMMENT '已成功签发下载次数',
    status            TINYINT      NOT NULL DEFAULT 0 COMMENT '外链状态（0=ACTIVE生效中，1=REVOKED已撤销）',
    revoked_time      DATETIME     NULL COMMENT '撤销时间',
    creator_user_id   BIGINT       NOT NULL COMMENT '分享创建人用户ID',
    creator_user_name VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '分享创建人账号冗余快照',
    create_by         VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time       DATETIME     NOT NULL COMMENT '创建时间',
    update_by         VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time       DATETIME     NOT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_file_share_code (share_code),
    KEY idx_ext_file_share_tenant_file (tenant_id, file_id, status),
    KEY idx_ext_file_share_tenant_creator (tenant_id, creator_user_id, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='受控文件外链分享台账表（无软删审计表）';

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
