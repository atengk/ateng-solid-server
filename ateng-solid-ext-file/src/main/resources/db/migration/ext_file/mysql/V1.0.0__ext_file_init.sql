-- ============================================================================
-- ateng-solid-ext-file 初始化建表与确定性菜单种子脚本（MySQL 8.x & H2 MySQL 模式）
-- ============================================================================

CREATE TABLE IF NOT EXISTS ext_file (
    id               BIGINT       NOT NULL COMMENT '主键ID',
    tenant_id        BIGINT       NOT NULL DEFAULT 0 COMMENT '租户ID',
    original_name    VARCHAR(255) NOT NULL COMMENT '原始文件名',
    object_key       VARCHAR(512) NOT NULL COMMENT '对象存储相对键（{private|public}/{tenantId}/{yyyy}/{MM}/{dd}/{uuid32}.{ext}）',
    storage_type     VARCHAR(32)  NOT NULL COMMENT '存储驱动类型（s3/local）',
    file_ext         VARCHAR(32)  NOT NULL COMMENT '小写扩展名（不含前导点）',
    file_category    VARCHAR(32)  NOT NULL DEFAULT 'OTHER' COMMENT '文件分类（IMAGE/DOCUMENT/TEXT/ARCHIVE/OTHER）',
    content_type     VARCHAR(128) NOT NULL DEFAULT 'application/octet-stream' COMMENT 'MIME 内容类型',
    file_size        BIGINT       NOT NULL COMMENT '文件字节大小',
    access_level     VARCHAR(16)  NOT NULL DEFAULT 'PRIVATE' COMMENT '访问级别（PRIVATE/PUBLIC，不可在线切换）',
    etag             VARCHAR(128) NULL COMMENT '对象存储 ETag',
    upload_user_id   BIGINT       NOT NULL COMMENT '上传人用户ID',
    upload_user_name VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '上传人账号冗余快照',
    biz_type         VARCHAR(64)  NULL COMMENT '可选业务类型标识',
    biz_id           VARCHAR(64)  NULL COMMENT '可选业务关联主键',
    remark           VARCHAR(500) NULL COMMENT '备注',
    create_by        VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '创建人',
    create_time      DATETIME     NOT NULL COMMENT '创建时间',
    update_by        VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM' COMMENT '更新人',
    update_time      DATETIME     NOT NULL COMMENT '更新时间',
    deleted          BIGINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除标识（0未删除，删除后回填主键ID）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ext_file_object_key_deleted (object_key, deleted),
    KEY idx_ext_file_tenant_create (tenant_id, create_time),
    KEY idx_ext_file_tenant_biz (tenant_id, biz_type, biz_id),
    KEY idx_ext_file_tenant_access (tenant_id, access_level),
    KEY idx_ext_file_tenant_ext (tenant_id, file_ext)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='文件与附件不可变台账表';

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
