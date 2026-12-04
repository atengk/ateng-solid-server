-- ============================================================================
-- ateng-solid-ext-file 初始化建表与确定性菜单种子脚本（PostgreSQL 15+/18 & H2 PG 模式）
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_file (
    id               BIGINT       NOT NULL,
    tenant_id        BIGINT       NOT NULL DEFAULT 0,
    original_name    VARCHAR(255) NOT NULL,
    object_key       VARCHAR(512) NOT NULL,
    storage_type     VARCHAR(32)  NOT NULL,
    file_ext         VARCHAR(32)  NOT NULL,
    file_category    VARCHAR(32)  NOT NULL DEFAULT 'OTHER',
    content_type     VARCHAR(128) NOT NULL DEFAULT 'application/octet-stream',
    file_size        BIGINT       NOT NULL,
    access_level     VARCHAR(16)  NOT NULL DEFAULT 'PRIVATE',
    etag             VARCHAR(128) NULL,
    upload_user_id   BIGINT       NOT NULL,
    upload_user_name VARCHAR(64)  NOT NULL DEFAULT '',
    biz_type         VARCHAR(64)  NULL,
    biz_id           VARCHAR(64)  NULL,
    remark           VARCHAR(500) NULL,
    create_by        VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    create_time      TIMESTAMP    NOT NULL,
    update_by        VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
    update_time      TIMESTAMP    NOT NULL,
    deleted          BIGINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ext_file_object_key_deleted ON ext_file (object_key, deleted);
CREATE INDEX IF NOT EXISTS idx_ext_file_tenant_create ON ext_file (tenant_id, create_time);
CREATE INDEX IF NOT EXISTS idx_ext_file_tenant_biz ON ext_file (tenant_id, biz_type, biz_id);
CREATE INDEX IF NOT EXISTS idx_ext_file_tenant_access ON ext_file (tenant_id, access_level);
CREATE INDEX IF NOT EXISTS idx_ext_file_tenant_ext ON ext_file (tenant_id, file_ext);

COMMENT ON TABLE ext_file IS '文件与附件不可变台账表';
COMMENT ON COLUMN ext_file.id IS '主键ID';
COMMENT ON COLUMN ext_file.tenant_id IS '租户ID';
COMMENT ON COLUMN ext_file.original_name IS '原始文件名';
COMMENT ON COLUMN ext_file.object_key IS '对象存储相对键（{private|public}/{tenantId}/{yyyy}/{MM}/{dd}/{uuid32}.{ext}）';
COMMENT ON COLUMN ext_file.storage_type IS '存储驱动类型（s3/local）';
COMMENT ON COLUMN ext_file.file_ext IS '小写扩展名（不含前导点）';
COMMENT ON COLUMN ext_file.file_category IS '文件分类（IMAGE/DOCUMENT/TEXT/ARCHIVE/OTHER）';
COMMENT ON COLUMN ext_file.content_type IS 'MIME 内容类型';
COMMENT ON COLUMN ext_file.file_size IS '文件字节大小';
COMMENT ON COLUMN ext_file.access_level IS '访问级别（PRIVATE/PUBLIC，不可在线切换）';
COMMENT ON COLUMN ext_file.etag IS '对象存储 ETag';
COMMENT ON COLUMN ext_file.upload_user_id IS '上传人用户ID';
COMMENT ON COLUMN ext_file.upload_user_name IS '上传人账号冗余快照';
COMMENT ON COLUMN ext_file.biz_type IS '可选业务类型标识';
COMMENT ON COLUMN ext_file.biz_id IS '可选业务关联主键';
COMMENT ON COLUMN ext_file.remark IS '备注';
COMMENT ON COLUMN ext_file.create_by IS '创建人';
COMMENT ON COLUMN ext_file.create_time IS '创建时间';
COMMENT ON COLUMN ext_file.update_by IS '更新人';
COMMENT ON COLUMN ext_file.update_time IS '更新时间';
COMMENT ON COLUMN ext_file.deleted IS '逻辑删除标识（0未删除，删除后回填主键ID）';

-- 幂等写入 ext-file 确定性菜单与按钮权限种子（51000 ~ 51004，挂载至 2000 基础配置目录，platform_only=0 允许租户套餐分配）
INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 51000, 2000, 'C', '文件管理', 'ExtFile', '/ext/file', 'ext/file/index', NULL, NULL, 'FolderOpened',
       3, 0, 0, 1, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 51000);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 51001, 51000, 'F', '文件查询', NULL, NULL, NULL, NULL, 'ext:file:list', NULL,
       1, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 51001);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 51002, 51000, 'F', '文件上传', NULL, NULL, NULL, NULL, 'ext:file:upload', NULL,
       2, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 51002);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 51003, 51000, 'F', '文件下载', NULL, NULL, NULL, NULL, 'ext:file:download', NULL,
       3, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 51003);

INSERT INTO sys_menu (
    id, parent_id, menu_type, title, name, path, component, redirect, perms, icon,
    sort, visible, status, keep_alive, is_external, platform_only,
    create_by, create_time, update_by, update_time, deleted
)
SELECT 51004, 51000, 'F', '文件删除', NULL, NULL, NULL, NULL, 'ext:file:delete', NULL,
       4, 0, 0, 0, 0, 0, 'SYSTEM', '2026-01-01 00:00:00', 'SYSTEM', '2026-01-01 00:00:00', 0
FROM (SELECT 1 AS seed_anchor) t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 51004);
